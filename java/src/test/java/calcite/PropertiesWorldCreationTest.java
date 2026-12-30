package calcite;

import calcite.test.StandaloneSkip;
import calcite.world.SavedWorldStart;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.util.zip.GZIPInputStream;
import java.io.File;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/** CAL-3119: exercise the real OnlineServer entry point before and after a
 * refused socket bind. Creation is explicit and the fixture owns a fresh
 * temporary world. No public listener or authentication bypass. */
public final class PropertiesWorldCreationTest {
    private static void check(boolean value,String detail){
        if(!value)throw new AssertionError(detail);
    }
    private record Result(int status,String log){}
    private static Result start(Path root,Path world,Path assets,int port,String label)throws Exception{
        String executable=System.getProperty("os.name").startsWith("Windows")?"java.exe":"java";
        String classpath=String.join(File.pathSeparator,Arrays.stream(System.getProperty("java.class.path")
                .split(Pattern.quote(File.pathSeparator))).map(x->Path.of(x).toAbsolutePath().toString()).toList());
        var args=new ArrayList<>(List.of(Path.of(System.getProperty("java.home"),"bin",executable).toString(),
                "-XX:-UsePerfData","-Xmx650m","-XX:ActiveProcessorCount=2","-ea","-cp",classpath,
                "calcite.ServerMain","--play","--world",world.toString(),"--assets",assets.toString(),
                "--host","127.0.0.1","--port",Integer.toString(port),"--players","2","--ticks","5"));
        args.add("--create-from-properties");
        Path log=root.resolve(label+".log");
        var child=new ProcessBuilder(args).directory(root.toFile()).redirectErrorStream(true).redirectOutput(log.toFile()).start();
        try {
            if(!child.waitFor(100,TimeUnit.SECONDS))throw new AssertionError(label+" did not stop: "+Files.readString(log));
            return new Result(child.exitValue(),Files.readString(log));
        } finally {
            if(child.isAlive()){child.destroyForcibly();child.waitFor(10,TimeUnit.SECONDS);}
        }
    }

