package calcite.world;

import calcite.wire.NbtCodec.CompoundTag;
import java.io.IOException;
import java.nio.file.Path;

/** One offline invocation owns the authenticated source archive and immutable
 * catalog. A worker creates only its own on-demand mutable decoder,
 * never reopening the original bundle or sharing decoded mutable state. */
final class OfflineStockGenerationFactory {
    final Path features;final CompoundTag settings;final String dimension;
    final SurfaceAssets surfaces;final CarverAssets carvers;final StructureAssets assets;final JigsawPools pools;
    final StockStructureTemplates templates;
    OfflineStockGenerationFactory(StockGeneratorRenderer.Inputs inputs,long seed,String dimension)throws IOException{
        this.features=inputs.features();this.dimension=dimension;settings=StockWorldInitializer.settings(seed,false,false);
        surfaces=SurfaceAssets.open(inputs.surfaces());carvers=CarverAssets.open(inputs.carvers());
        var verified=VerifiedVanillaBundle.open(inputs.vanillaBundle());
        assets=StructureAssets.open(inputs.structures(),verified);pools=JigsawPools.openStock(verified);
        templates=StockStructureTemplates.open(verified);
    }
    StockWorldGeneration open()throws IOException{
        return StockWorldGeneration.open(settings,dimension,surfaces,carvers,features,
                new StockWorldGeneration.Structures(assets,pools,templates.detachedWorker()));
    }
}
