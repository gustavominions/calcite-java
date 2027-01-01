package calcite.world;

import calcite.runtime.StockMapScaling;
import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.wire.StockItemTransient.MapStep;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;

/** Real ordinary map store: loan the exact cached result source, return it,
 * then allocate the old durable map family. Not a second map authority. */
public final class StockMapResultLeaseTest {
    private static final String FOLDER="data/minecraft/maps/";
    private static final List<Integer> READ=List.of(9,7,14,5,13,12,10,8);
    private record Result(int source,int created,MapStep step){}
    private static final List<Result> MADE=List.of(new Result(9,15,MapStep.SCALE),new Result(5,16,MapStep.LOCK),
            new Result(7,17,MapStep.SCALE),new Result(15,18,MapStep.LOCK));
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static byte[] raw(Path file)throws IOException{return AnvilCompression.GZIP.decompress(Files.readAllBytes(file));}
    private static CompoundTag data(Path path)throws IOException{
        return (CompoundTag)((CompoundTag)NbtCodec.readNamed(raw(path),NbtCodec.DEFAULT_LIMITS).tag()).children().get("data");
    }
    private static Stack preview(int id,MapStep step){
        return new Stack(StockItemData.id("minecraft:filled_map"),1,List.of(new Change(Component.MAP_ID,new NumberValue(id)),
                new Change(Component.MAP_POST_PROCESSING,step)));
    }
    private static int id(Stack out){
        check(out.patch().stream().noneMatch(c->c.component()==Component.MAP_POST_PROCESSING),"transient result escaped");
        return ((NumberValue)out.patch().stream().filter(c->c.component()==Component.MAP_ID).findFirst().orElseThrow().value()).value();
    }
    private static StockMapScaling.MapData seed(int id){
        var p=new byte[16384];p[100+id]=(byte)(40+id);p[16383]=(byte)(215-id);
        return new StockMapScaling.MapData("minecraft:overworld",0,0,id==14?4:0,id%2==0,false,id==13,
                new StockMapScaling.SavedContents(new ByteArrayTag(p),null,null,null));
    }
    private static void snapshot(Path witness,Path physical,String part,int map)throws IOException{
        if(witness==null)return;
        Files.copy(physical,Files.createDirectories(witness.resolve(part)).resolve(map+".dat"),StandardCopyOption.REPLACE_EXISTING);
    }
    private static StockMapScaling.Store realStore(StockMapScaling maps)throws Exception{
        // The production Store is intentionally not exposed by the world.
        // Observe that actual private owner, never a standalone test store.
        var f=StockMapScaling.class.getDeclaredField("store");f.setAccessible(true);return (StockMapScaling.Store)f.get(maps);
    }
    private static Map<?,?> cache(StockMapScaling.Store store)throws Exception{
        var f=store.getClass().getDeclaredField("maps");f.setAccessible(true);return (Map<?,?>)f.get(store);
    }
    private interface Action{void run()throws IOException;}
    private static void refuses(Action action){
        try{action.run();throw new AssertionError("map owner admitted reentry while source lent");}
        catch(IllegalStateException expected){check(expected.getMessage().equals("stock map result source is still lent"),"wrong lease refusal");}
        catch(IOException failure){throw new AssertionError(failure);}
    }
    private static void edit(StockMapScaling.Store store,int id,StockMapScaling.MapData before)throws Exception{
        var p=before.contents().colors().value();p[200+id]=99;
        var raster=StockMapScaling.MapData.class.getDeclaredMethod("withDryRaster",byte[].class);raster.setAccessible(true);
        var after=(StockMapScaling.MapData)raster.invoke(before,(Object)p);
        check(store.replaceRaster(id,before,after,List.of()),"ordinary source raster edit refused");
    }
    public static void main(String[] args)throws Exception{
        Path witness=args.length==1?Path.of(args[0]):null;
        Path root=Files.createTempDirectory("stock-map-source-loan"),world=Files.createDirectory(root.resolve("world")),logs=Files.createDirectory(root.resolve("rescue"));
        try{
            SavedWorldStartTest.setUp(world);var folder=Files.createDirectories(world.resolve(FOLDER));
            for(int map:READ){var path=folder.resolve(map+".dat");WorldTimeFiles.writeMapData(WorldTimeFiles.Image.capture(path),seed(map).packedData());snapshot(witness,path,"before",map);}
            var index=folder.resolve("last_id.dat");WorldTimeFiles.writeMapData(WorldTimeFiles.Image.capture(index),new CompoundTag(Map.of("map",new IntTag(14))));
            var initialBytes=new HashMap<Integer,byte[]>();for(int map:READ)initialBytes.put(map,Files.readAllBytes(folder.resolve(map+".dat")));
            var created=new LinkedHashMap<Integer,StockMapScaling.MapData>();var exact=new LinkedHashMap<Integer,byte[]>();var rawTotal=0L;
            try(var owner=SavedWorldStart.openWithRescueJournal(world,logs,"world",16L<<20)){
                check(owner.coalesceJournaledOrdinaryRegionSync(),"ordinary rescue policy");
                var maps=owner.stockMapScaling();var store=realStore(maps);var cache=cache(store);
                for(int map:READ)check(maps.snapshot(map).equals(seed(map)),"initial exact physical source");
                var before=maps.snapshot(9);var original=Files.readAllBytes(index);
                owner.rescueTick(29);
                // A loan removes the exact cached row, excludes second consumers
                // and persistence, and returns it even after a throwing derivation.
                var abort=new IllegalArgumentException("fixture derivation failed");
                try{store.withResultSource(9,value->{
                    check(value==before&&!cache.containsKey(9)&&cache.size()==7,"source not physically lent from actual map cache");
                    refuses(()->maps.snapshot(9));refuses(()->maps.snapshot(7));
                    refuses(()->store.withResultSource(7,v->v));refuses(()->store.rasterWritable(9,before));
                    refuses(()->owner.checkpointStockMapFrames());refuses(()->owner.captureOrdinaryMapCheckpoint());refuses(()->store.create(before));
                    throw abort;
                });throw new AssertionError("throwing derivation swallowed");}
                catch(IllegalArgumentException failure){check(failure==abort,"wrong derivation exception");}
                check(maps.snapshot(9)==before&&cache.size()==8&&Arrays.equals(original,Files.readAllBytes(index)),"failed loan stranded source or wrote index");
                check(Files.notExists(folder.resolve("15.dat")),"failed loan allocated ID");
                check(owner.captureOrdinaryMapCheckpoint()==null,"read-only failed source loan became dirty");
                // Missing sources cannot create a map; repeated source
                // previews on an actual physical map keep its value.
                check(id(maps.process(preview(999,MapStep.SCALE)))==999,"missing map result changed");
                check(maps.apply(9)==0&&maps.snapshot(9)==before,"preview changed cache owner");
                check(Files.notExists(folder.resolve("15.dat")),"refusal allocated ID");
                for(var step:MADE){
                    var source=maps.snapshot(step.source());owner.rescueTick(30+step.created());
                    check(id(maps.process(preview(step.source(),step.step())))==step.created(),"ordinary result ID changed");
                    check(maps.snapshot(step.source())==source,"ordinary result stranded original cache source");
                    var dest=folder.resolve(step.created()+".dat");var after=maps.snapshot(step.created());
                    check(after.packedData().equals(data(dest)),"new physical map differs from actual cache");
                    created.put(step.created(),after);exact.put(step.created(),Files.readAllBytes(dest));rawTotal+=raw(dest).length;
                    snapshot(witness,dest,"after",step.created());
                }
                var read=RescueJournalFrames.read(Files.readAllBytes(logs.resolve("journal-1.bin")));
                check(read.problem()==null&&read.torn()==0&&read.batches().size()==4,"source or extra ID unexpectedly journaled");
                for(int i=0;i<MADE.size();i++){
                    int createdId=MADE.get(i).created();var row=read.batches().get(i);
                    check(row.tick()==30+createdId&&row.records().size()==2,"native result family cut");
                    check(row.records().getFirst().key().equals(FOLDER+"last_id.dat")&&row.records().getLast().key().equals(FOLDER+createdId+".dat")&&
                            Arrays.equals(row.records().getLast().payload(),exact.get(createdId)),"result wasn't old index-first physical family");
                }
                for(int map:READ)check(Arrays.equals(initialBytes.get(map),Files.readAllBytes(folder.resolve(map+".dat"))),"original result source changed");
                // Dirty existing source is not retired or reloaded by a loan.
                edit(store,9,before);var dirty=maps.snapshot(9);
                check(store.withResultSource(9,v->{check(v==dirty&&!cache.containsKey(9),"younger source not lent");return v;})==dirty,
                        "younger source loan returned wrong object");
                check(maps.snapshot(9)==dirty&&Arrays.equals(initialBytes.get(9),Files.readAllBytes(folder.resolve("9.dat"))),"dirty lease changed disk or lost edit");
                owner.rescueTick(60);owner.checkpointStockMapFrames();
                check(dirty.packedData().equals(data(folder.resolve("9.dat"))),"dirty source lost at later checkpoint");
            }
            try(var owner=SavedWorldStart.openWithRescueJournal(world,logs,"world",16L<<20)){
                for(var e:created.entrySet())check(owner.stockMapScaling().snapshot(e.getKey()).equals(e.getValue())&&
                        Arrays.equals(exact.get(e.getKey()),Files.readAllBytes(folder.resolve(e.getKey()+".dat"))),"cold result map changed");
                check(owner.stockMapScaling().snapshot(9).contents().colors().value()[209]==99,"cold younger source lost");
            }
            System.out.println("StockMapResultLeaseTest: eight actual saved sources, four returned+allocated exact physical map results ("+rawTotal+" raw bytes), seven reentry refusals, throwing derivation returned, missing source refused, pending raster survived cold");
        }finally{try(var files=Files.walk(root)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    }
}
