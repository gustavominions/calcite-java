package calcite.runtime;

import calcite.game.AuthoritativeMovement;
import calcite.game.MovementShapeCatalog;
import calcite.game.Vec3;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.lang.management.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.atomic.*;
import java.util.zip.GZIPInputStream;

/** Local owner-component workload: real exclusive stock save, loaded columns, synthetic stationary tickets. No login, clients or TPS claim. */
public final class StationaryStockTickOwnerBench {
    private static final String DIM="minecraft:overworld";
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final ChunkPos[] PEERS={new ChunkPos(-2,0),new ChunkPos(2,0),new ChunkPos(0,-2),new ChunkPos(0,2)};
    private static final int VIEW=2, SIM=2, PRELOAD_RADIUS=8, BUTTON_Y=64;
    private static final int[][] BUTTONS={{7,7},{10,7},{13,7},{7,10},{10,10},{13,10},{7,13},{10,13}};
    private static final long RNG=0x13579bdf24368aceL;
    private static final SavedChunkTicks TICKS=tickCodec();
    private static final com.sun.management.ThreadMXBean THREAD=ManagementFactory.getPlatformMXBean(com.sun.management.ThreadMXBean.class);
    private static final com.sun.management.OperatingSystemMXBean OS=ManagementFactory.getPlatformMXBean(com.sun.management.OperatingSystemMXBean.class);

