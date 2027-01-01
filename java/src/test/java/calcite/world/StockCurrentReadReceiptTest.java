package calcite.world;

import calcite.game.ChunkDistanceManager;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.runtime.TicketedStockChunks;
import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/** Current immutable physical root: one saved-input classification body,
 * while the existing locked FULL read and publish still check their source. */
public final class StockCurrentReadReceiptTest {
    private static final String DIM="fixture:flat";
    private static final ChunkPos LIT=new ChunkPos(-33,-33),FEATURES=new ChunkPos(-33,-32),
            INIT=new ChunkPos(-32,-33),FULL=new ChunkPos(-32,-32),OLD=new ChunkPos(-34,-34);
    private static final List<ChunkPos> ROWS=List.of(LIT,FEATURES,INIT,FULL,OLD);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final Comparator<ChunkPos> LOOK=Comparator.comparingInt(ChunkPos::regionX)
            .thenComparingInt(ChunkPos::regionZ).thenComparingInt(ChunkPos::x).thenComparingInt(ChunkPos::z);

    public static void main(String[] args)throws Exception{
        String env=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(env==null){StandaloneSkip.missing("verified stock generation assets");return;}
        var assets=Path.of(env);Path root=Files.createTempDirectory("current-read-receipt");
        try{
            setup(root);Path region=root.resolve("dimensions/fixture/flat/region");Files.createDirectories(region);
            var initial=new HashMap<ChunkPos,byte[]>();var now=new HashMap<ChunkPos,byte[]>();
            byte[] packet;
            try(var world=SavedWorldStart.open(root);var pool=Executors.newSingleThreadExecutor()){
                var src=world.stockGeneration(DIM,SurfaceAssets.open(assets.resolve("surface.json.gz")),null,assets.resolve("features.gz"),null);
                var docs=makeRows(src);for(var doc:docs.values()){write(region,doc.position(),doc);initial.put(doc.position(),doc.bytes());}
                var disk=world.openStockChunkStorage(DIM,src.settings(),TICKS,FreshStockLighting::project);
                match(disk.neighbors(LIT),initial);match(disk.neighbors(LIT),initial);unchanged(region,initial);
                nativeRoots(root,region,initial);unchanged(region,initial);
                var refused=disk.readForTicket(LIT,new AtomicBoolean(false),src,null);
                check(refused instanceof TicketedStockChunks.SavedRead.Loaded l&&l.body().isEmpty(),"withdrawn source admitted");
                unchanged(region,initial);
                try(var chunks=new TicketedStockChunks(graph(LIT),disk,src,pool,true,TICKS,()->42L)){
                    chunks.advance(LIT);pool.submit(()->{}).get(30,TimeUnit.SECONDS);chunks.advance(LIT);
                    var body=disk.load(LIT).orElseThrow();
                    check(body.document().status().filter("minecraft:full"::equals).isPresent(),"actual current lit source not promoted");
                    check(body.document().tag().children().get("fixture:source_marker").equals(new IntTag(1)),"physical source field lost");
                    packet=body.packet().encode();
                    now.putAll(initial);now.put(LIT,physical(region,LIT));
                    check(!Arrays.equals(now.get(LIT),initial.get(LIT)),"FULL promotion never wrote");
                    unchanged(region,now);
                }
                match(disk.neighbors(LIT),now);nativeRoots(root,region,now);unchanged(region,now);
            }
            try(var cold=SavedWorldStart.open(root)){
                var disk=cold.openStockChunkStorage(DIM,settings(root),TICKS,FreshStockLighting::project);
                match(disk.neighbors(LIT),now);
                check(Arrays.equals(packet,disk.load(LIT).orElseThrow().packet().encode()),"cold promoted packet changed");
                unchanged(region,now);
                refusal(disk,region);
            }
            System.out.println("current physical roots: five exact FULL/FEATURES/INIT_LIGHT/LIGHT/old-marked inputs, actual lit holder promoted with other four bytes unchanged; cold "+packet.length+" packet bytes, strict future/position refusal");
        }finally{try(var files=Files.walk(root)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    }
    private static ChunkDistanceManager graph(ChunkPos at){
        var graph=new ChunkDistanceManager();graph.addTicket(at.pack(),new Ticket(Type.PREGEN,33));while(graph.update()){}return graph;
    }
    private static CompoundTag settings(Path root)throws IOException{
        try(var in=new GZIPInputStream(Files.newInputStream(root.resolve("data/minecraft/world_gen_settings.dat")))){
            return (CompoundTag)((CompoundTag)NbtCodec.readNamed(in.readAllBytes(),NbtCodec.DEFAULT_LIMITS).tag()).children().get("data");
        }
    }
    private static Tag layer(int h,String name){return new CompoundTag(Map.of("height",new IntTag(h),"block",new StringTag("minecraft:"+name)));}
    private static void setup(Path root)throws Exception{
        SavedWorldStartTest.setUp(root);Path path=root.resolve("data/minecraft/world_gen_settings.dat");
        Named named;try(var in=new GZIPInputStream(Files.newInputStream(path))){named=NbtCodec.readNamed(in.readAllBytes(),NbtCodec.DEFAULT_LIMITS);}
        var wrapper=new LinkedHashMap<>(((CompoundTag)named.tag()).children());
        var data=new LinkedHashMap<>(((CompoundTag)wrapper.get("data")).children());
        var dimensions=new LinkedHashMap<>(((CompoundTag)data.get("dimensions")).children());
        var flat=new CompoundTag(Map.of("layers",new ListTag(10,List.of(layer(1,"bedrock"),layer(2,"dirt"),layer(1,"grass_block"))),
                "biome",new StringTag("minecraft:plains")));
        dimensions.put(DIM,new CompoundTag(Map.of("type",new StringTag("minecraft:overworld"),"generator",
                new CompoundTag(Map.of("type",new StringTag("minecraft:flat"),"settings",flat)))));
        data.put("generate_structures",new ByteTag((byte)0));data.put("dimensions",new CompoundTag(dimensions));
        wrapper.put("data",new CompoundTag(data));
        try(var out=new GZIPOutputStream(Files.newOutputStream(path))){out.write(NbtCodec.writeNamed(new Named(named.name(),new CompoundTag(wrapper))));}
    }
    private static Map<ChunkPos,FreshStockDecoration.Column> generated(StockWorldGeneration src,ChunkPos at)throws IOException{
        var cohort=src.begin(at);while(cohort.advance()){}return cohort.take().orElseThrow();
    }
    private static ChunkNbtDocument stage(ChunkNbtDocument doc,String status,int marker,boolean old){
        var fields=new LinkedHashMap<>(doc.tag().children());
        fields.put("status",new StringTag("minecraft:"+status));fields.put("fixture:source_marker",new IntTag(marker));
        if(!status.equals("full"))fields.putIfAbsent("entities",new ListTag(0,List.of()));
        if(old)fields.put("blending_data",new CompoundTag(Map.of("min_section",new IntTag(0),"max_section",new IntTag(16))));
        return doc.withTag(new CompoundTag(fields));
    }
    private static Map<ChunkPos,ChunkNbtDocument> makeRows(StockWorldGeneration src)throws IOException{
        var columns=generated(src,LIT);
        var lit=stage(FreshStockLighting.finish(LIT,columns,true,TICKS,42).document(),"light",1,false);
        var features=stage(FreshStockLighting.parkOrdinaryInitializeLight(columns.get(FEATURES),42),"features",2,false);
        var init=stage(FreshStockLighting.parkOrdinaryInitializeLight(columns.get(INIT),42),"initialize_light",3,false);
        var full=stage(FreshStockLighting.finish(FULL,generated(src,FULL),true,TICKS,42).document(),"full",4,false);
        var old=stage(FreshStockLighting.parkOrdinaryInitializeLight(columns.get(OLD),42),"initialize_light",5,true);
        return Map.of(LIT,lit,FEATURES,features,INIT,init,FULL,full,OLD,old);
    }
    private static void write(Path region,ChunkPos slot,ChunkNbtDocument doc)throws IOException{
        try(var file=AnvilRegionFile.open(region,slot.regionX(),slot.regionZ(),true)){file.write(slot,doc.bytes(),AnvilCompression.DEFLATE,42);}
    }
    private static byte[] physical(Path region,ChunkPos at)throws IOException{
        try(var f=AnvilRegionFile.openReadOnly(region,at.regionX(),at.regionZ())){return f.read(at).orElseThrow();}
    }
    private static void unchanged(Path region,Map<ChunkPos,byte[]> before)throws IOException{
        for(var e:before.entrySet())check(Arrays.equals(e.getValue(),physical(region,e.getKey())),"physical source changed "+e.getKey());
    }
    private static void match(List<ChunkNbtDocument> docs,Map<ChunkPos,byte[]> expected)throws IOException{
        var order=expected.keySet().stream().sorted(LOOK).toList();check(docs.size()==order.size(),"wrong current root cut");
        for(int i=0;i<order.size();i++)check(docs.get(i).position().equals(order.get(i))&&Arrays.equals(docs.get(i).bytes(),expected.get(order.get(i))),
                "decoded current transfer changed "+order.get(i));
    }
    private static void nativeRoots(Path root,Path region,Map<ChunkPos,byte[]> expected)throws Exception{
        String exe=System.getenv("CALCITE_TEST_GENERATION_INPUT_NATIVE");if(exe==null)return;
        Path out=Files.createTempFile(root,"native-rows-", ".bin"),err=Files.createTempFile(root,"native-errors-", ".txt");
        var process=new ProcessBuilder(exe,region.toString()).redirectOutput(out.toFile()).redirectError(err.toFile()).start();
        try{
            check(process.waitFor(20,TimeUnit.SECONDS)&&process.exitValue()==0,"native physical read failed "+Files.readString(err));
            var raw=ByteBuffer.wrap(Files.readAllBytes(out)).order(ByteOrder.LITTLE_ENDIAN);
            int exact=0,count=0,rawBytes=0;
            for(var at:ROWS){
                check(at.equals(new ChunkPos(raw.getInt(),raw.getInt())),"native read position/order");
                check(raw.get()==(at.equals(OLD)?1:0),"native old classification "+at);
                byte[] bytes=new byte[raw.getInt()];raw.get(bytes);
                var actual=ChunkNbtDocument.read(bytes);var java=ChunkNbtDocument.read(expected.get(at));
                check(actual.tag().equals(java.tag()),"native physical root differs "+at);
                if(Arrays.equals(bytes,expected.get(at))){exact++;rawBytes+=bytes.length;}count++;
            }
            check(!raw.hasRemaining(),"native trailing physical roots");
            System.out.println("actual native RegionStorage.read/is_old_chunk "+count+" exact typed physical roots, "+exact+" raw-order identical ("+rawBytes+" bytes)");
        }finally{process.destroyForcibly();Files.deleteIfExists(out);Files.deleteIfExists(err);}
    }
    private static void refusal(TicketedStockChunks.Storage disk,Path region)throws IOException{
        var wrong=new ChunkPos(160,160);var future=new ChunkPos(320,320);
        var misplaced=ChunkNbtDocument.createFull(new ChunkPos(161,160),-4);write(region,wrong,misplaced);
        var doc=ChunkNbtDocument.createFull(future,-4);var fields=new LinkedHashMap<>(doc.tag().children());
        fields.put("DataVersion",new IntTag(ChunkNbtDocument.DATA_VERSION_26_4_1+1));doc=doc.withTag(new CompoundTag(fields));write(region,future,doc);
        var before=Map.of(wrong,physical(region,wrong),future,physical(region,future));
        try{disk.neighbors(wrong);throw new AssertionError("wrong current root transferred");}
        catch(IOException e){check(e.getMessage().contains("position differs"),"wrong position refusal "+e);}
        try{disk.neighbors(future);throw new AssertionError("future root transferred");}
        catch(IOException e){check(e.getMessage().contains("future chunk version"),"wrong future refusal "+e);}
        unchanged(region,before);
    }
    private static void check(boolean ok,String detail){if(!ok)throw new AssertionError(detail);}
}
