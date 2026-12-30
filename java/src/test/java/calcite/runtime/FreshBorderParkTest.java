package calcite.runtime;

import calcite.game.ChunkDistanceManager;
import calcite.game.ChunkTickets.*;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.nio.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.zip.GZIPOutputStream;

/** Completed actual fresh level-34 holder -> durable INITIALIZE_LIGHT -> existing FULL owner.
 * The native witness is produced by decorated_saved and journal_bytes from the physical result. */
public final class FreshBorderParkTest {
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos CENTER=new ChunkPos(-96,64);
    private static final long TIME=123L;
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final CompoundTag EMPTY=new CompoundTag(new HashMap<>(Map.of("starts",new CompoundTag(Map.of()),"References",new CompoundTag(Map.of()))));
    private static void check(boolean yes,String what){if(!yes)throw new AssertionError(what);}
    private static ChunkNbtDocument with(ChunkNbtDocument doc,String key,Tag tag){
        var fields=new LinkedHashMap<>(doc.tag().children());fields.put(key,tag);return doc.withTag(new CompoundTag(fields));
    }
    private static ChunkNbtDocument at(ChunkNbtDocument doc,ChunkPos pos){
        return with(with(with(doc,"xPos",new IntTag(pos.x())),"zPos",new IntTag(pos.z())),"structures",EMPTY);
    }
    private static byte[] read(Path folder,ChunkPos at)throws IOException{
        try(var file=AnvilRegionFile.openReadOnly(folder,at.regionX(),at.regionZ())){return file.read(at).orElse(null);}
    }
    private static void write(Path folder,ChunkNbtDocument doc)throws IOException{
        var at=doc.position();try(var file=AnvilRegionFile.open(folder,at.regionX(),at.regionZ(),true)){doc.writeTo(file,AnvilCompression.DEFLATE,71);}
    }
    private static void clear(Path folder,ChunkPos at)throws IOException{
        try(var file=AnvilRegionFile.open(folder,at.regionX(),at.regionZ(),true)){file.clear(at,71);}
    }
    private static long seed(){
        var random=WorldgenRandom.legacy(0);long seed=42;
        for(;;seed++){random.setDecorationSeed(seed,CENTER.x()<<4,CENTER.z()<<4);if(random.nextFloat()>=0.1f)return seed;}
    }
    private static CompoundTag settings(Path root)throws Exception{
        var file=root.resolve("data/minecraft/world_gen_settings.dat");Named raw;
        try(var in=Files.newInputStream(file)){raw=NbtCodec.readCompressedNamed(in,NbtCodec.DEFAULT_LIMITS);}
        var envelope=new LinkedHashMap<>(((CompoundTag)raw.tag()).children());
        var data=new LinkedHashMap<>(((CompoundTag)envelope.get("data")).children());
        var dims=new LinkedHashMap<>(((CompoundTag)data.get("dimensions")).children());
        dims.put(DIM,new CompoundTag(Map.of("type",new StringTag(DIM),"generator",new CompoundTag(Map.of(
                "type",new StringTag("minecraft:noise"),"settings",new StringTag(DIM),"biome_source",new CompoundTag(Map.of(
                    "type",new StringTag("minecraft:fixed"),"biome",new StringTag("minecraft:the_void"))))))));
        data.put("dimensions",new CompoundTag(dims));data.put("generate_structures",new ByteTag((byte)0));data.put("seed",new LongTag(seed()));
        var selected=new CompoundTag(data);envelope.put("data",selected);
        try(var zip=new GZIPOutputStream(Files.newOutputStream(file))){zip.write(NbtCodec.writeNamed(new Named(raw.name(),new CompoundTag(envelope))));}
        return selected;
    }
    private static StockWorldGeneration generator(CompoundTag settings)throws IOException{
        return StockWorldGeneration.open(settings,DIM,SurfaceAssets.open(Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_SURFACE_ASSETS")))),
                CarverAssets.open(Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_CARVER_ASSETS")))),
                Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_FEATURE_FACTS"))),null);
    }
    private static String sha(byte[] bytes)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));}
    private static ChunkNbtDocument genuineFull(Path nativeFull)throws Exception{
        byte[] raw=Files.readAllBytes(nativeFull);
        check(sha(raw).equals("10195e6b2352f57cc0a1ee0c6cf194ceab32fb7692eb7f598685fd86d86bdae1"),"authentic native full dependency digest");
        var b=ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);int size=b.getInt();byte[] row=new byte[size];b.get(row);
        var doc=ChunkNbtDocument.read(row);check(doc.status().orElseThrow().equals("minecraft:full")&&new ByteTag((byte)1).equals(doc.tag().children().get("isLightOn")),"real native lit FULL");
        return doc;
    }
    private static final class Jobs extends AbstractExecutorService{
        final ArrayDeque<Runnable> tasks=new ArrayDeque<>();
        void drain(){while(!tasks.isEmpty())tasks.removeFirst().run();}
        public void execute(Runnable r){tasks.addLast(r);}
        public void shutdown(){}
        public List<Runnable> shutdownNow(){return List.of();}
        public boolean isShutdown(){return false;}
        public boolean isTerminated(){return false;}
        public boolean awaitTermination(long timeout,TimeUnit unit){return false;}
    }
    private static final class Witness{
        int proved,parked,readFull,published,freshReads;
        TicketedStockChunks.Storage observe(TicketedStockChunks.Storage storage){
            return (TicketedStockChunks.Storage)java.lang.reflect.Proxy.newProxyInstance(TicketedStockChunks.Storage.class.getClassLoader(),
                    new Class<?>[]{TicketedStockChunks.Storage.class},(proxy,method,args)->{
                try{
                    var value=method.invoke(storage,args);
                    if(method.getName().equals("freshBorderInputs")){
                        freshReads++;if(((TicketedStockChunks.Storage.FreshBorderInputs)value).parkable())proved++;
                    }
                    if(method.getName().equals("parkFreshBorder")&&Boolean.TRUE.equals(value))parked++;
                    if(method.getName().equals("readForTicket")&&value instanceof TicketedStockChunks.SavedRead.Loaded loaded&&loaded.body().isPresent())readFull++;
                    if(method.getName().equals("publishForTicket"))published++;
                    return value;
                }catch(java.lang.reflect.InvocationTargetException failure){throw failure.getCause();}
            });
        }
    }
    private static void add(ChunkDistanceManager graph,int level){graph.addTicket(CENTER.pack(),new Ticket(Type.PREGEN,level));while(graph.update()){}}
    private static void drop(ChunkDistanceManager graph,TicketedStockChunks chunks){graph.removeTicket(CENTER.pack(),Type.PREGEN,34);while(graph.update()){}chunks.reap();}
    private static void advance(ChunkDistanceManager graph,TicketedStockChunks chunks,Jobs jobs)throws IOException{
        add(graph,34);chunks.advance(CENTER);jobs.drain();chunks.advance(CENTER);
        check(chunks.ready(CENTER).isEmpty(),"level-34 holder was presented as FULL");
    }
    private static Map<ChunkPos,byte[]> fill(Path folder,ChunkNbtDocument template)throws IOException{
        var rows=new LinkedHashMap<ChunkPos,byte[]>();
        for(var at:FeatureDependencyPlan.terrainFor(FeatureDependencyPlan.passes(CENTER,1)))if(!at.equals(CENTER)){
            var doc=at(template,at);write(folder,doc);rows.put(at,doc.bytes());
        }
        return rows;
    }
    private static void neighbors(Path folder,Map<ChunkPos,byte[]> source)throws IOException{
        for(var row:source.entrySet())check(Arrays.equals(row.getValue(),read(folder,row.getKey())),"read-only terrain input changed "+row.getKey());
    }
    private static ChunkNbtDocument parked(Path folder)throws IOException{
        var bytes=read(folder,CENTER);check(bytes!=null,"actual fresh border was discarded rather than parked");
        var doc=ChunkNbtDocument.read(bytes);var tags=doc.tag().children();
        check(doc.status().orElseThrow().equals("minecraft:initialize_light")&&!tags.containsKey("isLightOn")
                &&new LongTag(TIME).equals(tags.get("LastUpdate"))&&doc.sections().size()==24,"native INITIALIZE_LIGHT metadata");
        check(((CompoundTag)tags.get("Heightmaps")).children().size()==6&&doc.sections().stream().noneMatch(s->s.tag().children().containsKey("noise_biomes")
                ||s.tag().children().containsKey("SkyLight")||s.tag().children().containsKey("BlockLight")),"native six retained maps, no transient grids/light");
        return doc;
    }
    private static void sameTerrain(ChunkNbtDocument before,ChunkNbtDocument full){
        for(var sec:before.sections()){
            var next=full.section(sec.y()).orElseThrow();
            for(var key:List.of("block_states","biomes"))check(sec.tag().children().get(key).equals(next.tag().children().get(key)),"cold terrain palette changed "+sec.y()+" "+key);
        }
        var a=((CompoundTag)before.tag().children().get("Heightmaps")).children();
        var b=((CompoundTag)full.tag().children().get("Heightmaps")).children();
        for(String key:List.of("WORLD_SURFACE","OCEAN_FLOOR","MOTION_BLOCKING","MOTION_BLOCKING_NO_LEAVES"))check(Objects.equals(a.get(key),b.get(key)),"cold final heightmap changed "+key);
    }
    private static byte[] actual(Path root,ChunkNbtDocument template,boolean controls)throws Exception{
        SavedWorldStartTest.setUp(root);var settings=settings(root);var folder=root.resolve("dimensions/minecraft/overworld/region");
        var halo=fill(folder,template);var stock=generator(settings);
        byte[] bytes;
        try(var owner=SavedWorldStart.open(root)){
            var disk=owner.openStockChunkStorage(DIM,settings,TICKS,FreshStockLighting::project);
            var witness=new Witness();var graph=new ChunkDistanceManager();var jobs=new Jobs();
            try(var chunks=new TicketedStockChunks(graph,witness.observe(disk),stock,jobs,true,TICKS,()->TIME)){
                if(controls){
                    // Request withdrawn before the actual job runs; no physical center.
                    add(graph,34);chunks.advance(CENTER);drop(graph,chunks);jobs.drain();chunks.reapWithdrawals();
                    check(read(folder,CENTER)==null&&witness.parked==0,"withdrawn fresh job wrote terrain");
                    var edge=halo.keySet().iterator().next();advance(graph,chunks,jobs);
                    write(folder,with(ChunkNbtDocument.read(halo.get(edge)),"LastUpdate",new LongTag(99)));
                    drop(graph,chunks);jobs.drain();
                    check(read(folder,CENTER)==null&&witness.parked==0,"stale physical fresh cut was accepted");
                    write(folder,ChunkNbtDocument.read(halo.get(edge)));
                    advance(graph,chunks,jobs);
                    var newer=at(template,CENTER);write(folder,newer);drop(graph,chunks);jobs.drain();
                    check(Arrays.equals(read(folder,CENTER),newer.bytes())&&witness.parked==0,"fresh proto superseded newer FULL");
                    clear(folder,CENTER);
                }
                advance(graph,chunks,jobs);
                check(read(folder,CENTER)==null,"fresh border wrote before owner retirement");
                if(controls)drop(graph,chunks);else chunks.stopLaunching();jobs.drain();
                var doc=parked(folder);bytes=doc.bytes();
                check(witness.parked==1&&witness.proved==(controls?3:1)&&witness.published==0,"actual completed missing border ownership");
                neighbors(folder,halo);
            }
        }
        // Cold level-34 hold is already physical; a later FULL uses the
        // ordinary retained decoder, not another generation feature pass.
        byte[] fullBytes;
        try(var owner=SavedWorldStart.open(root)){
            var witness=new Witness();var graph=new ChunkDistanceManager();var jobs=new Jobs();
            var disk=owner.openStockChunkStorage(DIM,settings,TICKS,FreshStockLighting::project);
            try(var chunks=new TicketedStockChunks(graph,witness.observe(disk),stock,jobs,true,TICKS,()->TIME)){
                advance(graph,chunks,jobs);
                check(Arrays.equals(read(folder,CENTER),bytes),"cold rehold rewrote partial");
                drop(graph,chunks);jobs.drain();
                check(Arrays.equals(read(folder,CENTER),bytes)&&witness.parked==0,"cold retained border parked twice");
                advance(graph,chunks,jobs);add(graph,33);
                for(int i=0;i<20&&chunks.ready(CENTER).isEmpty();i++){chunks.advance(CENTER);jobs.drain();chunks.advance(CENTER);}
                check(chunks.ready(CENTER).isPresent()&&witness.freshReads==0&&witness.published==0&&witness.readFull==1,"cold ordinary retained source was regenerated");
                var full=chunks.full(CENTER).orElseThrow().document();
                check(full.status().orElseThrow().equals("minecraft:full"),"retained source did not finish");
                sameTerrain(ChunkNbtDocument.read(bytes),full);fullBytes=full.bytes();
            }
        }
        try(var owner=SavedWorldStart.open(root)){
            var disk=owner.openStockChunkStorage(DIM,settings,TICKS,FreshStockLighting::project);
            var full=disk.load(CENTER).orElseThrow().document();
            check(Arrays.equals(fullBytes,full.bytes()),"cold FULL receipt differs");
        }
        // FULL lighting can update its proper eight neighbors. All other
        // physical generation-only dependencies must remain exact.
        for(var row:halo.entrySet())if(Math.abs(row.getKey().x()-CENTER.x())>1||Math.abs(row.getKey().z()-CENTER.z())>1)
            check(Arrays.equals(row.getValue(),read(folder,row.getKey())),"cold FULL wrote distant rank dependency");
        System.out.printf("actual fresh border: %d unchanged park dependencies, %d retained bytes, %d FULL bytes, exact cold and no second feature pass%n",halo.size(),bytes.length,fullBytes.length);
        return bytes;
    }
    private static void delete(Path root)throws IOException{try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    public static void main(String[] args)throws Exception{
        check(args.length==3,"prepare <native FULL rows> <physical output> or compare <native FULL rows> <native framed output>");
        var root=Files.createTempDirectory("actual-fresh-border-park");
        try{
            var bytes=actual(root,genuineFull(Path.of(args[1])),args[0].equals("compare"));
            if(args[0].equals("prepare")){Files.write(Path.of(args[2]),bytes);return;}
            var framed=Files.readAllBytes(Path.of(args[2]));check(sha(framed).equals("4922e31c6a29f595ac77d374b0a872bd72bb8b6390ad5ef6cbf5b4f4c81fa9b1"),"native framed witness digest");
            check(ByteBuffer.wrap(framed).getInt()==framed.length-4&&framed[4]==3,"native stored framing");
            var raw=Arrays.copyOfRange(framed,5,framed.length);
            check(Arrays.equals(raw,bytes),"actual native decorated_saved/journal_bytes differs: "+raw.length+" != "+bytes.length+" native "+sha(raw)+" java "+sha(bytes));
            System.out.println("actual native level34 saved bytes exact: "+raw.length+" SHA-256 "+sha(raw)+"; three withdrawn/stale/newer FULL refusals");
        }finally{delete(root);}
    }
}
