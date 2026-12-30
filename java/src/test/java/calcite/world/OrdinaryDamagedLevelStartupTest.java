package calcite.world;

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.wire.MinecraftProtocol;
import java.io.*;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.*;
import java.util.zip.GZIPOutputStream;

/** The actual exclusive stock startup path, not an offline world copy or a
 * detached decoder. All source, archive, backup and cold metadata bytes are
 * checked; native companion reads the same supplied original backup. */
public final class OrdinaryDamagedLevelStartupTest {
    private static final String LEVEL="level.dat",OLD="level.dat_old",SETTINGS="data/minecraft/world_gen_settings.dat";
    private static final LevelData DATA=new LevelData("kept-world",0,new LevelData.Difficulty("normal",false,false),
            false,316,new LevelData.Spawn("minecraft:overworld",new BlockPos(0,-60,0),0,0),true,List.of(),
            false,List.of(),List.of(),Optional.empty(),Optional.of(new LevelData.DataPacks(List.of("vanilla"),List.of())),LevelData.VANILLA_FEATURES);
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static byte[] gzip(byte[] raw)throws IOException {
        var out=new ByteArrayOutputStream();try(var z=new GZIPOutputStream(out)){z.write(raw);}return out.toByteArray();
    }
    private static byte[] nbt(Tag root)throws IOException{return NbtCodec.writeNamed(new Named("",root));}
    private static byte[] level(LevelData data)throws Exception{
        return gzip(nbt(new CompoundTag(Map.of("Data",data.write(12345),"fixture:root",new LongTag(825)))));
    }
    private static Path fixture(Path root,String name,byte[] primary,byte[] backup)throws Exception {
        var w=Files.createDirectory(root.resolve(name));var settings=w.resolve(SETTINGS);Files.createDirectories(settings.getParent());
        Files.write(settings,gzip(nbt(new CompoundTag(Map.of("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),
                "data",StockWorldInitializer.settings(1234,true,false))))));
        if(primary!=null)Files.write(w.resolve(LEVEL),primary);
        if(backup!=null)Files.write(w.resolve(OLD),backup);
        return w;
    }
    private static List<Path> archives(Path w)throws IOException{
        try(var files=Files.list(w)){return files.filter(p->p.getFileName().toString().startsWith("level.dat_corrupted_")).sorted().toList();}
    }
    private static void same(Path path,byte[] bytes,String label)throws IOException{
        check(Arrays.equals(bytes,Files.readAllBytes(path)),label);
    }
    private static void refuse(Path w)throws Exception{
        try(var x=SavedWorldStart.openForStockStartup(w,null,null,0)){throw new AssertionError("bad source accepted "+w);}
        catch(IOException|IllegalArgumentException expected){}
    }
    private static void recovered(Path w,byte[] bad,byte[] prior,boolean reopened,Path witness)throws Exception{
        byte[] settings=Files.readAllBytes(w.resolve(SETTINGS));
        var savedExpected=LevelData.parse((CompoundTag)((CompoundTag)WorldTimeFiles.document(
                WorldTimeFiles.Image.capture(w.resolve(OLD))).tag()).children().get("Data"));
        if(witness!=null){
            var dir=Files.createDirectory(witness.resolve(w.getFileName().toString()));
            Files.write(dir.resolve("source"),bad);Files.write(dir.resolve("backup"),prior);
        }
        try(var passive=SavedWorldStart.open(w)){throw new AssertionError("passive ordinary open recovered damaged metadata");}
        catch(IOException|IllegalArgumentException expected){}
        check(archives(w).isEmpty(),"passive archive");same(w.resolve(LEVEL),bad,"passive primary");
        var lock=w.resolve("session.lock");
        try(var file=FileChannel.open(lock,StandardOpenOption.WRITE);var held=file.lock()){
            refuse(w);same(w.resolve(LEVEL),bad,"held source");check(archives(w).isEmpty(),"archive despite held lease");
        }
        try(var owner=reopened?SavedWorldStart.openForReopenedStockStartup(w,null,null,0,123456L)
                :SavedWorldStart.openForStockStartup(w,null,null,0)){
            check(owner.commandSeed()==1234L&&owner.metadata().equals(savedExpected),"fallback owner: "+owner.commandSeed()+" "+owner.metadata());
            same(w.resolve(LEVEL),prior,"fallback exact primary");same(w.resolve(OLD),prior,"fallback kept backup");
            var files=archives(w);check(files.size()==1&&files.getFirst().getFileName().toString().matches(
                    "level\\.dat_corrupted_\\d{4}-\\d{2}-\\d{2}_\\d{2}-\\d{2}-\\d{2}"),"archive name");
            same(files.getFirst(),bad,"fallback exact archive");
            if(witness!=null){
                var dir=witness.resolve(w.getFileName().toString());
                Files.copy(w.resolve(LEVEL),dir.resolve("restored"));Files.copy(files.getFirst(),dir.resolve("archived"));
            }
        }
        try(var cold=SavedWorldStart.open(w)){check(cold.commandSeed()==1234L&&cold.metadata().equals(savedExpected),"cold metadata");}
        try(var normal=SavedWorldStart.openForStockStartup(w,null,null,0)){check(normal.commandSeed()==1234L,"repeat healthy owner");}
        check(archives(w).size()==1,"duplicate archive");same(w.resolve(SETTINGS),settings,"seed settings unchanged");
    }
    private static void realBoot(Path tmp)throws Exception{
        String supplied=System.getenv("CALCITE_TEST_FULL_ASSETS");
        if(supplied==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_FULL_ASSETS");return;}
        Path assets=Path.of(supplied).toAbsolutePath(),world=tmp.resolve("live");
        StockWorldInitializer.createFlat(world,assets,1234);
        byte[] settings=Files.readAllBytes(world.resolve(SETTINGS)),prior=Files.readAllBytes(world.resolve(LEVEL));
        var corrupt=Arrays.copyOf(prior,14);Files.write(world.resolve(OLD),prior);Files.write(world.resolve(LEVEL),corrupt);
        Files.writeString(tmp.resolve("server.properties"),"level-seed=99\nlevel-type=minecraft\\:normal\n");
        String executable=System.getProperty("os.name").startsWith("Windows")?"java.exe":"java";
        String classpath=String.join(File.pathSeparator,Arrays.stream(System.getProperty("java.class.path")
                .split(java.util.regex.Pattern.quote(File.pathSeparator))).map(x->Path.of(x).toAbsolutePath().toString()).toList());
        Path log=tmp.resolve("real-stock-start.log");
        var child=new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin",executable).toString(),
                "-XX:-UsePerfData","-Xmx580m","-XX:ActiveProcessorCount=2","-ea","-cp",classpath,
                "calcite.ServerMain","--play","--world",world.toString(),"--assets",assets.toString(),
                "--host","127.0.0.1","--port","0","--players","2","--ticks","5","--create-from-properties")
                .directory(tmp.toFile()).redirectErrorStream(true).redirectOutput(log.toFile()).start();
        try{
            if(!child.waitFor(100,java.util.concurrent.TimeUnit.SECONDS))throw new AssertionError("boot timeout: "+Files.readString(log));
            String output=Files.readString(log);
            check(child.exitValue()==0&&output.contains("Stopped after 5 ticks")&&output.contains("Attempting to use fallback"),output);
        }finally{if(child.isAlive()){child.destroyForcibly();child.waitFor(10,java.util.concurrent.TimeUnit.SECONDS);}}
        var archives=archives(world);check(archives.size()==1,"real startup archive");same(archives.getFirst(),corrupt,"real archive contents");
        same(world.resolve(SETTINGS),settings,"real startup re-applied properties");
        try(var cold=SavedWorldStart.open(world)){check(cold.commandSeed()==1234&&cold.metadata().initialized(),"real cold world identity");}
        System.out.println("actual five-tick stock child recovered corrupt primary, retained generation/settings rather than new properties");
    }
    public static void main(String[] args)throws Exception{
        var tmp=Files.createTempDirectory("ordinary-damaged-level");
        try{
            if(args.length==1&&args[0].equals("--cli")){realBoot(tmp);return;}
            var witness=args.length==0?null:Files.createDirectories(Path.of(args[0]));
            var prior=level(DATA);
            byte[] junk={0x17,0x42,0x32,0x63,0x65,0x78};
            byte[] cut=Arrays.copyOf(prior,14);
            byte[] invalid=gzip(new byte[]{10,0,0,42,0,0,0});
            byte[] wrongRoot=gzip(nbt(new IntTag(42)));
            var corrupt=List.of(junk,cut,invalid,wrongRoot);
            for(int i=0;i<corrupt.size();i++){
                var bad=corrupt.get(i);recovered(fixture(tmp,"case"+i,bad,prior),bad,prior,i%2==0,witness);
            }
            // Native's read stops at a complete NBT root, so a damaged
            // unused gzip trailer must not replace a readable primary.
            var tail=Arrays.copyOf(prior,prior.length-4);
            var readable=fixture(tmp,"readable-tail",tail,prior);
            try(var x=SavedWorldStart.openForStockStartup(readable,null,null,0)){check(x.commandSeed()==1234&&x.metadata().name().equals(DATA.name()),"readable gzip prefix");}
            same(readable.resolve(LEVEL),tail,"gzip prefix source");check(archives(readable).isEmpty(),"gzip prefix archived");
            // An incompatible readable primary is never corruption, even with a good backup.
            var data=new LinkedHashMap<>(DATA.write(12345).children());data.put("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION+1));
            var wrongVersion=gzip(nbt(new CompoundTag(Map.of("Data",new CompoundTag(data)))));
            var missingData=gzip(nbt(new CompoundTag(Map.of("other",new IntTag(1)))));
            var raw=nbt(new CompoundTag(Map.of("Data",DATA.write(12345))));
            for(var bad:List.of(wrongVersion,missingData,raw)){
                var w=fixture(tmp,"refused-"+UUID.randomUUID(),bad,prior);
                refuse(w);same(w.resolve(LEVEL),bad,"incompatible primary");same(w.resolve(OLD),prior,"incompatible backup");
                check(archives(w).isEmpty(),"incompatible archived");
            }
            var badBackup=fixture(tmp,"bad-backup",junk,invalid);
            refuse(badBackup);same(badBackup.resolve(LEVEL),junk,"bad backup primary");same(badBackup.resolve(OLD),invalid,"bad backup preserved");
            check(archives(badBackup).isEmpty(),"archive without valid backup");
            var missingSettings=fixture(tmp,"missing-settings",junk,prior);
            Files.delete(missingSettings.resolve(SETTINGS));refuse(missingSettings);
            same(missingSettings.resolve(LEVEL),junk,"missing settings primary");same(missingSettings.resolve(OLD),prior,"missing settings backup");
            check(archives(missingSettings).isEmpty()&&!Files.exists(missingSettings.resolve(SETTINGS)),"invented settings");
            var noBackup=fixture(tmp,"no-backup",junk,null);
            refuse(noBackup);same(noBackup.resolve(LEVEL),junk,"no backup primary");check(archives(noBackup).isEmpty(),"no backup archive");
            var denied=fixture(tmp,"denied",junk,prior);
            if(Files.getFileStore(denied).supportsFileAttributeView("posix")){
                var original=Files.getPosixFilePermissions(denied.resolve(LEVEL));
                try{
                    Files.setPosixFilePermissions(denied.resolve(LEVEL),Set.of());
                    if(!Files.isReadable(denied.resolve(LEVEL)))refuse(denied);
                }finally{Files.setPosixFilePermissions(denied.resolve(LEVEL),original);}
                same(denied.resolve(LEVEL),junk,"denied source");same(denied.resolve(OLD),prior,"denied backup");
                check(archives(denied).isEmpty(),"archive of denied source");
            }
            var other=fixture(tmp,"link",null,prior);var outside=tmp.resolve("outside");Files.write(outside,junk);
            try{
                Files.createSymbolicLink(other.resolve(LEVEL),outside);refuse(other);
                check(Files.isSymbolicLink(other.resolve(LEVEL))&&archives(other).isEmpty(),"linked primary changed");
                same(outside,junk,"linked outside bytes");
            }catch(UnsupportedOperationException|FileSystemException unsupported){/* no symlink permission on Windows */}
            System.out.println("four physical damaged-primary fallbacks, exact archived and restored bytes, cold world/seed, incompatible/source/lease refusal controls");
        }finally{try(var walk=Files.walk(tmp)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
