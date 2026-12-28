package calcite.world;

import calcite.wire.PacketWriter;
import calcite.world.LightSectionTopology.Section;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;

public final class LightArrivalBatchTest {
    private static final ChunkPos SAVED = new ChunkPos(0, 0), FRESH = new ChunkPos(-1, 0);

    public static void main(String[] args) throws Exception {
        var chunks = new HashMap<ChunkPos, WorldChunk>();
        var sources = new HashMap<ChunkPos, SkyLightSources>();
        var states = LightStates.vanilla26_4_1();
        var light = new WorldLighting(-16, 2, true, states, chunks::get, sources::get);
        for (var at : List.of(SAVED, FRESH)) {
            var chunk = new WorldChunk(-16, 2, ChunkProperties.vanilla26_4_1());
            chunk.setBlock(at.equals(SAVED) ? 0 : 15, -5, 8, at.equals(SAVED) ? 1 : 9099);
            chunks.put(at, chunk);
            var sky = new SkyLightSources(chunk, states);
            sky.fillFrom();
            sources.put(at, sky);
        }
        var borrow = new NibbleLayer(7);
        var saved = new WorldLighting.Arrival(SAVED, true, layers(null, borrow, null, new NibbleLayer(9)),
                layers(null, null, new NibbleLayer(5), null));
        var fresh = new WorldLighting.Arrival(FRESH, false, layers(null, new NibbleLayer(3), null, null),
                layers(null, null, null, null));
        borrow.fillWith(14);
        var arrivals = List.of(saved, fresh);
        try {
            light.initializeArrivals(arrivals, List.of(SAVED, SAVED));
            throw new AssertionError("overlapping order accepted");
        } catch (IllegalArgumentException expected) { }
        require(!light.hasLightWork() && !light.lightEnabled(SAVED)
                && light.dataForPacket(false, new Section(0, -1, 0)).isEmpty(), "invalid batch is inert");

        var first = light.initializeArrivals(arrivals, List.of(FRESH, SAVED));
        require(light.lightEnabled(SAVED) && !light.lightEnabled(FRESH), "only prelit column enabled");
        require(light.lightValue(false, new BlockPos(-1, -5, 8)) == 3,
                "fresh emitter not propagated during initialization");
        require(light.dataForPacket(false, new Section(0, 1, 0)).orElseThrow().get(0, 0, 0) == 9,
                "saved layer above current data stays queued");
        hash(light, List.of(first), "d2f4a01e21867b01c4b3b44e243aaaba1c54b15e0305a75924346438e1072056");
        var second = light.runLightUpdates();
        hash(light, List.of(first, second), "3142e1575b869381ca167b0086428054c19bc375979b2fec962045bc33358605");
        if(Runtime.getRuntime().availableProcessors()>=2){
            var serial=regional(false);var prepared=regional(true);
            require(serial.equals(prepared),"regional sky source preparation changed live packets/documents");
            System.out.println("ok: regional sky source admission, propagation and edits "+prepared);
        }
        System.out.println("mixed saved light arrivals: exact Calx initialize and post-enable packet hashes");
    }

