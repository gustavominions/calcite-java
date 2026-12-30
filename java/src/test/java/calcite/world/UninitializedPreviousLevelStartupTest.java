package calcite.world;

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.*;
import java.net.*;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/** Actual native metadata-first startup followed by only a valid uninitialized
 * level.dat_old. Ordinary unchanged source and real CLI retry, not a new-world
 * generator reconstruction or an admission of previous played terrain. */
public final class UninitializedPreviousLevelStartupTest {
    static void check(boolean ok,String reason){if(!ok)throw new AssertionError(reason);}
    static void same(Path path,byte[] bytes,String why)throws IOException{check(Arrays.equals(Files.readAllBytes(path),bytes),why);}
    private record Run(int status,String log){}
    private static Run start(Path root,Path world,Path assets,int port,String label)throws Exception{
        String executable=System.getProperty("os.name").startsWith("Windows")?"java.exe":"java";
        String cp=String.join(File.pathSeparator,Arrays.stream(System.getProperty("java.class.path").split(Pattern.quote(File.pathSeparator)))
                .map(x->Path.of(x).toAbsolutePath().toString()).toList());
        Path log=root.resolve(label+".log");
        var child=new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin",executable).toString(),
                "-XX:-UsePerfData","-Xmx580m","-XX:ActiveProcessorCount=2","-ea","-cp",cp,
                "calcite.ServerMain","--play","--world",world.toString(),"--assets",assets.toString(),
                "--host","127.0.0.1","--port",Integer.toString(port),"--players","2","--ticks","5","--create-from-properties")
                .directory(root.toFile()).redirectErrorStream(true).redirectOutput(log.toFile()).start();
        try{
            if(!child.waitFor(100,TimeUnit.SECONDS))throw new AssertionError("boot timeout: "+Files.readString(log));
            return new Run(child.exitValue(),Files.readString(log));
        }finally{if(child.isAlive()){child.destroyForcibly();child.waitFor(10,TimeUnit.SECONDS);}}
    }
    private static void props(Path root,int seed,String material)throws IOException{
        Files.writeString(root.resolve("server.properties"),"level-seed="+seed+"\nlevel-type=minecraft\\:flat\ngenerate-structures=false\n"
                +"generator-settings={\"layers\":[{\"block\":\"minecraft:bedrock\",\"height\":1},{\"block\":\"minecraft:"+material
                +"\",\"height\":2}],\"biome\":\"minecraft:desert\"}\n");
    }
    private static void refuse(Path world,Path old,byte[] original)throws Exception{
        try(var ignored=SavedWorldStart.openForReopenedStockStartup(world,null,null,0,999)) {
            throw new AssertionError("foreign uninitialized backup accepted");
        }catch(IOException|IllegalArgumentException expected){}
        check(!Files.exists(world.resolve("level.dat")),"refused cut published primary");
        same(old,original,"refused cut changed backup");
    }
    private static void checkGold(Path world,Path assets)throws Exception{
        var at=new ChunkPos(0,0);var ticks=SavedChunkTicks.stockOwner();
        var surfaces=SurfaceAssets.open(assets.resolve("surface.json.gz"));
        var carvers=CarverAssets.open(assets.resolve("carvers.json.gz"));
        try(var owner=SavedWorldStart.openForStockStartup(world,null,null,0)){
            check(owner.metadata().initialized()&&owner.commandSeed()==1234,"wrong initialized cold seed");
            var generator=owner.stockGeneration("minecraft:overworld",surfaces,carvers,assets.resolve("features.gz"),null);
            var disk=owner.openStockChunkStorage("minecraft:overworld",generator.settings(),ticks,FreshStockLighting::project);
            var permit=new java.util.concurrent.atomic.AtomicBoolean(true);
            if(disk.load(at,permit,generator).isEmpty()){
                var cohort=generator.begin(at,disk.neighbors(at));
                while(cohort.advance()){}
                var rows=cohort.take().orElseThrow();
                var full=FreshStockLighting.finish(at,rows,generator.sky(),ticks,owner.metadata().time());
                check(disk.publishForTicket(at,full,permit,unused->{},cohort.lateDecorations()).isPresent(),"actual FULL publication");
            }
        }
        try(var region=AnvilRegionFile.openReadOnly(world.resolve("dimensions/minecraft/overworld/region"),0,0)){
            var doc=ChunkNbtDocument.read(region.read(at).orElseThrow());
            var states=VanillaWorldRegistries.v26_4_1().blockStates();
            var palette=doc.section(-4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,states).orElseThrow();
            for(int z=0;z<16;z++)for(int x=0;x<16;x++)for(int y=0;y<4;y++){
                String key=y==0?"bedrock":y<3?"gold_block":"air";
                check(states.decode(new StringTag("minecraft:"+key))==palette.get(x,y,z),"first stored generator changed");
            }
        }
    }
    public static void main(String[] args)throws Exception{
        String configured=System.getenv("CALCITE_TEST_FULL_ASSETS");
        if(configured==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_FULL_ASSETS");return;}
        Path assets=Path.of(configured).toAbsolutePath(),tmp=Files.createTempDirectory("first-previous"),world=tmp.resolve("world");
        Path main=world.resolve("level.dat"),old=world.resolve("level.dat_old"),settings=world.resolve("data/minecraft/world_gen_settings.dat");
        try(var occupied=new ServerSocket()){
            occupied.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"),0));
            props(tmp,1234,"gold_block");
            var failed=start(tmp,world,assets,occupied.getLocalPort(),"first");
            check(failed.status()!=0&&failed.log().contains("BindException"),failed.log());
            byte[] level=Files.readAllBytes(main),generation=Files.readAllBytes(settings);
            check(!LevelDatFile.readCurrent(world).initialized()&&!Files.exists(world.resolve("dimensions")),"actual metadata-only first start");
            Files.move(main,old);
            // A passive world reader cannot choose the alternate startup source.
            try(var ignored=SavedWorldStart.open(world)){throw new AssertionError("passive recovery");}
            catch(IOException expected){}
            check(!Files.exists(main),"passive open restored backup");
            // Foreign state, unknown metadata, missing settings, held lease.
            Path data=world.resolve("plugin-data");
            Files.write(data.resolve("foreign"),new byte[]{1,2,3});
            refuse(world,old,level);Files.delete(data.resolve("foreign"));
            Path terrain=Files.createDirectories(world.resolve("dimensions/minecraft/overworld/region"));
            var at=new ChunkPos(0,0);
            try(var file=AnvilRegionFile.open(terrain,0,0,true)){ChunkNbtDocument.createFull(at,-4).writeTo(file,AnvilCompression.DEFLATE,1);}
            byte[] heldTerrain=Files.readAllBytes(terrain.resolve(at.regionFilename()));
            refuse(world,old,level);same(terrain.resolve(at.regionFilename()),heldTerrain,"foreign terrain changed");
            try(var files=Files.walk(world.resolve("dimensions"))){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}
            Path unrelated=settings.resolveSibling("game_rules.dat");Files.write(unrelated,new byte[]{5});
            refuse(world,old,level);Files.delete(unrelated);
            Files.delete(settings);refuse(world,old,level);Files.write(settings,generation);
            var previous=WorldTimeFiles.document(WorldTimeFiles.Image.capture(old));
            var fields=new LinkedHashMap<>(((CompoundTag)((CompoundTag)previous.tag()).children().get("Data")).children());
            fields.put("Time",new LongTag(1)); // valid typed version, not pristine initial metadata
            byte[] changed=AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of("Data",new CompoundTag(fields))))));
            Files.write(old,changed);refuse(world,old,changed);Files.write(old,level);
            try(var channel=FileChannel.open(world.resolve("session.lock"),StandardOpenOption.WRITE);var lock=channel.lock()){
                refuse(world,old,level);
            }
            // Exact positive source publishes only previous raw and keeps original settings.
            try(var startup=SavedWorldStart.openForReopenedStockStartup(world,null,null,0,777)){
                check(!startup.metadata().initialized()&&startup.commandSeed()==1234,"previous-only first source not retained");
                same(main,level,"restored exact previous image");same(old,level,"old copy remains");same(settings,generation,"generator changed");
                check(!Files.exists(world.resolve("dimensions")),"speculative terrain");
                if(args.length==1){Path witness=Files.createDirectories(Path.of(args[0]));Files.write(witness.resolve("backup"),level);
                    Files.write(witness.resolve("restored"),Files.readAllBytes(main));Files.write(witness.resolve("settings"),generation);}
            }
            // Recreate the physical halfway level name cut for the actual live CLI.
            Files.delete(main);
            props(tmp,99,"stone");
            var retry=start(tmp,world,assets,0,"rebind");
            check(retry.status()==0&&retry.log().contains("Stopped after 5 ticks")&&retry.log().contains("Attempting to use fallback"),retry.log());
            same(settings,generation,"rebind wrote changed properties");
            checkGold(world,assets);
            same(settings,generation,"cold generated settings changed");
            System.out.println("real occupied first bind, exact previous-only uninitialized primary+backup, 6 foreign/held/missing/metadata controls, changed-properties five-tick CLI and 1024 physical gold/bedrock/air blocks");
        }finally{try(var files=Files.walk(tmp)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