    private static void properties(Path root,String seed,String material,boolean structures)throws Exception {
        Files.writeString(root.resolve("server.properties"),"level-seed="+seed+"\nlevel-type=minecraft\\:flat\ngenerate-structures="+structures
                +"\ngenerator-settings={\"layers\":[{\"block\":\"minecraft:bedrock\",\"height\":1},{\"block\":\"minecraft:"+material
                +"\",\"height\":2}],\"biome\":\"minecraft:desert\"}\n");
    }
    // Like CAL-3119's explicit forceload, request the saved generator's first
    // actual terrain row after a successful start, through its real FULL owner.
    private static void firstColumn(Path world,Path assets)throws Exception {
        String dimension="minecraft:overworld";
        var at=new calcite.world.ChunkPos(0,0);
        var ticks=calcite.world.SavedChunkTicks.stockOwner();
        var surfaces=calcite.world.SurfaceAssets.open(assets.resolve("surface.json.gz"));
        var carvers=calcite.world.CarverAssets.open(assets.resolve("carvers.json.gz"));
        try(var owner=SavedWorldStart.openForStockStartup(world,null,null,0)){
            check(owner.metadata().initialized()&&owner.commandSeed()==1234L,"wrong initialized cold seed");
            var generator=owner.stockGeneration(dimension,surfaces,carvers,assets.resolve("features.gz"),null);
            var disk=owner.openStockChunkStorage(dimension,generator.settings(),ticks,calcite.world.FreshStockLighting::project);
            var permit=new java.util.concurrent.atomic.AtomicBoolean(true);
            if(disk.load(at,permit,generator).isEmpty()){
                var cohort=generator.begin(at,disk.neighbors(at));
                while(cohort.advance()){}
                var rows=cohort.take().orElseThrow();
                var full=calcite.world.FreshStockLighting.finish(at,rows,generator.sky(),ticks,owner.metadata().time());
                check(disk.publishForTicket(at,full,permit,unused->{},cohort.lateDecorations()).isPresent(),"FULL publication");
            }
        }
    }
    private static void blocks(Path w,String middle)throws Exception {
        var at=new calcite.world.ChunkPos(0,0);
        try(var region=calcite.world.AnvilRegionFile.openReadOnly(w.resolve("dimensions/minecraft/overworld/region"),0,0)){
            var doc=calcite.world.ChunkNbtDocument.read(region.read(at).orElseThrow());
            var states=calcite.world.VanillaWorldRegistries.v26_4_1().blockStates();
            var block=doc.section(-4).orElseThrow().palette(calcite.world.RuntimePalette.Kind.BLOCK_STATES,states).orElseThrow();
            for(int z=0;z<16;z++)for(int x=0;x<16;x++)for(int y=0;y<4;y++){
                var name=y==0?"bedrock":y<3?middle:"air";
                int value=states.decode(new calcite.wire.NbtCodec.StringTag("minecraft:"+name));
                check(value==block.get(x,y,z),"unexpected physical block: "+x+","+y+","+z);
            }
        }
    }
    public static void main(String[] args)throws Exception{
        var supplied=System.getenv("CALCITE_TEST_FULL_ASSETS");
        if(supplied==null){StandaloneSkip.missing("CALCITE_TEST_FULL_ASSETS");return;}
        Path assets=Path.of(supplied).toAbsolutePath(),root=Files.createTempDirectory("properties-world");
        Path world=root.resolve("world"),settings=world.resolve("data/minecraft/world_gen_settings.dat");
        try(var occupied=new ServerSocket()){
            occupied.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"),0));
            int port=occupied.getLocalPort();
            properties(root,"1234","gold_block",false);
            var props=root.resolve("server.properties");
            Files.writeString(props,Files.readString(props).replace("\"layers\":","\"structure_overrides\":[\"villages\"],\"layers\":"));
            var first=start(root,world,assets,port,"first");
            check(first.status()!=0&&first.log().contains("BindException"),first.log());
            byte[] original=Files.readAllBytes(settings);
            try(var packed=new GZIPInputStream(Files.newInputStream(settings))){
                Tag value=NbtCodec.readNamed(packed.readAllBytes(),NbtCodec.DEFAULT_LIMITS).tag();
                for(String key:List.of("data","dimensions","minecraft:overworld","generator","settings"))
                    value=((CompoundTag)value).children().get(key);
                var flat=((CompoundTag)value).children();
                check(new StringTag("minecraft:villages").equals(flat.get("structure_overrides"))
                        &&new StringTag("minecraft:desert").equals(flat.get("biome")),"noncanonical flat registry holders");
            }
            try(var saved=SavedWorldStart.openForStockStartup(world,null,null,0)){
                check(saved.commandSeed()==1234L&&!saved.metadata().initialized(),"wrong first metadata");
            }
            check(!Files.exists(world.resolve("dimensions/minecraft/overworld/region")),"terrain written before listener bind");
            properties(root,"99","stone",false);
            var retry=start(root,world,assets,0,"second");
            check(retry.status()==0&&retry.log().contains("Stopped after 5 ticks"),retry.log());
            check(Arrays.equals(original,Files.readAllBytes(settings)),"existing world settings changed");
            firstColumn(world,assets);
            blocks(world,"gold_block");
            // The settings-only cut is the sole prior file a new creator can replace.
            var target=root.resolve("partial");var marker=target.resolve("data/minecraft/world_gen_settings.dat");
            Files.createDirectories(marker.getParent());Files.write(marker,original);
            properties(root,"text-seed","stone",true);
            var cut=start(root,target,assets,port,"cut");
            check(cut.status()!=0&&cut.log().contains("BindException"),cut.log());
            try(var saved=SavedWorldStart.openForStockStartup(target,null,null,0)){
                check(saved.commandSeed()=="text-seed".hashCode(),"wrong properties-only replacement seed");
            }
            check(!Arrays.equals(Files.readAllBytes(marker),original),"unchanged replacement generator");
            properties(root,"99","no_such_block",false);
            var bad=root.resolve("bad");var refused=start(root,bad,assets,port,"refusal");
            check(refused.status()!=0&&refused.log().contains("invalid flat generator-settings")&&!Files.exists(bad),refused.log());
            // A normal stock generator must also publish only metadata before
            // the unavailable port, not generate a speculative spawn cohort.
            Path normal=root.resolve("normal");
            Files.writeString(props,"level-seed=7618249\nlevel-type=minecraft\\:normal\ngenerate-structures=false\n");
            var normalFailed=start(root,normal,assets,port,"normal-bind");
            check(normalFailed.status()!=0&&normalFailed.log().contains("BindException"),normalFailed.log());
            try(var saved=SavedWorldStart.openForStockStartup(normal,null,null,0)){
                check(saved.commandSeed()==7618249L&&!saved.metadata().initialized(),"normal first metadata");
            }
            check(!Files.exists(normal.resolve("dimensions/minecraft/overworld/region")),"normal terrain before bind");
            Path blocked=root.resolve("blocked");
            var occupiedSettings=blocked.resolve("data/minecraft/world_gen_settings.dat/kept");
            Files.createDirectories(occupiedSettings);
            properties(root,"13","stone",false);
            var blockedResult=start(root,blocked,assets,port,"blocked-settings");
            check(blockedResult.status()!=0&&blockedResult.log().contains("Could not save data to world_gen_settings.dat")
                    &&!Files.exists(blocked.resolve("level.dat"))&&Files.isDirectory(occupiedSettings),blockedResult.log());
            // A native stock debug preset no longer silently routes through a
            // normal/flat-only creator. The true stored dimensions/seed survive
            // a failed socket bind, then ordinary startup initializes its spawn
            // despite changed properties.
            Path debug=root.resolve("debug");
            Files.writeString(props,"level-seed=-123456789\nlevel-type=minecraft\\:debug_all_block_states\ngenerate-structures=false\n");
            var debugFailed=start(root,debug,assets,port,"debug-bind");
            check(debugFailed.status()!=0&&debugFailed.log().contains("BindException"),debugFailed.log());
            Path debugSettings=debug.resolve("data/minecraft/world_gen_settings.dat");
            byte[] debugOriginal=Files.readAllBytes(debugSettings);
            try(var saved=SavedWorldStart.openForStockStartup(debug,null,null,0)){
                check(saved.commandSeed()==-123456789L&&!saved.metadata().initialized(),"debug first metadata");
            }
            properties(root,"15","stone",false);
            var debugRetry=start(root,debug,assets,0,"debug-retry");
            check(debugRetry.status()==0&&debugRetry.log().contains("Stopped after 5 ticks"),debugRetry.log());
            try(var saved=SavedWorldStart.open(debug)){
                check(saved.commandSeed()==-123456789L&&saved.metadata().spawn().pos().equals(new calcite.world.BlockPos(0,80,0)),
                        "debug cold spawn/seed");
            }
            check(Arrays.equals(debugOriginal,Files.readAllBytes(debugSettings)),"debug preset changed on retry");

        }finally{try(var files=Files.walk(root)){for(var file:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(file);}}
        System.out.println("ok");
    }
}
