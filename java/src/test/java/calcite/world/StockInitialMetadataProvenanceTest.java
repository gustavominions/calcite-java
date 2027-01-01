package calcite.world;

import calcite.config.OrderedProperties;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.*;
import java.util.*;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Same selected new-world spec through a known prepublication refusal,
 * under its actual held first-start lease; no volatile world is started. */
public final class StockInitialMetadataProvenanceTest {
    private static final Path SETTINGS=Path.of("data/minecraft/world_gen_settings.dat");
    private static final String FIRST="level-seed=1234\nlevel-type=minecraft\\:flat\ngenerate-structures=false\ngenerator-settings={}\n";
    private static final String NEXT="level-seed=99\nlevel-type=minecraft\\:flat\ngenerate-structures=false\ngenerator-settings={}\n";
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static OrderedProperties props(String text)throws Exception{return OrderedProperties.decode(text.getBytes(java.nio.charset.StandardCharsets.UTF_8)).properties();}
    private static void noLevel(Path w){check(Files.notExists(w.resolve("level.dat"),NOFOLLOW_LINKS)&&Files.notExists(w.resolve("level.dat_old"),NOFOLLOW_LINKS),"first level appeared");}
    private static void held(Path w)throws IOException{
        try(var c=FileChannel.open(w.resolve("session.lock"),StandardOpenOption.WRITE)){
            try(var other=c.tryLock()){check(other==null,"first owner lease released");}
            catch(OverlappingFileLockException expected){}
        }
    }
    private static void cold(Path w,Path assets,long seed)throws Exception{
        try(var save=SavedWorldStart.openForStockStartup(w,null,null,0)){
            check(save.commandSeed()==seed&&!save.metadata().initialized(),"exact first marker/seed");
            save.initializeStockSpawn(SurfaceAssets.open(assets.resolve("surface.json.gz")),
                    CarverAssets.open(assets.resolve("carvers.json.gz")),assets.resolve("features.gz"),null,SavedChunkTicks.stockOwner());
            check(save.metadata().initialized()&&save.metadata().spawn().pos().equals(new BlockPos(0,-60,0)),"ordinary first flat spawn");
        }
        try(var cold=SavedWorldStart.open(w)){check(cold.commandSeed()==seed&&cold.metadata().initialized(),"cold initialized seed");}
    }
    private static void pair(Path root,Path assets,VerifiedVanillaBundle bundle,Path out)throws Exception{
        Path world=root.resolve("world"),configuration=root.resolve("server.properties");
        Files.createDirectories(root);Files.writeString(configuration,FIRST);
        var selected=OrderedProperties.decode(Files.readAllBytes(configuration)).properties();
        var expected=StockCreationProperties.decode(selected,false,assets,bundle).settings();
        var images=new LinkedHashMap<Path,byte[]>();var calls=new ArrayList<String>();
        StockWorldInitializer.createFromProperties(world,assets,selected,false,bundle,(attempt,stage,raw)->{
            var key=world.relativize(stage.target());calls.add(key+":"+attempt);
            check(Arrays.equals(raw,Files.readAllBytes(stage.temporary())),"actual forced private first stage differs");
            noLevel(world);held(world);
            if(attempt==1){
                images.put(key,raw.clone());
                if(key.equals(SETTINGS)){
                    check(Files.notExists(world.resolve(SETTINGS)),"settings unexpectedly visible");
                    Files.writeString(configuration,NEXT);
                }else check(Arrays.equals(images.get(SETTINGS),Files.readAllBytes(world.resolve(SETTINGS))),"level lacks exact durable settings");
                throw new IOException("Resource temporarily unavailable");
            }
            check(attempt==2&&Arrays.equals(raw,images.get(key)),"retry changed immutable bytes or LastPlayed");
            if(!key.equals(SETTINGS))check(Arrays.equals(images.get(SETTINGS),Files.readAllBytes(world.resolve(SETTINGS))),"level retry changed settings");
        });
        check(calls.equals(List.of(SETTINGS+":1",SETTINGS+":2",Path.of("level.dat")+":1",Path.of("level.dat")+":2")),"actual ordered reissues "+calls);
        check(Arrays.equals(images.get(SETTINGS),Files.readAllBytes(world.resolve(SETTINGS)))&&
                Arrays.equals(images.get(Path.of("level.dat")),Files.readAllBytes(world.resolve("level.dat")))&&Files.notExists(world.resolve("level.dat_old")),"actual exact first metadata pair");
        check(((CompoundTag)WorldTimeFiles.document(WorldTimeFiles.Image.capture(world.resolve(SETTINGS))).tag()).children().get("data").equals(expected),"changed props replaced selected generator");
        if(out!=null){Files.createDirectories(out);Files.writeString(out.resolve("server.properties"),FIRST);
            Files.copy(world.resolve(SETTINGS),out.resolve("world_gen_settings.dat"));Files.copy(world.resolve("level.dat"),out.resolve("level.dat"));}
        cold(world,assets,1234);check(Arrays.equals(images.get(SETTINGS),Files.readAllBytes(world.resolve(SETTINGS))),"cold startup changed generator");
        System.out.println("actual settings+level forced stages each receive injected transient pre-move refusal, same immutable images and held lease, changed properties ignored, initialized cold seed1234");
    }
    private static void exhausted(Path world,Path assets,VerifiedVanillaBundle bundle)throws Exception{
        var attempts=new int[]{0};var durable=new byte[1][];
        try{
            StockWorldInitializer.createFromProperties(world,assets,props(FIRST),false,bundle,(attempt,stage,raw)->{
                noLevel(world);
                if(stage.target().endsWith("level.dat")){
                    attempts[0]++;durable[0]=Files.readAllBytes(world.resolve(SETTINGS));
                    throw new IOException("No space left on device");
                }
            });
            throw new AssertionError("failed marker reissue accepted");
        }catch(IOException refused){check(refused.getMessage().contains("No space"),refused.toString());}
        noLevel(world);check(attempts[0]==2&&Arrays.equals(durable[0],Files.readAllBytes(world.resolve(SETTINGS))),"bounded refusal lost settings-only source");
        StockWorldInitializer.createFromProperties(world,assets,props(NEXT),false,bundle);
        check(!Arrays.equals(durable[0],Files.readAllBytes(world.resolve(SETTINGS))),"next creation did not use new configuration");
        cold(world,assets,99);
        System.out.println("actual settings-only cut after exhausted level reissue; native new-world policy on restart selects new seed99 and initializes cold");
    }
    private static void stale(Path world,Path assets,VerifiedVanillaBundle bundle)throws Exception{
        var old=StockCreationProperties.decode(props(FIRST),false,assets,bundle).settings();
        WorldTimeFiles.writeSavedData(WorldTimeFiles.Image.capture(world.resolve(SETTINGS)),old,ignored->{});
        byte[] before=Files.readAllBytes(world.resolve(SETTINGS));var attempts=new int[]{0};
        try{
            StockWorldInitializer.createFromProperties(world,assets,props(NEXT),false,bundle,(attempt,stage,raw)->{
                attempts[0]++;var path=world.resolve(SETTINGS);var foreign=Files.createTempFile(path.getParent(),"foreign-",".dat");
                Files.write(foreign,before);Files.move(foreign,path,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
                throw new IOException("Resource temporarily unavailable");
            });
            throw new AssertionError("foreign same-byte inode accepted");
        }catch(IOException refused){check(refused.getMessage().contains("Could not save data"),refused.toString());}
        check(attempts[0]==1&&Arrays.equals(before,Files.readAllBytes(world.resolve(SETTINGS))),"ambiguous source reissued");
        noLevel(world);System.out.println("foreign same-byte settings inode refuses reissue; no primary/backup");
    }
    private static void lostSettingsFence(Path world,Path assets,VerifiedVanillaBundle bundle)throws Exception{
        var parent=Files.createDirectories(world.resolve(SETTINGS).getParent());
        if(!Files.getFileStore(parent).supportsFileAttributeView("posix"))return;
        var prior=Files.getPosixFilePermissions(parent);
        var denied=java.nio.file.attribute.PosixFilePermissions.fromString("-wx------");
        boolean actual=false;
        try{
            Files.setPosixFilePermissions(parent,denied);
            try(var dir=FileChannel.open(parent,StandardOpenOption.READ)){}
            catch(AccessDeniedException refused){actual=true;}
        }finally{Files.setPosixFilePermissions(parent,prior);}
        if(!actual)return;
        var attempts=new int[]{0};var moved=new byte[1][];
        try{
            StockWorldInitializer.createFromProperties(world,assets,props(FIRST),false,bundle,(attempt,stage,raw)->{
                attempts[0]++;check(stage.target().equals(world.resolve(SETTINGS)),"unexpected level write at lost settings fence");
                moved[0]=raw.clone();
                // The exact stage can move through an execute/write-only
                // directory but the actual durability open is refused.
                Files.setPosixFilePermissions(parent,denied);
            });
            throw new AssertionError("real denied settings-directory force accepted");
        }catch(IOException refused){
            check(refused.getMessage().contains("Could not save data")&&
                    refused.getCause() instanceof AccessDeniedException,"unexpected physical settings refusal "+refused);
        }finally{Files.setPosixFilePermissions(parent,prior);}
        check(attempts[0]==1&&Arrays.equals(moved[0],Files.readAllBytes(world.resolve(SETTINGS))),"completed settings move was retried or rolled back");
        noLevel(world);
        StockWorldInitializer.createFromProperties(world,assets,props(NEXT),false,bundle);cold(world,assets,99);
        System.out.println("actual POSIX lost settings directory force: moved bytes retained exactly, no second move or level; next process new seed99 cold");
    }
    private static void capped(Path world,Path assets,VerifiedVanillaBundle bundle)throws Exception{
        try{StockWorldInitializer.createFromProperties(world,assets,props(FIRST),false,bundle);throw new AssertionError("kernel cap not enforced");}
        catch(IOException refused){check(String.valueOf(refused.getCause()).contains("File too large"),"not actual kernel EFBIG "+refused);}
        noLevel(world);check(Files.notExists(world.resolve(SETTINGS)),"partial settings published after capped write");
        System.out.println("actual kernel EFBIG refused settings/level before publication; no volatile operation");
    }
    public static void main(String[] args)throws Exception{
        String given=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(given==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        Path assets=Path.of(given).toAbsolutePath(),root=Files.createTempDirectory("first-stock-metadata");
        var bundle=VerifiedVanillaBundle.open(assets.resolve("server-26.4.1.jar"));
        try{
            if(!Files.getFileStore(root).supportsFileAttributeView("unix")){
                calcite.test.StandaloneSkip.missing("exclusive POSIX inode proof");return;
            }
            if(args.length==2&&args[0].equals("--capped")){capped(Path.of(args[1]),assets,bundle);return;}
            if(args.length==2&&args[0].equals("--restart")){
                var world=Path.of(args[1]);StockWorldInitializer.createFromProperties(world,assets,props(NEXT),false,bundle);cold(world,assets,99);return;
            }
            pair(root.resolve("same-owner"),assets,bundle,args.length==0?null:Path.of(args[0]));
            exhausted(root.resolve("exhausted"),assets,bundle);stale(root.resolve("stale"),assets,bundle);
            lostSettingsFence(root.resolve("lost-fence"),assets,bundle);
        }finally{try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
