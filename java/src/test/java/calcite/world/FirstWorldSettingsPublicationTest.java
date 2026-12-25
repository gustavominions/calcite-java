package calcite.world;

import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.IntTag;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Arrays;
import java.util.Comparator;
import java.util.zip.GZIPInputStream;

/** CAL-3119: actual private-stage publication and restart after a refused directory fence. */
public final class FirstWorldSettingsPublicationTest {
    private static final Path SETTINGS=Path.of("data/minecraft/world_gen_settings.dat");
    private static final long SEED=-9223372036854770123L;

    public static void main(String[] args)throws Exception{
        var base=Files.createTempDirectory("first-world-settings");
        try{
            Path assets=assets(base);
            if(assets==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS or terrain asset inputs");return;}
            Path parent=Files.createDirectory(base.resolve("saves"));
            if(!Files.getFileStore(parent).supportsFileAttributeView("posix")){
                calcite.test.StandaloneSkip.missing("POSIX directory fence fixture");return;
            }
            var full=Files.getPosixFilePermissions(parent);
            boolean refused=false;
            try{
                Files.setPosixFilePermissions(parent,PosixFilePermissions.fromString("-wx------"));
                // With no directory read permission, private staging and rename are
                // legal, but Linux cannot open the parent for its durability fence.
                try(var channel=FileChannel.open(parent,StandardOpenOption.READ)){}
                catch(AccessDeniedException expected){refused=true;}
            }finally{Files.setPosixFilePermissions(parent,full);}
            if(!refused){calcite.test.StandaloneSkip.missing("directory read refusal");return;}

            Path world=parent.resolve("new");
            try{
                Files.setPosixFilePermissions(parent,PosixFilePermissions.fromString("-wx------"));
                try{
                    StockWorldInitializer.createFlat(world,assets,SEED);
                    throw new AssertionError("first world's publication ignored the refused parent fence");
                }catch(AccessDeniedException expected){
                    require(Path.of(expected.getFile()).equals(parent),"wrong refusal: "+expected);
                }
            }finally{Files.setPosixFilePermissions(parent,full);}
            require(Files.isRegularFile(world.resolve("level.dat")),"successful rename was rolled back");
            var settings=Files.readAllBytes(world.resolve(SETTINGS));
            var level=Files.readAllBytes(world.resolve("level.dat"));
            try(var in=new GZIPInputStream(Files.newInputStream(world.resolve(SETTINGS)))){
                var envelope=(CompoundTag)NbtCodec.readNamed(in.readAllBytes(),NbtCodec.DEFAULT_LIMITS).tag();
                require(envelope.children().get("DataVersion").equals(new IntTag(MinecraftProtocol.DATA_VERSION)),"saved version");
                require(envelope.children().get("data").equals(StockWorldInitializer.settings(SEED,true,false)),
                        "seed or generator changed after first-start refusal");
            }
            // A new invocation cannot treat the fully published world as a new save.
            try{StockWorldInitializer.createFlat(world,assets,99L);throw new AssertionError("existing world recreated");}
            catch(IOException expected){require(expected.getMessage().contains("already exists"),"unexpected retry refusal: "+expected);}
            // This is the ordinary existing-world startup, not an independent decoder.
            try(var opened=SavedWorldStart.open(world)){
                require(opened.metadata().initialized(),"published world uninitialized");
                require(opened.metadata().spawn().pos().equals(new BlockPos(0,-60,0)),"flat initial spawn");
            }
            require(Arrays.equals(settings,Files.readAllBytes(world.resolve(SETTINGS))),"cold start changed settings bytes");
            require(Arrays.equals(level,Files.readAllBytes(world.resolve("level.dat"))),"cold start changed level bytes");
            try(var children=Files.list(parent)){
                require(children.noneMatch(p->p.getFileName().toString().startsWith(".calcite-world-")),"abandoned stage");
            }
            System.out.println("First world fence refusal preserved exact "+settings.length+" generator-settings bytes and "+level.length+" level bytes; cold reopen retained seed and flat generator.");
        }finally{
            try(var files=Files.walk(base)){
                for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);
            }
        }
    }

    private static Path assets(Path base)throws IOException{
        String play=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(play!=null)return Path.of(play);
        String s=System.getenv("CALCITE_TEST_SURFACE_ASSETS"),
                c=System.getenv("CALCITE_TEST_CARVER_ASSETS"),f=System.getenv("CALCITE_TEST_FEATURE_FACTS");
        if(s==null||c==null||f==null)return null;
        Path out=Files.createDirectory(base.resolve("assets"));
        Files.copy(Path.of(s),out.resolve("surface.json.gz"));
        Files.copy(Path.of(c),out.resolve("carvers.json.gz"));
        Files.copy(Path.of(f),out.resolve("features.gz"));
        return out;
    }

    private static void require(boolean condition,String message){if(!condition)throw new AssertionError(message);}
}
