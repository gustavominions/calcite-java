package calcite;

import calcite.runtime.*;
import calcite.world.*;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayJoinPackets.Difficulty;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.util.concurrent.*;
import static calcite.OnlineStockSavedDataCheckpointTest.*;

/** The actual ordinary periodic owner hands existing physical map data to
 * its serial file lane. Earlier and younger edits use the same stock map CAS
 * as the real frame/raster/banner owners, without admitting a peer. */
public final class OnlineStockMapCheckpointTest {
    private static final List<Integer> IDS=List.of(7,8,9,10,11,12,13,14);
    private static final Method RASTER,REPLACE;
    static{
        try{
            RASTER=StockMapScaling.MapData.class.getDeclaredMethod("withDryRaster",byte[].class);
            REPLACE=StockMapScaling.class.getDeclaredMethod("replaceRaster",int.class,
                    StockMapScaling.MapData.class,StockMapScaling.MapData.class,List.class);
            RASTER.setAccessible(true);REPLACE.setAccessible(true);
        }catch(ReflectiveOperationException failure){throw new ExceptionInInitializerError(failure);}
    }

    private static Path file(Path root,int id){return root.resolve("data/minecraft/maps/"+id+".dat");}
    private static byte[] bytes(Path root,int id)throws IOException{return Files.readAllBytes(file(root,id));}
    private static Object key(Path path)throws IOException{
        return Files.readAttributes(path,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS).fileKey();
    }
    private static CompoundTag map(Path root,int id)throws IOException{
        return (CompoundTag)((CompoundTag)NbtCodec.readCompressedNamed(Files.newInputStream(file(root,id)),
                NbtCodec.DEFAULT_LIMITS).tag()).children().get("data");
    }
    private static void seed(Path root)throws IOException{
        Files.createDirectories(file(root,7).getParent());
        for(int id:IDS){
            // All these shapes already meet the exact ordinary raster gate.
            // Optional keys and their independent marker rows are deliberately
            // present in different combinations, including colliding fields.
            int scale=switch(id){case 8->1;case 11->2;case 14->4;default->0;};
            boolean tracking=id!=9&&id!=11,unlimited=id==10||id==11||id==14;
            Tag banners=null,frames=null;
            if(id==12||id==14){
                var banner=new LinkedHashMap<String,Tag>();
                banner.put("name",new StringTag("native marker"));
                banner.put("color",new StringTag("red"));
                banner.put("pos",new IntArrayTag(new int[]{id,70,-id}));
                banners=new ListTag(10,List.of(new CompoundTag(banner)));
            }
            if(id==13||id==14){
                var frame=new LinkedHashMap<String,Tag>();
                frame.put("entity_id",new IntTag(701+id));
                frame.put("rotation",new IntTag(90));
                frame.put("pos",new IntArrayTag(new int[]{id,71,-id}));
                frames=new ListTag(10,List.of(new CompoundTag(frame)));
            }
            var contents=new StockMapScaling.SavedContents(new ByteArrayTag(new byte[16384]),banners,frames,null);
            var data=new StockMapScaling.MapData("minecraft:overworld",0,0,scale,tracking,unlimited,false,contents);
            check(data.dryRasterSource(),"existing varied raster source "+id);
            var envelope=new java.util.HashMap<String,Tag>();
            envelope.put("data",data.packedData());envelope.put("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION));
            Files.write(file(root,id),AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named("",new CompoundTag(envelope)))));
        }
    }
    // Both reflections invoke existing stock operations (not a separate store,
    // not direct dirty-map mutation or a synthetic checkpoint implementation).
    private static boolean edit(StockMapScaling maps,int id,int at,int color)throws Exception{
        var before=maps.snapshot(id);var colors=before.contents().colors().value();colors[at]=(byte)color;
        var after=(StockMapScaling.MapData)RASTER.invoke(before,(Object)colors);
        return (Boolean)REPLACE.invoke(maps,id,before,after,List.of());
    }
    private static void changed(StockMapScaling maps,int id,int at,int color)throws Exception{
        check(edit(maps,id,at,color),"held map edit refused "+id);
    }
    private static void first(StockMapScaling maps)throws Exception{
        for(int id:IDS)changed(maps,id,100+id,40+id);
    }
    private static void color(Path root,int id,int at,int expected)throws IOException{
        check(((ByteArrayTag)map(root,id).children().get("colors")).get(at)==(byte)expected,"physical map "+id+" at "+at);
    }
    private static List<byte[]> images(Path root)throws IOException{
        var result=new ArrayList<byte[]>();for(int id:IDS)result.add(bytes(root,id));return result;
    }
    private static void same(Path root,List<byte[]> old,String why)throws IOException{
        for(int i=0;i<IDS.size();i++)check(Arrays.equals(bytes(root,IDS.get(i)),old.get(i)),why+" "+IDS.get(i));
    }
    private static String digest(byte[] raw){
        try{return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(raw));}
        catch(java.security.NoSuchAlgorithmException impossible){throw new AssertionError(impossible);}
    }
    private static void proof(Path root,Path out,String phase)throws IOException{
        if(!phase.equals("before")){
            try(var input=OnlineStockMapCheckpointTest.class.getResourceAsStream("/calcite/runtime/stock-map-checkpoint-native.tsv")){
                if(input==null)throw new IOException("missing pinned native physical map receipt");
                var rows=new String(input.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8).lines().filter(row->row.startsWith(phase+"\t")).toList();
                check(rows.size()==IDS.size(),"native map reference count "+phase);
                for(var row:rows){
                    var fields=row.split("\t");int id=Integer.parseInt(fields[1]);
                    byte[] raw=AnvilCompression.GZIP.decompress(bytes(root,id));
                    check(raw.length==Integer.parseInt(fields[2])&&digest(raw).equals(fields[3]),"native full map image "+phase+" "+id);
                }
            }
        }
        if(out==null)return;var dir=Files.createDirectories(out.resolve(phase));
        for(int id:IDS)Files.copy(file(root,id),dir.resolve(id+".dat"));
    }
    private static void healthy(Path root,Path assets,PinnedVanillaRegistrySnapshot registry,Path out)throws Exception{
        StockWorldInitializer.createFlat(root,assets,42);seed(root);
        try(var save=SavedWorldStart.openWithPlayerPoseContinuity(root);var lane=Executors.newSingleThreadExecutor()){
            var owner=open(save,lane,assets,registry,true);var maps=save.stockMapScaling();
            try{
                var old=images(root);var keys=new ArrayList<Object>();for(int id:IDS)keys.add(key(file(root,id)));
                byte[] level=Files.readAllBytes(root.resolve("level.dat"));proof(root,out,"before");
                first(maps);owner.changeDifficulty(Difficulty.HARD);long captured=owner.gameTime();
                try(var gate=new Gate(lane)){
                    owner.bringAutosaveForward(1);check(owner.completedTick(6000),"periodic map cut");
                    same(root,old,"old image while actual storage lane held");
                    try{save.checkpointStockMapFrames();throw new AssertionError("explicit synchronous map save overtook receipt");}
                    catch(IOException expected){check(expected.getMessage().contains("map checkpoint"),expected.toString());}
                    changed(maps,7,200,31);changed(maps,8,200,35);
                    try{save.close();throw new AssertionError("map receipt let go of lease");}
                    catch(IOException expected){check(expected.getMessage().contains("saved data checkpoint"),expected.toString());}
                    step(owner);step(owner);
                    check(owner.gameTime()==captured+2,"two later world ticks blocked");
                    check(!owner.completedTick(6000),"unexpected second checkpoint");
                    same(root,old,"old image after two real ticks");
                    check(Arrays.equals(level,Files.readAllBytes(root.resolve("level.dat"))),"early level publication");
                }
                drain(lane);
                for(int id:IDS){color(root,id,100+id,40+id);color(root,id,200,0);}
                for(int i=0;i<IDS.size();i++)
                    check(!keys.get(i).equals(key(file(root,IDS.get(i)))),"map stage was not physically moved");
                proof(root,out,"cut");
                check(Arrays.equals(level,Files.readAllBytes(root.resolve("level.dat"))),"completed worker published metadata before acceptance");
                refuseEarlyMetadata(save);
                // A further exact edit after physical rename, but before the
                // live owner collects the earlier published source.
                changed(maps,7,201,51);changed(maps,9,200,53);
                check(!owner.completedTick(6000),"collect map family");drain(lane);
                check(LevelDatFile.readCurrent(root).time()==captured,"metadata not from captured turn");
                check(Arrays.equals(level,Files.readAllBytes(root.resolve("level.dat_old"))),"old primary backup changed");
                owner.checkpointLocalWorld();
                color(root,7,200,31);color(root,7,201,51);color(root,8,200,35);color(root,9,200,53);
                for(int id:IDS)color(root,id,100+id,40+id);
                proof(root,out,"next");
                owner.close();
            }catch(Throwable failure){
                try{owner.close();}catch(Throwable close){if(close!=failure)failure.addSuppressed(close);}throw failure;
            }
        }
        try(var cold=SavedWorldStart.open(root)){
            var maps=cold.stockMapScaling();
            for(int id:IDS)check(maps.snapshot(id).packedData().equals(map(root,id)),"cold held map "+id);
        }
        System.out.println("8 physical map rows; map-only periodic handoff; 2 later actual ticks; edits before move and after durable move, before receipt; 8 cold exact maps");
    }
    private static void refused(Path root,Path assets,PinnedVanillaRegistrySnapshot registry)throws Exception{
        StockWorldInitializer.createFlat(root,assets,42);seed(root);
        var save=SavedWorldStart.openWithPlayerPoseContinuity(root);
        try(var lane=Executors.newSingleThreadExecutor()){
            var owner=open(save,lane,assets,registry,true);var maps=save.stockMapScaling();
            var old=images(root);byte[] level=Files.readAllBytes(root.resolve("level.dat"));
            first(maps);Path original=file(root,8);Path held=original.resolveSibling("held-original");
            Object beforeKey=key(original);
            try(var gate=new Gate(lane)){
                owner.bringAutosaveForward(1);check(owner.completedTick(6000),"periodic source refusal");
                Files.move(original,held);Files.copy(held,original);
                check(!beforeKey.equals(key(original)),"actual same-byte foreign inode not created");
                check(!edit(maps,8,201,35),"foreign same-byte source accepted for younger edit");
                changed(maps,9,200,53);
            }
            drain(lane);
            color(root,7,107,47);
            for(int i=1;i<IDS.size();i++)check(Arrays.equals(bytes(root,IDS.get(i)),old.get(i)),"refused suffix changed "+IDS.get(i));
            try{owner.completedTick(6000);throw new AssertionError("foreign inode accepted");}
            catch(IOException expected){check(expected.getMessage().contains("identity changed"),expected.toString());}
            check(Arrays.equals(level,Files.readAllBytes(root.resolve("level.dat"))),"failed map family published metadata");
            Files.move(held,original,StandardCopyOption.REPLACE_EXISTING);
            check(beforeKey.equals(key(original)),"exact held inode not restored");
            byte[] accepted=bytes(root,7);Object acceptedKey=key(file(root,7));
            owner.checkpointLocalWorld();
            check(Arrays.equals(accepted,bytes(root,7))&&acceptedKey.equals(key(file(root,7))),"accepted prefix rewritten");
            for(int id:IDS)color(root,id,100+id,40+id);
            color(root,9,200,53);

            // A whole same-body directory substitution is not the held
            // world's map folder. Refuse before staging into that folder.
            changed(maps,10,203,61);Path dir=file(root,10).getParent(),prior=dir.resolveSibling("held-maps");
            var priorRows=images(root);Object priorDir=key(dir);
            try(var gate=new Gate(lane)){
                owner.bringAutosaveForward(1);check(owner.completedTick(6000),"periodic directory refusal");
                Files.move(dir,prior);Files.createDirectory(dir);
                for(int id:IDS)Files.copy(prior.resolve(id+".dat"),file(root,id));
                check(!priorDir.equals(key(dir)),"actual foreign map directory not created");
            }
            drain(lane);
            same(root,priorRows,"foreign directory content changed");
            try{owner.completedTick(6000);throw new AssertionError("foreign map directory accepted");}
            catch(IOException expected){check(expected.getMessage().contains("directory identity changed"),expected.toString());}
            try(var entries=Files.list(dir)){check(entries.count()==IDS.size(),"foreign directory got a stage");}
            for(int id:IDS)Files.delete(file(root,id));
            Files.delete(dir);Files.move(prior,dir);
            check(priorDir.equals(key(dir)),"exact held map directory not restored");
            owner.checkpointLocalWorld();color(root,10,203,61);

            // Unknown aliases retain the former synchronous save route.
            byte[] aliasSource=bytes(root,11);Path alias=dir.resolve("map-alias");
            Files.createLink(alias,file(root,11));changed(maps,11,204,65);
            owner.bringAutosaveForward(1);check(owner.completedTick(6000),"aliased file sync checkpoint");
            color(root,11,204,65);
            check(Arrays.equals(aliasSource,Files.readAllBytes(alias)),"legacy sync replacement wrote through alias");
            Files.delete(alias);drain(lane);owner.close();
        }finally{save.close();}
        try(var cold=SavedWorldStart.open(root)){
            for(int id:IDS)check(cold.stockMapScaling().snapshot(id).packedData().equals(map(root,id)),"cold refused/retried map "+id);
        }
        System.out.println("same-byte substituted inode and whole directory refused; accepted prefix unchanged; younger suffix retained, exact source restored; hardlink used prior sync route, 8 cold maps");
    }
    public static void main(String[] args)throws Exception{
        String given=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(given==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        Path assets=Path.of(given),tmp=Files.createTempDirectory("stock-map-checkpoint");
        try{
            if(!Files.getFileStore(tmp).supportsFileAttributeView("unix")){
                calcite.test.StandaloneSkip.missing("exclusive unix map inode identity");return;
            }
            var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
            healthy(tmp.resolve("healthy"),assets,registry,args.length==0?null:Path.of(args[0]));
            refused(tmp.resolve("refused"),assets,registry);
        }finally{try(var walk=Files.walk(tmp)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
