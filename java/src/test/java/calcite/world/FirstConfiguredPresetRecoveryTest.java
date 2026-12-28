package calcite.world;

import calcite.config.OrderedProperties;
import calcite.wire.NbtCodec.*;
import java.nio.file.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Actual first metadata owner and recovery of pre-settings directory cuts. */
public final class FirstConfiguredPresetRecoveryTest {
    private static final Path SETTINGS=Path.of("data/minecraft/world_gen_settings.dat");
    private static final String OVER="minecraft:overworld",NETHER="minecraft:the_nether",END="minecraft:the_end";
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static OrderedProperties props(String type,String seed){
        String raw="level-type="+type+"\nlevel-seed="+seed+"\ngenerate-structures=false\ngenerator-settings=ignored outside flat\n";
        return OrderedProperties.decode(raw.getBytes(StandardCharsets.UTF_8)).properties();
    }
    private static CompoundTag settings(Path root)throws IOException{
        return (CompoundTag)((CompoundTag)WorldTimeFiles.document(WorldTimeFiles.Image.capture(root.resolve(SETTINGS))).tag()).children().get("data");
    }
    private static Map<String,Tag> gen(CompoundTag data,String dimension){
        var stems=((CompoundTag)data.children().get("dimensions")).children();
        return ((CompoundTag)((CompoundTag)stems.get(dimension)).children().get("generator")).children();
    }
    private static void eq(Tag actual,Tag expected,String why){check(Objects.equals(actual,expected),why+": "+actual);}
    private static void string(Tag actual,String expected,String why){eq(actual,new StringTag(expected),why);}
    private static void noLevel(Path world){
        check(Files.notExists(world.resolve("level.dat"))&&Files.notExists(world.resolve("level.dat_old")),"failed settings created level");
    }
    @FunctionalInterface interface Attempt{void run()throws Exception;}
    private static void refuse(Attempt attempt)throws Exception{try{attempt.run();}catch(IOException expected){return;}throw new AssertionError("unsafe first start admitted");}
    public static void main(String[] args)throws Exception{
        Path assets=Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_PLAY_ASSETS")));
        Path tmp=Files.createTempDirectory("configured-first-presets");
        var bundle=VerifiedVanillaBundle.open(assets.resolve("server-26.4.1.jar"));
        var surfaces=SurfaceAssets.open(assets.resolve("surface.json.gz"));
        var carvers=CarverAssets.open(assets.resolve("carvers.json.gz"));var facts=assets.resolve("features.gz");
        try{
            String[] presets={"large_biomes","amplified","single_biome_surface","debug_all_block_states","flat_all_dimensions"};
            Path flatAll=null;
            for(int i=0;i<presets.length;i++){
                String preset=presets[i];long seed=1234+i;
                var world=tmp.resolve(preset);
                // All actual interrupted prefix shapes: neither directory,
                // world only, data only, empty settings parent, marker only.
                if(i==1)Files.createDirectory(world);
                if(i==2)Files.createDirectories(world.resolve("data"));
                if(i==3)Files.createDirectories(world.resolve("data/minecraft"));
                if(i==4){Files.createDirectory(world);Files.write(world.resolve("session.lock"),new byte[]{(byte)0xe2,(byte)0x98,(byte)0x83});}
                StockWorldInitializer.createFromProperties(world,assets,props("minecraft:"+preset,Long.toString(seed)),false,bundle);
                var data=settings(world);var bytes=Files.readAllBytes(world.resolve(SETTINGS));
                eq(data.children().get("seed"),new LongTag(seed),"configured seed");
                eq(data.children().get("generate_structures"),new ByteTag((byte)0),"configured structures");
                var over=gen(data,OVER);
                if(i<2){string(over.get("type"),"minecraft:noise","noise type");string(over.get("settings"),"minecraft:"+preset,"preset noise");}
                if(i==2){
                    string(over.get("settings"),"minecraft:overworld","single-biome noise");
                    var source=((CompoundTag)over.get("biome_source")).children();
                    string(source.get("type"),"minecraft:fixed","fixed biome");string(source.get("biome"),"minecraft:plains","fixed plains");
                }
                if(i==3)string(over.get("type"),"minecraft:debug","debug generator preserved");
                if(i==4){flatAll=world;for(String dimension:List.of(OVER,NETHER,END))string(gen(data,dimension).get("type"),"minecraft:flat","all-flat dimension");}
                try(var owner=SavedWorldStart.openForStockStartup(world,null,null,0)){
                    check(owner.commandSeed()==seed&&!owner.metadata().initialized(),"first marker seed/phase");
                    if(i>=3){
                        owner.initializeStockSpawn(surfaces,carvers,facts,null,SavedChunkTicks.stockOwner());
                        if(i==3)check(owner.metadata().spawn().pos().equals(new BlockPos(0,80,0)),"actual debug spawn");
                    }
                    for(String dimension:List.of(OVER,NETHER,END)){
                        var generation=i>=3?owner.stockGeneration(dimension,surfaces,carvers,facts,null):
                            StockWorldGeneration.open(data,dimension,surfaces,carvers,facts,null);
                        check(generation.seed()==seed,"cold generator seed");
                    }
                }
                refuse(()->StockWorldInitializer.createFromProperties(world,assets,props("minecraft:normal","99"),false,bundle));
                check(Arrays.equals(bytes,Files.readAllBytes(world.resolve(SETTINGS))),"existing settings overwritten");
            }
            // Three actual physically owned flat preset generators with the native
            // distinct layer stacks; no all-normal fallback or root-only seed.
            try(var owner=SavedWorldStart.openForStockStartup(flatAll,null,null,0)){
                int idx=0;
                for(String dimension:List.of(OVER,NETHER,END)){
                    int y=idx==0?-64:0;String material=List.of("sandstone","basalt","end_stone").get(idx++);
                    var generation=owner.stockGeneration(dimension,surfaces,carvers,facts,null);
                    var pos=new ChunkPos(0,0);var job=generation.begin(pos);while(job.advance()){}
                    var body=job.take().orElseThrow().get(pos).terrain().column();
                    var registry=VanillaWorldRegistries.v26_4_1().blockStates();
                    check(body.block(0,y,0)==registry.decode(new StringTag("minecraft:bedrock"))&&
                        body.block(0,y+1,0)==registry.decode(new StringTag("minecraft:"+material)),"wrong actual flat dimension terrain "+dimension);
                }
            }
            // Existing normal root is not a new world's fallback; restore an
            // obstructed new root then read the configured replacement.
            Path blocked=tmp.resolve("blocked");Path obstacle=blocked.resolve(SETTINGS).resolve("keep");
            Files.createDirectories(obstacle.getParent());Files.writeString(obstacle,"keep");
            refuse(()->StockWorldInitializer.createFromProperties(blocked,assets,props("minecraft:amplified","23"),false,bundle));
            noLevel(blocked);check(Files.readString(obstacle).equals("keep"),"removed foreign obstruction");
            Files.delete(obstacle);Files.delete(obstacle.getParent()); // disposable fixture releases its obstruction
            StockWorldInitializer.createFromProperties(blocked,assets,props("minecraft:amplified","23"),false,bundle);
            eq(settings(blocked).children().get("seed"),new LongTag(23),"retry configured seed");
            string(gen(settings(blocked),OVER).get("settings"),"minecraft:amplified","retry generator");
            // Actual refused settings publication before the level name.
            Path denied=tmp.resolve("denied");var parent=Files.createDirectories(denied.resolve("data/minecraft"));
            if(Files.getFileStore(parent).supportsFileAttributeView("posix")){
                var prior=Files.getPosixFilePermissions(parent);
                try{
                    Files.setPosixFilePermissions(parent,java.nio.file.attribute.PosixFilePermissions.fromString("r-x------"));
                    boolean actual=false;
                    try{Files.createFile(parent.resolve("probe"));Files.delete(parent.resolve("probe"));}
                    catch(AccessDeniedException e){actual=true;}
                    if(actual){
                        refuse(()->StockWorldInitializer.createFromProperties(denied,assets,props("minecraft:single_biome_surface","31"),false,bundle));
                        noLevel(denied);check(Files.notExists(denied.resolve(SETTINGS)),"settings published despite refusal");
                    }
                }finally{Files.setPosixFilePermissions(parent,prior);}
            }
            StockWorldInitializer.createFromProperties(denied,assets,props("minecraft:single_biome_surface","31"),false,bundle);
            eq(settings(denied).children().get("seed"),new LongTag(31),"first write retry seed");
            // Deliberately missing existing settings: do not guess a new seed.
            byte[] level=Files.readAllBytes(denied.resolve("level.dat"));
            Files.delete(denied.resolve(SETTINGS));
            refuse(()->StockWorldInitializer.createFromProperties(denied,assets,props("minecraft:amplified","77"),false,bundle));
            refuse(()->{try(var ignored=SavedWorldStart.openForStockStartup(denied,null,null,0)){}});
            check(Arrays.equals(level,Files.readAllBytes(denied.resolve("level.dat")))&&Files.notExists(denied.resolve(SETTINGS)),"existing world fallback mutated");
            System.out.println("first config: 5 native preset metadata pairs and 15 cold generators, exact distinct actual flat dimension stacks, actual debug spawn, empty-prefix and file refusal retries, existing missing settings unchanged");
        }finally{try(var paths=Files.walk(tmp)){for(var f:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }
}
