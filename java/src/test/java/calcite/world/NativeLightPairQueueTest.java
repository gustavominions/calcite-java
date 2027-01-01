package calcite.world;

import calcite.wire.NbtCodec.*;
import calcite.wire.PacketWriter;
import java.io.*;
import java.nio.file.*;
import java.util.*;

/** Actual native pair FIFO wrap/grow/shrink and active mixed block/sky
 * edits over physical ordinary Anvil sources and cold light images. */
public final class NativeLightPairQueueTest {
    private static final int MIN=-64,SECTIONS=24;
    private static final int STONE=1,GLASS=661,TORCH=4926,GLOW=9099,LEAVES=294,SLAB_DOWN=16005,SLAB_UP=16003,WATER=89;
    private static final ChunkPos CENTER=new ChunkPos(-32,0);
    private static final List<ChunkPos> COLUMNS=new ArrayList<>();
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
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
    private static ChunkNbtDocument source(int scene,ChunkPos pos,boolean hasSky)throws IOException{
        var terrain=new WorldChunk(MIN,SECTIONS,ChunkProperties.vanilla26_4_1());
        terrain(terrain,scene,pos);
        var doc=ChunkNbtDocument.createFull(pos,MIN>>4);
        for(int sy=MIN>>4;sy<(MIN>>4)+SECTIONS;sy++)
            doc=doc.withSection(terrain.copySectionPalettes(ChunkSectionNbt.create(sy),REG.blockStates(),REG.biomes()));
        if(pos.equals(CENTER)){
            var explicit=NibbleLayer.fromBytes(new byte[2048]);
            var bottom=ChunkSectionNbt.create(-5).withLight(false,explicit);
            if(hasSky&&scene==0)bottom=bottom.withLight(true,explicit);
            doc=doc.withSection(bottom);
            if(hasSky&&scene!=0){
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

    private static long node(int i){return i%5==0?0:i%2==0?i*1274123456789L:-i*1274123456789L;}
    private static int push(LightPairQueue queue,ArrayDeque<long[]> expected,int serial,int count){
        for(int i=0;i<count;i++,serial++){
            long node=node(serial),entry=(serial*37)&4095;
            queue.push(node,entry);expected.add(new long[]{node,entry});
        }
        return serial;
    }
    private static void pop(LightPairQueue queue,ArrayDeque<long[]> expected,DataOutputStream out,int count)throws IOException{
        for(int i=0;i<count;i++){
            queue.pop();long[] pair=expected.removeFirst();
            check(pair[0]==queue.node()&&pair[1]==queue.entry(),"pair FIFO order/flags");
            out.writeLong(queue.node());out.writeLong(queue.entry());
        }
    }
    private static void drain(LightPairQueue queue,ArrayDeque<long[]> expected,DataOutputStream out,int capacity)throws IOException{
        pop(queue,expected,out,expected.size());
        check(queue.isEmpty(),"pair FIFO not empty");
        queue.shrinkIfLarge();
        check(queue.capacity()==capacity,"unexpected native queue capacity");
        out.writeInt(queue.capacity());
    }
    private static void fifo(DataOutputStream out)throws IOException{
        var queue=new LightPairQueue();var expected=new ArrayDeque<long[]>();int serial=0;
        serial=push(queue,expected,serial,512);
        pop(queue,expected,out,317);out.writeInt(queue.capacity());
        serial=push(queue,expected,serial,700);
        pop(queue,expected,out,600);out.writeInt(queue.capacity());
        serial=push(queue,expected,serial,1300);drain(queue,expected,out,2048);
        serial=push(queue,expected,serial,9000);pop(queue,expected,out,4000);out.writeInt(queue.capacity());
        serial=push(queue,expected,serial,7000);drain(queue,expected,out,0);
        serial=push(queue,expected,serial,17);drain(queue,expected,out,512);
        check(serial==18529,"unexpected queue proof pair count");
        for(int level=0;level<16;level++)for(int ways=0;ways<64;ways++)for(int flags=0;flags<4;flags++){
            int flag=flags<<10;long entry=LightPairQueue.entry(level,ways,flag);
            check(LightPairQueue.level(entry)==level&&LightPairQueue.ways(entry)==ways
                    &&LightPairQueue.has(entry,1024)==((flag&1024)!=0)
                    &&LightPairQueue.has(entry,2048)==((flag&2048)!=0),"entry flag packing");
        }
    }
    private static final int[] EDIT_X={0,15,8,0,15,7},EDIT_Y={15,16,32,63,64,80},EDIT_Z={15,0,8,0,15,7};
    private static int target(int phase,int i){
        if(phase==0)return i%2==0?GLOW:STONE;
        if(phase==1)return i%3==0?0:TORCH;
        if(phase==2)return 0;
        return i%2==0?GLOW:0;
    }
    private static final String NATIVE_SHA="1a15dc3e228c81655600b87df16d707edc624f2dd53cbcbc89b5e72d905d73ca";
    private static final class Clock {
        final java.lang.management.ThreadMXBean thread=java.lang.management.ManagementFactory.getThreadMXBean();
        final com.sun.management.ThreadMXBean alloc=thread instanceof com.sun.management.ThreadMXBean a&&a.isThreadAllocatedMemorySupported()?a:null;
        final com.sun.management.OperatingSystemMXBean os=java.lang.management.ManagementFactory.getOperatingSystemMXBean() instanceof com.sun.management.OperatingSystemMXBean o?o:null;
        final long id=Thread.currentThread().threadId();
        long elapsed,cpu,processCpu,allocated,t0,c0,p0,a0;
        Clock(){if(alloc!=null&&!alloc.isThreadAllocatedMemoryEnabled())alloc.setThreadAllocatedMemoryEnabled(true);}
        void start(){
            a0=alloc==null?0:alloc.getThreadAllocatedBytes(id);p0=os==null?-1:os.getProcessCpuTime();
            c0=thread.getCurrentThreadCpuTime();t0=System.nanoTime();
        }
        void stop(){
            elapsed+=System.nanoTime()-t0;cpu+=thread.getCurrentThreadCpuTime()-c0;
            long now=os==null?-1:os.getProcessCpuTime();
            if(p0>=0&&now>=p0&&processCpu>=0)processCpu+=now-p0;else processCpu=-1;
            allocated+=alloc==null?0:alloc.getThreadAllocatedBytes(id)-a0;
        }
    }
    private static final class BenchStats{
        final Clock full=new Clock(),lighting=new Clock();
        int drained;
    }
    private static byte[] scenes(Path root,Boolean nativePairs,boolean log)throws Exception{
        return scenes(root,nativePairs,log,null,null);
    }
    private static byte[] scenes(Path root,Boolean nativePairs,boolean log,Path prepared,BenchStats stats)throws Exception{
        var bytes=new ByteArrayOutputStream();var out=new DataOutputStream(bytes);
        fifo(out);
        for(int mode=0;mode<2;mode++){
            boolean hasSky=mode==0;int scene=hasSky?2:1;
            var dim=new SavedChunkFeed.Dimension(MIN,SECTIONS,hasSky);
            Path regions=Files.createDirectories(root.resolve("mode-"+mode));
            if(prepared==null){for(var at:COLUMNS)write(regions,source(scene,at,hasSky));}
            else try(var paths=Files.list(prepared.resolve("mode-"+mode))){
                for(var from:paths.toList())Files.copy(from,regions.resolve(from.getFileName()));
            }
            if(stats!=null)stats.full.start();
            var loaded=new LinkedHashMap<ChunkPos,SavedChunkFeed.LoadedChunk>();
            var sources=new LinkedHashMap<ChunkPos,SkyLightSources>();var arrivals=new ArrayList<WorldLighting.Arrival>();
            for(var at:COLUMNS){
                var body=SavedChunkFeed.decodeStockForLighting(read(regions,at),dim);loaded.put(at,body);
                if(hasSky){var sky=new SkyLightSources(body.world(),LightStates.vanilla26_4_1());sky.fillFrom();sources.put(at,sky);}
                arrivals.add(new WorldLighting.Arrival(at,false,body.block(),body.sky()));
            }
            WorldLighting.Chunks chunks=at->loaded.containsKey(at)?loaded.get(at).world():null;
            var engine=nativePairs==null?new WorldLighting(MIN,SECTIONS,hasSky,LightStates.vanilla26_4_1(),chunks,sources::get,true):
                    new WorldLighting(MIN,SECTIONS,hasSky,LightStates.vanilla26_4_1(),chunks,sources::get,true,false,nativePairs);
            if(stats!=null)stats.lighting.start();
            int initial=engine.initializeArrivals(arrivals,COLUMNS).drainedEntries();out.writeInt(initial);
            for(var at:COLUMNS)engine.propagateChunk(at);
            int seeded=engine.runLightUpdates().drainedEntries();
            if(stats!=null){stats.lighting.stop();stats.drained+=initial+seeded;}
            observe(out,engine,seeded);
            var editCounts=new ArrayList<Integer>();
            for(int phase=0;phase<4;phase++){
                if(stats!=null)stats.lighting.start();
                for(var at:COLUMNS)for(int i=0;i<EDIT_X.length;i++){
                    int old=loaded.get(at).world().block(EDIT_X[i],EDIT_Y[i],EDIT_Z[i]),next=target(phase,i);
                    if(old!=next)check(engine.editBlock(new BlockPos((at.x()<<4)+EDIT_X[i],EDIT_Y[i],(at.z()<<4)+EDIT_Z[i]),next)==old,"unexpected edit previous state");
                    out.writeInt(old);
                }
                int count=engine.runLightUpdates().drainedEntries();
                if(stats!=null){stats.lighting.stop();stats.drained+=count;}
                editCounts.add(count);observe(out,engine,count);
            }
            check(!engine.hasLightWork(),"pure FIFO left queued work");
            var ys=new TreeSet<Integer>();for(int sy=(MIN>>4)-1;sy<=(MIN>>4)+SECTIONS;sy++)ys.add(sy);
            var blockChanges=new TreeSet<Integer>();for(int y:EDIT_Y)blockChanges.add(y>>4);
            var expected=new LinkedHashMap<ChunkPos,byte[]>();
            for(var at:COLUMNS){
                var body=loaded.get(at);var before=body.originalDocument();
                var doc=SavedWorldWritePlan.project(body,before,ys,blockChanges,engine,hasSky);
                var fields=new LinkedHashMap<>(doc.tag().children());fields.put("isLightOn",new ByteTag((byte)1));doc=doc.withTag(new CompoundTag(fields));
                for(int sy=MIN>>4;sy<(MIN>>4)+SECTIONS;sy++){
                    var a=before.section(sy).orElseThrow().tag().children();var b=doc.section(sy).orElseThrow().tag().children();
                    check(Objects.equals(a.get("biomes"),b.get("biomes")),"FIFO changed biome palette");
                    if(!blockChanges.contains(sy))check(Objects.equals(a.get("block_states"),b.get("block_states")),"FIFO changed unrelated block palette");
                }
                expected.put(at,wire(materialized(engine.exportOwnerColumn(at))));write(regions,doc);
            }
            for(var at:COLUMNS){
                var doc=read(regions,at);var cold=SavedChunkFeed.decodeStock(doc,dim);
                check(doc.tag().children().get("fixture_marker").equals(new IntTag(scene)),"FIFO changed unrelated root NBT");
                byte[] saved=wire(cold.packet().light());
                check(Arrays.equals(saved,expected.get(at)),"cold light layer bytes differ at "+at);
                for(int i=0;i<EDIT_X.length;i++)check(cold.world().block(EDIT_X[i],EDIT_Y[i],EDIT_Z[i])==target(3,i),"cold terrain edit differs");
                emit(out,saved);
            }
            if(stats!=null)stats.full.stop();
            if(log)System.out.println("native pair light mode "+mode+": init "+initial+", seed "+seeded+", edits "+editCounts+", nine physical cold columns");
        }
        return bytes.toByteArray();
    }
    private static void deleteTree(Path root)throws IOException{
        try(var walk=Files.walk(root)){for(Path p:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}
    }
    private static void benchmark(Path root,boolean nativePairs,int warmup,int rounds)throws Exception{
        if(warmup<1||rounds<1)throw new IllegalArgumentException("positive warmup/rounds required");
        Path prepared=root.resolve("prepared");
        for(int mode=0;mode<2;mode++){
            boolean hasSky=mode==0;
            Path regions=Files.createDirectories(prepared.resolve("mode-"+mode));
            for(var at:COLUMNS)write(regions,source(hasSky?2:1,at,hasSky));
        }
        for(int turn=0;turn<warmup+rounds;turn++){
            Path run=root.resolve("sample-"+turn);
            try{
                var stats=new BenchStats();byte[] witness=scenes(run,nativePairs,false,prepared,stats);
                String digest=SavedWorldWritePlan.digest(witness);
                check(witness.length==3178222&&digest.equals(NATIVE_SHA),"bench output differs from native");
                if(turn>=warmup)for(var phase:List.of("lighting","full")){
                    Clock c=phase.equals("full")?stats.full:stats.lighting;
                    System.out.printf(java.util.Locale.ROOT,"%s\t%s\t%d\t%d\t%d\t%d\t%d\t%d\t%s%n",phase,
                            nativePairs?"native-pairs":"scalar",turn-warmup,c.elapsed,c.cpu,c.processCpu,c.allocated,stats.drained,digest);
                }
            }finally{if(Files.exists(run))deleteTree(run);}
        }
    }
    private static void check(boolean yes,String message){if(!yes)throw new AssertionError(message);}
    public static void main(String[] args)throws Exception{
        Path root=Files.createTempDirectory("native-light-pair-fifo");
        try{
            if(args.length==4&&args[0].equals("--bench")){
                if(!args[1].equals("native-pairs")&&!args[1].equals("scalar"))throw new IllegalArgumentException("unknown FIFO");
                benchmark(root,args[1].equals("native-pairs"),Integer.parseInt(args[2]),Integer.parseInt(args[3]));return;
            }
            byte[] scalar=scenes(root.resolve("scalar"),false,false),candidate=scenes(root.resolve("candidate"),true,true);
            check(Arrays.equals(scalar,candidate),"native pair FIFO differs from scalar: "+Arrays.mismatch(scalar,candidate));
            byte[] selected=scenes(root.resolve("selected"),null,false);
            check(Arrays.equals(candidate,selected),"selected ordinary stock owner differs: "+Arrays.mismatch(candidate,selected));
            if(args.length==2&&args[0].equals("--emit"))Files.write(Path.of(args[1]),candidate);
            if(args.length==2&&args[0].equals("--native")){
                byte[] nativeBytes=Files.readAllBytes(Path.of(args[1]));
                check(Arrays.equals(candidate,nativeBytes),"actual native FIFO witness differs: "+Arrays.mismatch(candidate,nativeBytes)+" lengths "+candidate.length+"/"+nativeBytes.length);
            }
            check(candidate.length==3178222&&SavedWorldWritePlan.digest(candidate).equals(NATIVE_SHA),"pinned actual native pair FIFO witness differs");
            System.out.println("native pair FIFO: "+candidate.length+" exact ordered scalar/candidate bytes (18 cold columns), SHA-256 "+SavedWorldWritePlan.digest(candidate));
        }finally{try(var walk=Files.walk(root)){for(Path p:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
