package calcite.world;

import calcite.wire.NbtCodec.*;
import calcite.wire.PacketWriter;
import java.io.*;
import java.nio.file.*;
import java.util.*;

/** Direct native sky-seed pass over already loaded ordinary Anvil columns,
 * with an identical untouched scalar reference and exact cold light image. */
public final class NativeSkyBulkSeedTest {
    private static final int MIN=-64,SECTIONS=24;
    private static final int STONE=1,GLASS=661,TORCH=4926,GLOW=9099,LEAVES=294,SLAB_DOWN=16005,SLAB_UP=16003,WATER=89;
    private static final ChunkPos CENTER=new ChunkPos(-32,0);
    private static final List<ChunkPos> COLUMNS=new ArrayList<>();
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkFeed.Dimension DIM=new SavedChunkFeed.Dimension(MIN,SECTIONS,true);
    static{for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++)COLUMNS.add(new ChunkPos(CENTER.x()+dx,CENTER.z()+dz));}
    private static final int[] OPEN_Y={-64,-48,0,64,160,240},ROOF={-16,96,48,128,-64,160,32,64,112},
            HEIGHT={-33,-17,-16,-1,0,15,16,31,32,47,64,95,96,160},STATES={STONE,LEAVES,SLAB_DOWN,SLAB_UP,GLASS,WATER};
    private static void terrain(WorldChunk world,int scene,ChunkPos pos){
        int dx=pos.x()-CENTER.x(),dz=pos.z()-CENTER.z(),index=(dx+1)*3+dz+1;
        for(int x=0;x<16;x++)for(int z=0;z<16;z++){
            if(scene==0){
                int k=(x*3+z*5+(dx+1)*7+(dz+1)*9)%13;
                if(k<6)world.setBlock(x,OPEN_Y[k],z,GLASS);
            }else{
                world.setBlock(x,MIN,z,STONE);
                if(scene==1){
                    if(index!=4)world.setBlock(x,ROOF[index],z,STONE);
                }else{
                    int k=(x*5+z*3+(dx+1)*11+(dz+1)*7)%HEIGHT.length;
                    if((x+z+dx+dz+2)%3!=0)world.setBlock(x,HEIGHT[k],z,STATES[(k+x+2*z)%STATES.length]);
                }
            }
        }
        if(scene==0)world.setBlock(8,0,8,TORCH);
        else if(index!=4)world.setBlock(dx<0?15:0,72,8,GLOW);
    }
    private static byte[] pattern(int scene){
        var bytes=new byte[2048];for(int i=0;i<bytes.length;i++)bytes[i]=(byte)(37*i+13*(i>>3)+scene);return bytes;
    }
    private static ChunkNbtDocument source(int scene,ChunkPos pos)throws IOException{
        var terrain=new WorldChunk(MIN,SECTIONS,ChunkProperties.vanilla26_4_1());
        terrain(terrain,scene,pos);
        var doc=ChunkNbtDocument.createFull(pos,MIN>>4);
        for(int sy=MIN>>4;sy<(MIN>>4)+SECTIONS;sy++)
            doc=doc.withSection(terrain.copySectionPalettes(ChunkSectionNbt.create(sy),REG.blockStates(),REG.biomes()));
        if(pos.equals(CENTER)){
            var explicit=NibbleLayer.fromBytes(new byte[2048]);
            var bottom=ChunkSectionNbt.create(-5).withLight(false,explicit);
            if(scene==0)bottom=bottom.withLight(true,explicit);
            doc=doc.withSection(bottom);
            if(scene!=0){
                int sy=scene==1?9:0;
                doc=doc.withSection(doc.section(sy).orElseThrow().withLight(true,NibbleLayer.fromBytes(pattern(scene))));
                doc=doc.withSection(doc.section(-4).orElseThrow().withLight(true,new NibbleLayer(3)));
            }
        }
        var root=new LinkedHashMap<>(doc.tag().children());root.put("isLightOn",new ByteTag((byte)0));
        root.put("fixture_marker",new IntTag(scene));return doc.withTag(new CompoundTag(root));
    }
    private static void write(Path regions,ChunkNbtDocument doc)throws IOException{
        var at=doc.position();
        try(var file=AnvilRegionFile.open(regions,at.regionX(),at.regionZ(),true)){doc.writeTo(file,AnvilCompression.DEFLATE,12);}
    }
    private static ChunkNbtDocument read(Path regions,ChunkPos at)throws IOException{
        try(var file=AnvilRegionFile.openReadOnly(regions,at.regionX(),at.regionZ())){
            return ChunkNbtDocument.read(file.read(at).orElseThrow());
        }
    }
    private static byte[] wire(ChunkPacket.Light light){
        var writer=new PacketWriter();light.write(writer);return writer.toByteArray();
    }
    private static void emit(DataOutputStream out,byte[] bytes)throws IOException{out.writeInt(bytes.length);out.write(bytes);}
    private static void observe(DataOutputStream out,WorldLighting engine,int count)throws IOException{
        out.writeInt(count);
        for(var at:COLUMNS)emit(out,wire(engine.lightData(at)));
    }
    private static ChunkPacket.Light materialized(WorldLighting.Arrival arrival){
        var sky=new ArrayList<NibbleLayer>();var block=new ArrayList<NibbleLayer>();
        for(var layer:arrival.sky())sky.add(layer!=null&&!layer.isEmpty()?layer:null);
        for(var layer:arrival.block())block.add(layer!=null&&!layer.isEmpty()?layer:null);
        return ChunkPacket.Light.fromLayers(sky,block);
    }
    private static final class BenchStats {
        final java.lang.management.ThreadMXBean thread=java.lang.management.ManagementFactory.getThreadMXBean();
        final com.sun.management.ThreadMXBean alloc=thread instanceof com.sun.management.ThreadMXBean a&&a.isThreadAllocatedMemorySupported()?a:null;
        final long threadId=Thread.currentThread().threadId();
        long elapsed,cpu,allocated,t0,c0,a0;
        int drained;
        BenchStats(){if(alloc!=null&&!alloc.isThreadAllocatedMemoryEnabled())alloc.setThreadAllocatedMemoryEnabled(true);}
        void start(){a0=alloc==null?0:alloc.getThreadAllocatedBytes(threadId);c0=thread.getCurrentThreadCpuTime();t0=System.nanoTime();}
        void stop(int count){elapsed+=System.nanoTime()-t0;cpu+=thread.getCurrentThreadCpuTime()-c0;allocated+=alloc==null?0:alloc.getThreadAllocatedBytes(threadId)-a0;drained+=count;}
    }
    private static void copyScene(Path prepared,Path regions)throws IOException{
        try(var paths=Files.list(prepared)){
            for(var from:paths.toList()){
                check(Files.isRegularFile(from),"expected ordinary source region file");
                Files.copy(from,regions.resolve(from.getFileName()));
            }
        }
    }
    private static byte[] scenes(Path root,boolean nativeSeed,boolean log)throws Exception{
        return scenes(root,nativeSeed,log,null,null);
    }
    private static byte[] scenes(Path root,boolean nativeSeed,boolean log,Path prepared,BenchStats stats)throws Exception{
        var bytes=new ByteArrayOutputStream();var out=new DataOutputStream(bytes);
        for(int scene=0;scene<3;scene++){
            Path regions=Files.createDirectories(root.resolve("scene-"+scene));
            if(prepared==null){for(var at:COLUMNS)write(regions,source(scene,at));}
            else copyScene(prepared.resolve("scene-"+scene),regions);
            if(stats!=null)stats.start();
            var loaded=new LinkedHashMap<ChunkPos,SavedChunkFeed.LoadedChunk>();
            var sources=new LinkedHashMap<ChunkPos,SkyLightSources>();var arrivals=new ArrayList<WorldLighting.Arrival>();
            for(var at:COLUMNS){
                var body=SavedChunkFeed.decodeStockForLighting(read(regions,at),DIM);loaded.put(at,body);
                var sky=new SkyLightSources(body.world(),LightStates.vanilla26_4_1());sky.fillFrom();sources.put(at,sky);
                arrivals.add(new WorldLighting.Arrival(at,false,body.block(),body.sky()));
            }
            var engine=new WorldLighting(MIN,SECTIONS,true,LightStates.vanilla26_4_1(),
                    at->loaded.containsKey(at)?loaded.get(at).world():null,sources::get,true,nativeSeed);
            int initialized=engine.initializeArrivals(arrivals,COLUMNS).drainedEntries();out.writeInt(initialized);
            for(var at:COLUMNS.subList(0,5))engine.propagateChunk(at);
            int first=engine.runLightUpdates().drainedEntries();observe(out,engine,first);
            for(var at:COLUMNS.subList(5,9))engine.propagateChunk(at);
            int second=engine.runLightUpdates().drainedEntries();observe(out,engine,second);
            // The same direct seeds over already-present nonzero layers;
            // retained indirect/non-source bytes and FIFO order still matter.
            engine.propagateChunk(CENTER);
            int repeat=engine.runLightUpdates().drainedEntries();observe(out,engine,repeat);
            check(!engine.hasLightWork(),"pure sky pass left queued work");
            var ys=new TreeSet<Integer>();for(int sy=(MIN>>4)-1;sy<=(MIN>>4)+SECTIONS;sy++)ys.add(sy);
            var expected=new LinkedHashMap<ChunkPos,byte[]>();
            for(var at:COLUMNS){
                var body=loaded.get(at);var before=body.originalDocument();
                var doc=SavedWorldWritePlan.project(body,before,ys,Set.of(),engine,true);
                var fields=new LinkedHashMap<>(doc.tag().children());fields.put("isLightOn",new ByteTag((byte)1));doc=doc.withTag(new CompoundTag(fields));
                for(int sy=MIN>>4;sy<(MIN>>4)+SECTIONS;sy++){
                    var a=before.section(sy).orElseThrow().tag().children();var b=doc.section(sy).orElseThrow().tag().children();
                    check(Objects.equals(a.get("block_states"),b.get("block_states"))&&Objects.equals(a.get("biomes"),b.get("biomes")),"sky projection changed any terrain/biome palette");
                }
                expected.put(at,wire(materialized(engine.exportOwnerColumn(at))));
                write(regions,doc);
            }
            // Reopen all the actual same-region and cross-region Anvil slots,
            // decode the existing ordinary FULL saved layer layout, and
            // compare it to the native save masks (implicit empties omitted).
            for(var at:COLUMNS){
                var doc=read(regions,at);var cold=SavedChunkFeed.decodeStock(doc,DIM);
                check(doc.tag().children().get("fixture_marker").equals(new IntTag(scene)),"physical light projection changed unrelated root NBT");
                byte[] saved=wire(cold.packet().light());
                check(Arrays.equals(saved,expected.get(at)),"cold light layer bytes differ at "+at);
                emit(out,saved);
            }
            if(stats!=null)stats.stop(initialized+first+second+repeat);
            if(log)System.out.println("sky scene "+scene+": initialized "+initialized+", first "+first+", second "+second+", repeated "+repeat+", nine physical cold columns");
        }
        return bytes.toByteArray();
    }
    /** Prepared A/B workload for a later isolated measurement. Times only
     * the direct sky seed calls, not Anvil setup, topology, propagation,
     * packet encoding or the witness verification. Never invoked by the
     * regular correctness test. */
    private record BenchScene(Map<ChunkPos,SavedChunkFeed.LoadedChunk> loaded,Map<ChunkPos,SkyLightSources> sources){}
    private static BenchScene benchScene(Path regions,int scene)throws IOException{
        Files.createDirectories(regions);
        var columns=new LinkedHashMap<ChunkPos,SavedChunkFeed.LoadedChunk>();
        var sources=new LinkedHashMap<ChunkPos,SkyLightSources>();
        for(var at:COLUMNS){
            write(regions,source(scene,at));
            var loaded=SavedChunkFeed.decodeStockForLighting(read(regions,at),DIM);columns.put(at,loaded);
            var sky=new SkyLightSources(loaded.world(),LightStates.vanilla26_4_1());sky.fillFrom();sources.put(at,sky);
        }
        return new BenchScene(columns,sources);
    }
    private static PersistentSkyLight benchEngine(BenchScene scene,boolean nativeSeedPass) {
        var light=new PersistentSkyLight(LightStates.vanilla26_4_1(),(x,y,z)->{
            var loaded=scene.loaded.get(new ChunkPos(x>>4,z>>4));
            return loaded==null?FixedBlockLight.MISSING_CHUNK_STATE:loaded.world().block(x&15,y,z&15);
        },scene.sources::get,nativeSeedPass);
        for(var at:COLUMNS){
            light.setHere(at,true);
            var saved=scene.loaded.get(at).sky();
            for(int i=0;i<saved.size();i++){
                var layer=saved.get(i);if(layer==null)continue;
                light.retainData(at,true);
                light.queueSectionData(new LightSectionTopology.Section(at.x(),(MIN>>4)-1+i,at.z()),layer);
            }
        }
        for(var at:COLUMNS){
            var chunk=scene.loaded.get(at).world();
            for(int section=0;section<SECTIONS;section++)if(chunk.counts(section).nonEmpty()!=0)
                light.updateSectionStatus(new LightSectionTopology.Section(at.x(),(MIN>>4)+section,at.z()),false);
        }
        check(light.runLightUpdates().drainedEntries()==0,"unexpected seed fixture initial propagation");
        for(var at:COLUMNS){light.setLightEnabled(at,false);light.retainData(at,false);}
        return light;
    }
    private static void benchmark(Path root,boolean nativeSeedPass,int warmup,int rounds)throws Exception{
        if(warmup<1||rounds<1)throw new IllegalArgumentException("positive warmup/rounds required");
        var scenes=new ArrayList<BenchScene>();for(int scene=0;scene<3;scene++)scenes.add(benchScene(root.resolve("bench-"+scene),scene));
        var threads=java.lang.management.ManagementFactory.getThreadMXBean();
        var alloc=threads instanceof com.sun.management.ThreadMXBean a&&a.isThreadAllocatedMemorySupported()?a:null;
        if(alloc!=null&&!alloc.isThreadAllocatedMemoryEnabled())alloc.setThreadAllocatedMemoryEnabled(true);
        var threadId=Thread.currentThread().threadId();
        String known=null;
        for(int turn=0;turn<warmup+rounds;turn++){
            long elapsed=0,cpu=0,allocated=0;int drained=0;
            var hash=java.security.MessageDigest.getInstance("SHA-256");
            for(var scene:scenes){
                var sky=benchEngine(scene,nativeSeedPass);
                long a0=alloc==null?0:alloc.getThreadAllocatedBytes(threadId),c0=threads.getCurrentThreadCpuTime(),t0=System.nanoTime();
                for(var pos:COLUMNS)sky.propagateChunk(pos);
                elapsed+=System.nanoTime()-t0;cpu+=threads.getCurrentThreadCpuTime()-c0;
                allocated+=alloc==null?0:alloc.getThreadAllocatedBytes(threadId)-a0;
                drained+=sky.runLightUpdates().drainedEntries();
                // Outside the timed section. Raw arrays/masks and queue
                // counts must remain deterministic across fresh engines.
                for(var pos:COLUMNS){
                    var layers=new ArrayList<NibbleLayer>();
                    for(int y=(MIN>>4)-1;y<=(MIN>>4)+SECTIONS;y++)
                        layers.add(sky.dataForPacket(new LightSectionTopology.Section(pos.x(),y,pos.z())).orElse(null));
                    hash.update(wire(ChunkPacket.Light.fromLayers(layers,Collections.nCopies(SECTIONS+2,null))));
                }
            }
            String digest=HexFormat.of().formatHex(hash.digest());
            if(known==null)known=digest;else check(known.equals(digest),"unstable seed benchmark output");
            if(turn>=warmup)System.out.printf(java.util.Locale.ROOT,"seed\t%s\t%d\t%d\t%d\t%d\t%d\t%s%n",
                    nativeSeedPass?"native-seed":"scalar",turn-warmup,elapsed,cpu,allocated,drained,digest);
        }
    }
    private static void deleteTree(Path root)throws IOException{
        try(var walk=Files.walk(root)){for(Path p:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}
    }
    private static void benchmarkFull(Path root,boolean nativeSeedPass,int warmup,int rounds)throws Exception{
        if(warmup<1||rounds<1)throw new IllegalArgumentException("positive warmup/rounds required");
        Path prepared=root.resolve("prepared");
        for(int scene=0;scene<3;scene++){
            Path regions=Files.createDirectories(prepared.resolve("scene-"+scene));
            for(var at:COLUMNS)write(regions,source(scene,at));
        }
        for(int turn=0;turn<warmup+rounds;turn++){
            Path run=root.resolve("full-"+turn);
            try{
                var stats=new BenchStats();
                byte[] result=scenes(run,nativeSeedPass,false,prepared,stats);
                String digest=SavedWorldWritePlan.digest(result);
                check(result.length==3_650_903&&digest.equals("67171e340dacae31d6d31d49a01734273d62ade0af00e8dbe622608f6ecea330"),"full benchmark differs from actual native byte witness");
                if(turn>=warmup)System.out.printf(java.util.Locale.ROOT,"full\t%s\t%d\t%d\t%d\t%d\t%d\t%s%n",
                        nativeSeedPass?"native-seed":"scalar",turn-warmup,stats.elapsed,stats.cpu,stats.allocated,stats.drained,digest);
            }finally{deleteTree(run);}
        }
    }
    private static void check(boolean yes,String message){if(!yes)throw new AssertionError(message);}
    public static void main(String[] args)throws Exception{
        Path root=Files.createTempDirectory("native-sky-bulk-seed");
        try{
            if(args.length==6&&args[0].equals("--bench-all")){
                if(!args[1].equals("native-seed")&&!args[1].equals("scalar"))throw new IllegalArgumentException("unknown seed pass");
                boolean nativeSeed=args[1].equals("native-seed");
                benchmark(root.resolve("seed"),nativeSeed,Integer.parseInt(args[2]),Integer.parseInt(args[3]));
                benchmarkFull(root.resolve("full"),nativeSeed,Integer.parseInt(args[4]),Integer.parseInt(args[5]));
                return;
            }
            if(args.length==4&&args[0].equals("--bench-full")){
                if(!args[1].equals("native-seed")&&!args[1].equals("scalar"))throw new IllegalArgumentException("unknown seed pass");
                benchmarkFull(root,args[1].equals("native-seed"),Integer.parseInt(args[2]),Integer.parseInt(args[3]));
                return;
            }
            if(args.length==4&&args[0].equals("--bench")){
                if(!args[1].equals("native-seed")&&!args[1].equals("scalar"))throw new IllegalArgumentException("unknown seed pass");
                benchmark(root,args[1].equals("native-seed"),Integer.parseInt(args[2]),Integer.parseInt(args[3]));
                return;
            }
            byte[] scalar=scenes(root.resolve("scalar"),false,false),candidate=scenes(root.resolve("candidate"),true,true);
            check(Arrays.equals(scalar,candidate),"native bulk sky seed differs from scalar FIFO/cold witness: "+Arrays.mismatch(scalar,candidate));
            if(args.length==2&&args[0].equals("--emit"))Files.write(Path.of(args[1]),candidate);
            if(args.length==2&&args[0].equals("--native")){
                byte[] nativeBytes=Files.readAllBytes(Path.of(args[1]));
                check(Arrays.equals(candidate,nativeBytes),"native actual sky witness differs: "+Arrays.mismatch(candidate,nativeBytes)+" lengths "+candidate.length+"/"+nativeBytes.length);
            }
            check(candidate.length==3_650_903&&SavedWorldWritePlan.digest(candidate).equals("67171e340dacae31d6d31d49a01734273d62ade0af00e8dbe622608f6ecea330"),"pinned actual native FIFO witness differs");
            System.out.println("native sky seed: "+candidate.length+" exact ordered scalar/candidate bytes (27 cold columns), SHA-256 "+SavedWorldWritePlan.digest(candidate));
        }finally{try(var walk=Files.walk(root)){for(Path p:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
