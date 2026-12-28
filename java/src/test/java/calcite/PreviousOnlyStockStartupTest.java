package calcite;

import calcite.world.*;
import java.nio.file.*;
import java.util.Arrays;
import java.util.Comparator;
import java.io.IOException;

/** CAL-3119: the same exclusive startup owner used by the live service, with
 * the native current-version metadata and generator retained in physical files. */
public final class PreviousOnlyStockStartupTest {
    public static void main(String[] args)throws Exception {
        String given=System.getenv("CALCITE_TEST_FULL_ASSETS");
        if(given==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_FULL_ASSETS");return;}
        Path root=Files.createTempDirectory("previous-only-startup"),world=root.resolve("world");
        try {
            StockWorldInitializer.createFlat(world,Path.of(given),1234L);
            Path level=world.resolve("level.dat"), backup=world.resolve("level.dat_old"), settings=world.resolve("data/minecraft/world_gen_settings.dat");
            byte[] prior=Files.readAllBytes(level),generator=Files.readAllBytes(settings);
            Files.move(level,backup);
            try(var passive=SavedWorldStart.open(world)){throw new AssertionError("passive open restored backup");}
            catch(NoSuchFileException expected){}
            check(!Files.exists(level),"passive open created primary");
            try(var start=SavedWorldStart.openForReopenedStockStartup(world,null,null,0,System.currentTimeMillis())){
                check(start.commandSeed()==1234L,"previous-only startup lost seed");
                check(Arrays.equals(prior,Files.readAllBytes(level))&&Arrays.equals(prior,Files.readAllBytes(backup)),"primary or backup differs");
            }
            check(Arrays.equals(generator,Files.readAllBytes(settings)),"settings changed");
            Files.delete(level);Files.delete(settings);
            try(var bad=SavedWorldStart.openForStockStartup(world,null,null,0)){
                throw new AssertionError("missing settings accepted");
            }catch(IOException rejected){
                check(rejected.getMessage().contains("Unable to read or access the world gen settings file!"),rejected.toString());
            }
            check(!Files.exists(level)&&!Files.exists(settings)&&Arrays.equals(prior,Files.readAllBytes(backup)),"refusal changed sources");
            Files.write(settings,generator);
            try(var reopened=SavedWorldStart.openForStockStartup(world,null,null,0)){
                check(reopened.commandSeed()==1234L,"later recovery changed seed");
            }
            check(Arrays.equals(prior,Files.readAllBytes(level))&&Arrays.equals(generator,Files.readAllBytes(settings)),"later recovery changed files");
        } finally {try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
        System.out.println("ok");
    }
    private static void check(boolean ok,String detail){if(!ok)throw new AssertionError(detail);}
}