    private static String regional(boolean parallel)throws Exception{
        var dimension=new SavedChunkFeed.Dimension(-16,2,true);
        var live=new LiveChunkLighting(dimension);
        var centers=List.of(new ChunkPos(0,0),new ChunkPos(64,0));
        var group=new java.util.ArrayList<LiveChunkLighting.Admission>();
        var registry=VanillaWorldRegistries.v26_4_1();var properties=ChunkProperties.vanilla26_4_1();
        var states=LightStates.vanilla26_4_1();
        for(var center:centers)for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++){
            var at=new ChunkPos(center.x()+x,z);
            var world=new WorldChunk(-16,2,properties);
            for(int bx=0;bx<16;bx++)for(int bz=0;bz<16;bz++){
                if((bx+bz)%3!=0)world.setBlock(bx,-8+(bx&3),bz,1);
                if((bx*17+bz)%11==0)world.setBlock(bx,0,bz,9099);
            }
            var doc=ChunkNbtDocument.createFull(at,-1);
            for(int section=-1;section<=0;section++)
                doc=doc.withSection(world.copySectionPalettes(ChunkSectionNbt.create(section),registry.blockStates(),registry.biomes()));
            var body=new SavedChunkFeed.LoadedChunk(at,world,java.util.Collections.nCopies(4,null),
                    java.util.Collections.nCopies(4,null),List.of(),java.util.Set.of(),doc,null);
            group.add(new LiveChunkLighting.Admission(body,!at.equals(center)));
        }
        var jobs=new java.util.concurrent.atomic.AtomicInteger();var overlap=new java.util.concurrent.CyclicBarrier(2);
        var threads=java.util.concurrent.ConcurrentHashMap.<Long>newKeySet();
        var failed=new java.util.concurrent.atomic.AtomicReference<Exception>();
        try(var pool=java.util.concurrent.Executors.newFixedThreadPool(2)){
            if(parallel)live.publishSourceOwners(at->at.x()<32?1:2,work->pool.execute(()->{
                threads.add(Thread.currentThread().threadId());
                if(jobs.incrementAndGet()<=2)try{overlap.await(5,java.util.concurrent.TimeUnit.SECONDS);}catch(Exception e){failed.compareAndSet(null,e);}
                work.run();
            }));
            // Refuse a worker result if an actual captured block palette changed.
            var probe=group.getFirst().column().world();
            var detached=SkyLightSources.prepare(probe.skySourceCut(),states);
            int old=probe.block(1,5,1);probe.setBlock(1,5,1,1);
            require(!new SkyLightSources(probe,states).install(detached),"stale private source accepted");
            probe.setBlock(1,5,1,old);
            live.arriveMixed(group);var initial=live.finishStep();
            require(!live.hasReadyLight(),"two complete neighborhoods not propagated");
            if(parallel)require(jobs.get()>=2&&threads.size()==2&&failed.get()==null,"workers not simultaneous");
            var sha=MessageDigest.getInstance("SHA-256");
            for(var changed:initial.changes()){sha.update(changed.packet().encode());sha.update(changed.document().bytes());}
            for(var center:centers){
                live.editBlock(new BlockPos(center.x()*16+15,0,8),0);
                live.editBlock(new BlockPos(center.x()*16+15,1,8),9099);
                var step=live.finishStep();
                require(!step.changes().isEmpty(),"real light edit missing");
                for(var changed:step.changes()){sha.update(changed.packet().encode());sha.update(changed.document().bytes());}
                for(var light:step.lights()){
                    var writer=new PacketWriter();light.snapshot().write(writer);sha.update(writer.toByteArray());
                }
            }
            for(var arrival:group){
                var at=arrival.column().position();
                sha.update(live.packet(at).orElseThrow().encode());
                sha.update(live.snapshot(at).orElseThrow().bytes());
            }
            return group.size()+" columns "+HexFormat.of().formatHex(sha.digest());
        }
    }

    private static List<NibbleLayer> layers(NibbleLayer ...values) { return Arrays.asList(values); }

    private static void hash(WorldLighting light, List<WorldLighting.Run> runs, String expected) throws Exception {
        var bytes = new ByteArrayOutputStream();
        var out = new DataOutputStream(bytes);
        for (var run : runs) out.writeInt(run.drainedEntries());
        out.writeBoolean(light.hasLightWork());
        out.writeBoolean(light.lightEnabled(SAVED));
        out.writeBoolean(light.lightEnabled(FRESH));
        for (boolean sky : new boolean[]{false, true})
            for (var at : List.of(new BlockPos(0, -5, 8), new BlockPos(-1, -5, 8),
                    new BlockPos(0, 2, 8), new BlockPos(-1, 2, 8)))
                out.writeByte(light.lightValue(sky, at));
        for (var at : List.of(SAVED, FRESH)) {
            var writer = new PacketWriter();
            light.lightData(at).write(writer);
            out.writeInt(writer.size());
            out.write(writer.toByteArray());
        }
        var actual = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes.toByteArray()));
        require(actual.equals(expected), "native arrival snapshot: " + actual + " != " + expected);
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
