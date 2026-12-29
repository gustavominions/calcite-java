package calcite;

import calcite.runtime.StockAdvancementCatalog;
import calcite.runtime.StockBlockLoot;
import calcite.runtime.StockCraftingRecipes;
import calcite.runtime.StockMiningTools;
import calcite.runtime.StockSpawnSettings;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.world.EnvironmentOracle;
import calcite.world.JigsawPools;
import calcite.world.StockStructureTemplates;
import calcite.world.StockWorldGeneration;
import calcite.world.StructureAssets;
import calcite.world.VerifiedVanillaBundle;
import java.io.IOException;
import java.nio.file.Path;
import java.util.concurrent.*;

/** Independent stock data consumers of one already authenticated boot
 * capture. No world, session, listener, save or plugin operations run here. */
record StockBootCatalogs(StockCraftingRecipes crafting,StockAdvancementCatalog advancements,
                         StockBlockLoot loot,StockSpawnSettings spawn,EnvironmentOracle environment,
                         boolean paintingGeometryMatches,StockMiningTools mining,StockWorldGeneration.Structures structures) {
    private record Environment(EnvironmentOracle source,boolean paintingGeometryMatches) {}

    static StockBootCatalogs read(Path assets,VerifiedVanillaBundle bundle,PinnedVanillaRegistrySnapshot registry,
                                  boolean loadLanguage)throws IOException{
        int workers=workerCount(bundle);
        if(workers<2)return sequential(assets,bundle,registry,loadLanguage);
        // Work can overlap, but the constructor receives these parts only
        // in the same order as the previous serial owner. A later failure
        // never masks an earlier one; close joins the finite loader tasks.
        try(var pool=Executors.newFixedThreadPool(workers,Thread.ofPlatform().daemon(true).inheritInheritableThreadLocals(false).name("stock-boot-read-",0).factory())){
            var crafting=pool.submit(()->StockCraftingRecipes.load(bundle,registry));
            var advancements=pool.submit(()->StockAdvancementCatalog.load(bundle,registry));
            var loot=pool.submit(()->StockBlockLoot.load(bundle,registry));
            var spawn=pool.submit(()->StockSpawnSettings.load(bundle));
            var environment=pool.submit(()->environment(bundle,registry,loadLanguage));
            var mining=pool.submit(()->StockMiningTools.load(registry));
            var structure=pool.submit(()->StructureAssets.open(assets.resolve("structures.json.gz"),bundle));
            var pools=pool.submit(()->JigsawPools.openStock(bundle));
            var templates=pool.submit(()->StockStructureTemplates.open(bundle));
            var crafts=await(crafting);var advances=await(advancements);var drops=await(loot);var spawning=await(spawn);
            var env=await(environment);var tools=await(mining);
            var structures=new StockWorldGeneration.Structures(await(structure),await(pools),await(templates));
            return new StockBootCatalogs(crafts,advances,drops,spawning,env.source,env.paintingGeometryMatches,tools,structures);
        }
    }

    static int workerCount(VerifiedVanillaBundle bundle){
        // Do not put formerly serial offline reads or a small JVM heap into
        // concurrent decompression. At most two measured boot workers, no runtime
        // scheduler or caller-controlled external task.
        long heap=Runtime.getRuntime().maxMemory();int cpus=Runtime.getRuntime().availableProcessors();
        if(!bundle.hasBootCapture()||heap<(600L<<20)||cpus<2)return 1;
        return 2;
    }

    private static StockBootCatalogs sequential(Path assets,VerifiedVanillaBundle bundle,
                                                PinnedVanillaRegistrySnapshot registry,boolean language)throws IOException{
        var crafting=StockCraftingRecipes.load(bundle,registry);
        var advancements=StockAdvancementCatalog.load(bundle,registry);
        var loot=StockBlockLoot.load(bundle,registry);
        var spawn=StockSpawnSettings.load(bundle);
        var environment=environment(bundle,registry,language);
        var mining=StockMiningTools.load(registry);
        var structures=new StockWorldGeneration.Structures(StructureAssets.open(assets.resolve("structures.json.gz"),bundle),
                JigsawPools.openStock(bundle),StockStructureTemplates.open(bundle));
        return new StockBootCatalogs(crafting,advancements,loot,spawn,environment.source,environment.paintingGeometryMatches,mining,structures);
    }

    private static Environment environment(VerifiedVanillaBundle bundle,PinnedVanillaRegistrySnapshot registry,
                                           boolean language)throws IOException{
        var environment=EnvironmentOracle.open(bundle,language);
        var paintingSizes=environment.stockPaintingSizes();
        var syncedPaintings=registry.paintingDimensions();
        boolean matches=paintingSizes.size()==syncedPaintings.size()&&!paintingSizes.isEmpty()&&
                paintingSizes.entrySet().stream().allMatch(e->{
                    var synced=syncedPaintings.get(e.getKey());
                    return synced!=null&&synced.width()==e.getValue().width()&&synced.height()==e.getValue().height();
                });
        return new Environment(environment,matches);
    }

    private static <T> T await(Future<T> future)throws IOException{
        try{return future.get();}
        catch(InterruptedException interrupted){Thread.currentThread().interrupt();throw new IOException("stock catalog boot interrupted",interrupted);}
        catch(ExecutionException failed){
            var why=failed.getCause();
            if(why instanceof IOException io)throw io;
            if(why instanceof RuntimeException runtime)throw runtime;
            if(why instanceof Error error)throw error;
            throw new IOException("stock catalog boot failed",why);
        }
    }
}