    record Sample(long tickNs,long cycleNs,long cpuNs,long alloc,int publications,int packets,long bytes) {}
    record Output(int events,List<List<byte[]>> recipients,long bytes) {}
    static int id(String key){return REG.blockStates().decode(new StringTag("minecraft:"+key));}
    static int state(String key,Map<String,String> properties){
        var p=new TreeMap<String,Tag>();properties.forEach((k,v)->p.put(k,new StringTag(v)));
        return REG.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+key),"properties",new CompoundTag(p))));
    }
    public static void main(String[] args)throws Exception {
        if(args.length<2||args.length>4)throw new IllegalArgumentException("NEW_RESULT_DIR FEATURE_FACTS [WARM_TICKS=60] [MEASURED_TICKS=120]");
        Path out=Files.createDirectory(Path.of(args[0])),root=Files.createDirectory(out.resolve("save"));
        int warm=args.length>=3?Integer.parseInt(args[2]):60, rounds=args.length>=4?Integer.parseInt(args[3]):120;
        if(warm<0||warm>1200||rounds<1||rounds>2000)throw new IllegalArgumentException("bounded warm/rounds");
        long start=System.nanoTime();SavedWorldStartTest.setUp(root);fixture(root);
        var settings=settings(root);var facts=StockFluidFacts.open(Path.of(args[1]));
        long fixtureNs=System.nanoTime()-start;
        var normal=new AtomicBoolean(false);var generatorCalls=new AtomicInteger();var random=new Random(RNG);
        var publications=new LiveBlockPublications();
        var live=new LiveSimulationHooks[1];
        var events=new LiveFluidWorld.Effects(){
            public void destroyWithDrops(calcite.game.BlockPos at,int limit){throw new AssertionError("unexpected liquid displacement");}
            public void event(calcite.game.BlockPos at,int kind,int data){publications.levelEvent(DIM,at,kind,data);}
            public void sound(calcite.game.BlockPos at,String key){sound(at,key,1,1);}
            public void sound(calcite.game.BlockPos at,String key,float volume,float pitch){publications.sound(DIM,at,key,volume,pitch,random.nextLong());}
            public void blockChanged(calcite.game.BlockPos at){
                var value=live[0].world().state(at);
                if(value.isPresent())publications.blockChanged(DIM,at,value.getAsInt());
            }
        };
        var spec=new TicketedStockWorld.Spec(DIM,settings,TICKS,at->{generatorCalls.incrementAndGet();throw new IOException("generation forbidden in stationary fixture: "+at);},
                owner->live[0]=new LiveSimulationHooks(owner,true,MovementShapeCatalog.builtin(),facts,TICKS,
                        kind->TICKS_ID(kind),family->family==1||family==2?family:0,1,2,false,true,false,random,events,publications.sink(DIM)),
                VIEW,SIM,true,1,1,normal::get,ignored->{});
        List<ChunkPos> full;long timeAtMeasure,finalTime,loadNs,warmNs,closeNs;int blockBodies,entitiesReady;String stateWitness,packetWitness,admissionWitness;
        int warmPackets=0,measuredPublications=0;long measuredPackets=0,packetBytes=0,processCPU,gcTime,gcCount;
        Sample[] samples=new Sample[rounds];
        var packetHash=MessageDigest.getInstance("SHA-256");
        var packetBytesOut=new ByteArrayOutputStream();var packetOut=new DataOutputStream(packetBytesOut);
        try(var save=SavedWorldStart.open(root)){
            var world=new TicketedStockWorld(save,spec);
            try {
                start=System.nanoTime();
                var level=world.level();world.simulation().bindRandomTicks(()->0,random); // deterministic scheduled-work fixture, no random ticks
                for(int i=0;i<PEERS.length;i++)level.enter(i+1,motion(PEERS[i]));
                full=admit(world);
                loadNs=System.nanoTime()-start;
                blockBodies=level.blockBodies().size();entitiesReady=level.entityTickingColumns().size();
                admissionWitness=admissionWitness(level);
                if(blockBodies<1||entitiesReady<1||full.size()<PEERS.length)throw new AssertionError("stationary holders did not reach ticking state");
                // A normal simulation tick no longer creates any new storage/generation job.
                normal.set(true);start=System.nanoTime();
                for(int t=0;t<warm;t++){
                    world.tick();var o=cycleEnd(live[0],publications,t);
                    warmPackets+=o.recipients().stream().mapToInt(List::size).sum();
                    assertStationary(level,full);
                }
                warmNs=System.nanoTime()-start;timeAtMeasure=world.gameTime();
                processCPU=OS.getProcessCpuTime();gcTime=gcTime();gcCount=gcCount();
                for(int t=0;t<rounds;t++){
                    long cpu=THREAD.getCurrentThreadCpuTime(),allocated=THREAD.getCurrentThreadAllocatedBytes(),begin=System.nanoTime();
                    world.tick();long elapsedTick=System.nanoTime()-begin;
                    var o=cycleEnd(live[0],publications,t+warm);long elapsed=System.nanoTime()-begin;
                    long cp=THREAD.getCurrentThreadCpuTime()-cpu,a=THREAD.getCurrentThreadAllocatedBytes()-allocated;
                    int count=o.recipients().stream().mapToInt(List::size).sum();
                    samples[t]=new Sample(elapsedTick,elapsed,cp,a,o.events(),count,o.bytes());
                    measuredPackets+=count;measuredPublications+=o.events();packetBytes+=o.bytes();
                    // The following exact witness capture and membership assertions are outside per-cycle timing.
                    packetOut.writeInt(t);hashInt(packetHash,t);
                    for(var audience:o.recipients()){
                        packetOut.writeInt(audience.size());hashInt(packetHash,audience.size());
                        for(var b:audience) {packetOut.writeInt(b.length);packetOut.write(b);append(packetHash,b);}
                    }
                    assertStationary(level,full);
                }
                processCPU=OS.getProcessCpuTime()-processCPU;gcTime=gcTime()-gcTime;gcCount=gcCount()-gcCount;
                finalTime=world.gameTime();
                if(finalTime-timeAtMeasure!=rounds||generatorCalls.get()!=0)throw new AssertionError("nonstationary timed workload");
                packetWitness=HexFormat.of().formatHex(packetHash.digest());
                if(measuredPackets==0||measuredPublications==0)throw new AssertionError("no observed updates");
                var sha=MessageDigest.getInstance("SHA-256");
                try(var bytes=new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(out.resolve("held-witness.bin"))))){
                    for(var at:full){var body=level.full(at).orElseThrow();writeField(bytes,sha,body.packet().encode());writeField(bytes,sha,canonical(body.document().tag()));}
                }
                stateWitness=HexFormat.of().formatHex(sha.digest());
            } finally {start=System.nanoTime();world.close();closeNs=System.nanoTime()-start;}
        }
        packetOut.close();
        Files.write(out.resolve("packet-witness.bin"),packetBytesOut.toByteArray());
        var persisted=MessageDigest.getInstance("SHA-256");
        Path region=root.resolve("dimensions/minecraft/overworld/region");
        try(var reopened=SavedWorldStart.open(root);var bytes=new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(out.resolve("reopened-witness.bin"))))){
            var feed=SavedChunkFeed.vanilla(region,new SavedChunkFeed.Dimension(-64,24,true),FreshStockLighting::project);
            for(var at:full){
                byte[] b;
                try(var file=AnvilRegionFile.openReadOnly(region,at.regionX(),at.regionZ())){b=file.read(at).orElseThrow();}
                var doc=ChunkNbtDocument.read(b);if(!doc.position().equals(at))throw new AssertionError("save coordinate");
                writeField(bytes,persisted,canonical(doc.tag()));writeField(bytes,persisted,feed.read(at).orElseThrow().encode());
            }
        }
        String savedWitness=HexFormat.of().formatHex(persisted.digest());
        System.out.printf(Locale.ROOT,"config saved_fixture_columns=%d live_full=%d block_ticking=%d entity_ticking=%d synthetic_peers=%d view=%d simulation=%d generated=%d warm_ticks=%d measured_ticks=%d fixture_s=%.6f load_s=%.6f warm_s=%.6f close_s=%.6f warm_packets=%d game_time_start=%d game_time_end=%d admission_witness=%s%n",
                (2*PRELOAD_RADIUS+1)*(2*PRELOAD_RADIUS+1),full.size(),blockBodies,entitiesReady,PEERS.length,VIEW,SIM,generatorCalls.get(),warm,rounds,fixtureNs/1e9,loadNs/1e9,warmNs/1e9,closeNs/1e9,warmPackets,timeAtMeasure,finalTime,admissionWitness);
        metric("tick_ms",Arrays.stream(samples).mapToLong(Sample::tickNs).toArray(),1e6);
        metric("owner_cycle_ms",Arrays.stream(samples).mapToLong(Sample::cycleNs).toArray(),1e6);
        metric("owner_cpu_ms",Arrays.stream(samples).mapToLong(Sample::cpuNs).toArray(),1e6);
        metric("owner_alloc_B",Arrays.stream(samples).mapToLong(Sample::alloc).toArray(),1);
        try(var csv=Files.newBufferedWriter(out.resolve("ticks.csv"))){
            csv.write("tick,tick_ns,owner_cycle_ns,owner_cpu_ns,owner_alloc_B,publications,packets,bytes\n");
            for(int t=0;t<rounds;t++){var a=samples[t];csv.write(String.format(Locale.ROOT,"%d,%d,%d,%d,%d,%d,%d,%d%n",t,a.tickNs(),a.cycleNs(),a.cpuNs(),a.alloc(),a.publications(),a.packets(),a.bytes()));}
        }
        System.out.printf(Locale.ROOT,"result cycles=%d generated=%d publications=%d packets=%d packet_bytes=%d process_cpu_s_including_witness=%.6f gc_count=%d gc_collection_ms=%d packet_witness=%s held_witness=%s reopened_witness=%s%n",
                rounds,generatorCalls.get(),measuredPublications,measuredPackets,packetBytes,processCPU/1e9,gcCount,gcTime,packetWitness,stateWitness,savedWitness);
    }

    static List<ChunkPos> admit(TicketedStockWorld w)throws Exception {
        var level=w.level();long deadline=System.nanoTime()+120_000_000_000L;
        level.settleBetweenTicks();int stable=0;
        // Setup is deliberately deterministic, not a demand/generation speed test.
        // Submit exactly one real saved-column job at a time in sorted ticket waves.
        for(;;){
            List<ChunkPos> prior=sorted(level.fullDemand());
            for(var at:prior){
                if(level.available(at))continue;
                if(level.inFlight()!=0)throw new AssertionError("setup submitted concurrent work");
                boolean started=level.startWork(at,true);
                if(!started&&!level.hasWork(at)&&!level.available(at))throw new IOException("could not request saved fixture at "+at);
                while(!level.available(at)){
                    if(System.nanoTime()>deadline)throw new IOException("saved setup did not complete "+at);
                    awaitWorker(level,deadline);
                    level.startWork(at,false);
                }
            }
            level.promoteWaitingBodies();level.settleBetweenTicks();
            var next=sorted(level.fullDemand());
            if(!next.isEmpty()&&next.equals(prior)&&level.inFlight()==0&&next.stream().allMatch(level::available)
                    &&!level.blockBodies().isEmpty()&&!level.entityTickingColumns().isEmpty()) {
                // Several suspended ticks register queues and finish holder promotion.
                w.tick();
                awaitWorker(level,deadline);
                var after=sorted(level.fullDemand());
                if(after.equals(next)&&after.stream().allMatch(level::available)){
                    if(++stable==6)return after;
                }else stable=0;
            }else stable=0;
            if(System.nanoTime()>deadline)throw new IOException("stationary ticket graph did not settle");
        }
    }
    static void awaitWorker(TicketedStockLevel level,long deadline)throws Exception{
        while(level.inFlight()!=0){if(System.nanoTime()>deadline)throw new IOException("saved setup worker deadline");Thread.sleep(1);}
    }
    static String admissionWitness(TicketedStockLevel l)throws Exception{
        var sha=MessageDigest.getInstance("SHA-256");
        for(var list:List.of(l.fullDemand(),List.copyOf(l.blockBodies().keySet()),List.copyOf(l.entityListing().keySet()),l.entityTickingColumns())){
            hashInt(sha,list.size());for(var at:list){hashInt(sha,at.x());hashInt(sha,at.z());}
        }
        return HexFormat.of().formatHex(sha.digest());
    }
    static List<ChunkPos> sorted(Collection<ChunkPos> c){return c.stream().sorted(Comparator.comparingInt(ChunkPos::x).thenComparingInt(ChunkPos::z)).toList();}
    static void assertStationary(TicketedStockLevel l,List<ChunkPos> full){if(l.inFlight()!=0||!sorted(l.fullDemand()).equals(full))throw new AssertionError("unexpected load/retirement during measurement");}
    static AuthoritativeMovement.Snapshot motion(ChunkPos at){
        var pos=new Vec3(at.x()*16+8.5,65,at.z()*16+8.5);var zero=new Vec3(0,0,0);
        return new AuthoritativeMovement.Snapshot(new AuthoritativeMovement.Physics(pos,zero,true,false,false,false,null,false),
                new AuthoritativeMovement.Angles(0,0),AuthoritativeMovement.Profile.SURVIVAL,pos,pos,zero,0,0,0,false,0,true,false);
    }
    static Output cycleEnd(LiveSimulationHooks live,LiveBlockPublications pub,int tick)throws IOException{
        int index=Math.floorMod(tick,PEERS.length*BUTTONS.length);
        var at=PEERS[index/BUTTONS.length];var button=BUTTONS[index%BUTTONS.length];
        if(!live.blocks().useButton(new calcite.game.BlockPos(at.x()*16+button[0],BUTTON_Y,at.z()*16+button[1])))
            throw new AssertionError("button input unsupported");
        var updates=pub.drain();var bodies=new ArrayList<List<byte[]>>(PEERS.length);long bytes=0;
        for(var peer:PEERS){
            var visible=LiveBlockPublications.packetsFor(updates,(dim,seen,light)->DIM.equals(dim)&&Math.abs(seen.x()-peer.x())<=VIEW&&Math.abs(seen.z()-peer.z())<=VIEW);
            bodies.add(visible);for(var b:visible)bytes+=b.length;
        }
        return new Output(updates.size(),List.copyOf(bodies),bytes);
    }

    static void fixture(Path root)throws Exception {
        var reg=REG;var ground=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,reg.blockStates().size(),0);
        var top=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,reg.blockStates().size(),0);
        var chunk=new WorldChunk(-64,24,ChunkProperties.vanilla26_4_1());int dirt=id("dirt"),grass=id("grass_block"),
                farmland=state("farmland",Map.of("moisture","7")), wheat=state("wheat",Map.of("age","0")),
                button=state("stone_button",Map.of("face","floor","facing","north","powered","false"));
        for(int x=0;x<16;x++)for(int z=0;z<16;z++){
            for(int y=60;y<63;y++){ground.set(x,y&15,z,dirt);chunk.setBlock(x,y,z,dirt);}
            boolean crop=x>=1&&x<=5&&z>=1&&z<=5;int surface=crop?farmland:grass;
            ground.set(x,15,z,surface);chunk.setBlock(x,63,z,surface);
            if(crop){top.set(x,0,z,wheat);chunk.setBlock(x,64,z,wheat);}
        }
        for(var pos:BUTTONS){top.set(pos[0],0,pos[1],button);chunk.setBlock(pos[0],BUTTON_Y,pos[1],button);}
        var sections=new ArrayList<Tag>();
        for(int y=-5;y<=20;y++){
            var section=ChunkSectionNbt.create(y);
            if(y==3)section=section.withPalette(RuntimePalette.Kind.BLOCK_STATES,reg.blockStates(),ground);
            if(y==4)section=section.withPalette(RuntimePalette.Kind.BLOCK_STATES,reg.blockStates(),top);
            section=section.withLight(true,new NibbleLayer(y>=4?15:0)).withLight(false,new NibbleLayer(0));sections.add(section.tag());
        }
        var maps=new LinkedHashMap<String,Tag>();
        for(var kind:List.of(WorldChunk.Heightmap.WORLD_SURFACE,WorldChunk.Heightmap.OCEAN_FLOOR,WorldChunk.Heightmap.MOTION_BLOCKING,WorldChunk.Heightmap.MOTION_BLOCKING_NO_LEAVES))
            maps.put(kind.name(),new LongArrayTag(chunk.heightWords(kind)));
        Path region=Files.createDirectories(root.resolve("dimensions/minecraft/overworld/region"));
        for(int x=-PRELOAD_RADIUS;x<=PRELOAD_RADIUS;x++)for(int z=-PRELOAD_RADIUS;z<=PRELOAD_RADIUS;z++){
            var at=new ChunkPos(x,z);var doc=ChunkNbtDocument.createFull(at,-4);var fields=new LinkedHashMap<>(doc.tag().children());
            fields.put("sections",new ListTag(10,sections));fields.put("Heightmaps",new CompoundTag(maps));fields.put("isLightOn",new ByteTag((byte)1));
            try(var file=AnvilRegionFile.open(region,at.regionX(),at.regionZ(),false)){doc.withTag(new CompoundTag(fields)).writeTo(file,AnvilCompression.DEFLATE,77);}
        }
    }
    static CompoundTag settings(Path root)throws IOException {
        try(var in=new GZIPInputStream(Files.newInputStream(root.resolve("data/minecraft/world_gen_settings.dat")))){
            var tag=(CompoundTag)NbtCodec.readNamed(in.readAllBytes(),NbtCodec.DEFAULT_LIMITS).tag();
            return (CompoundTag)tag.children().get("data");
        }
    }
    static int TICKS_ID(String name){return REG.blockStates().decode(new StringTag(name));}
    static SavedChunkTicks tickCodec(){return new SavedChunkTicks(new SavedChunkTicks.Names(){
        public String name(int id){String s=REG.commandText(id);int n=s.indexOf('[');return n<0?s:s.substring(0,n);}
        public int id(String name){return TICKS_ID(name);}
    },new SavedChunkTicks.Names(){public String name(int id){return switch(id){case 1->"minecraft:water";case 2->"minecraft:lava";default->throw new IllegalArgumentException("fluid");};}
        public int id(String name){return switch(name){case "minecraft:water","minecraft:flowing_water"->1;case "minecraft:lava","minecraft:flowing_lava"->2;default->-1;};}});}
    static void metric(String label,long[] v,double scale){
        Arrays.sort(v);System.out.printf(Locale.ROOT,"metric %s p50=%.3f p95=%.3f p99=%.3f max=%.3f mean=%.3f%n",label,q(v,.50)/scale,q(v,.95)/scale,q(v,.99)/scale,v[v.length-1]/scale,Arrays.stream(v).average().orElseThrow()/scale);
    }
    static long q(long[] a,double q){return a[(int)Math.ceil(a.length*q)-1];}
    static long gcTime(){return ManagementFactory.getGarbageCollectorMXBeans().stream().mapToLong(GarbageCollectorMXBean::getCollectionTime).sum();}
    static long gcCount(){return ManagementFactory.getGarbageCollectorMXBeans().stream().mapToLong(GarbageCollectorMXBean::getCollectionCount).sum();}
    static Tag ordered(Tag t){if(t instanceof CompoundTag c){var m=new TreeMap<String,Tag>();c.children().forEach((k,v)->m.put(k,ordered(v)));return new CompoundTag(m);}if(t instanceof ListTag l)return new ListTag(l.elementType(),l.elements().stream().map(StationaryStockTickOwnerBench::ordered).toList());return t;}
    static byte[] canonical(Tag t)throws IOException{return NbtCodec.writeNamed(new Named("",ordered(t)));}
    static void hashInt(MessageDigest sha,int n){for(int i=3;i>=0;i--)sha.update((byte)(n>>>(8*i)));}
    static void append(MessageDigest sha,byte[] b){hashInt(sha,b.length);sha.update(b);}
    static void writeField(DataOutputStream out,MessageDigest sha,byte[] b)throws IOException{out.writeInt(b.length);out.write(b);append(sha,b);}
}
