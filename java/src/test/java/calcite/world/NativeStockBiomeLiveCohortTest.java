package calcite.world;

import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec.*;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Normal stock factory's actual retained-table stages and terminal release. */
public final class NativeStockBiomeLiveCohortTest {
    private static final ChunkPos AT=new ChunkPos(3,1);
    private static StockWorldGeneration source(Path assets,StockWorldGeneration.Structures structures,String biome)throws Exception{
        String dim="minecraft:overworld";
        var source=biome==null?new CompoundTag(Map.of("type",new StringTag("minecraft:multi_noise"),"preset",new StringTag(dim)))
                :new CompoundTag(Map.of("type",new StringTag("minecraft:fixed"),"biome",new StringTag(biome)));
        var generator=new CompoundTag(Map.of("type",new StringTag("minecraft:noise"),"settings",new StringTag(dim),"biome_source",source));
        var stem=new CompoundTag(Map.of("type",new StringTag(dim),"generator",generator));
        var settings=new CompoundTag(Map.of("seed",new LongTag(0),"generate_structures",new ByteTag((byte)0),
                "dimensions",new CompoundTag(Map.of(dim,stem))));
        return StockWorldGeneration.open(settings,dim,SurfaceAssets.open(assets.resolve("surface.json.gz")),
                CarverAssets.open(assets.resolve("carvers.json.gz")),assets.resolve("features.gz"),structures);
    }
    public static void main(String[] args)throws Exception{
        String path=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(path==null){StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(path);var bundle=VerifiedVanillaBundle.open(assets.resolve("server-26.4.1.jar"));
        var structures=new StockWorldGeneration.Structures(StructureAssets.open(assets.resolve("structures.gz"),bundle),
                JigsawPools.openStock(bundle),StockStructureTemplates.open(bundle));
        var src=source(assets,structures,null);
        if(!((FreshStockDecoration)src.begin(AT)).nativeBiomeOrder().isEmpty())throw new AssertionError("generic/replay factory changed");
        if(!((FreshStockDecoration)source(assets,structures,"minecraft:plains").beginOrdinaryFresh(AT)).nativeBiomeOrder().isEmpty())
            throw new AssertionError("fixed source admitted an aligned stock schedule");
        if(NativeStockBiomeSchedule.blockBounds(List.of(new ChunkPos((30_000_000>>4)-1,0))))
            throw new AssertionError("out-of-stock aligned block admitted");

        var live=(FreshStockDecoration)src.beginOrdinaryFresh(AT);
        var real=live.nativeBiomeOrder().stream().filter(j->j.kind()!=NativeStockBiomeSchedule.Kind.STARTS&&j.kind()!=NativeStockBiomeSchedule.Kind.FINISH).toList();
        var terrain=FeatureDependencyPlan.terrainFor(FeatureDependencyPlan.passes(AT,1));
        var release=NativeStockBiomeSchedule.pureHaloRelease(live.nativeBiomeOrder(),List.copyOf(terrain));
        if(real.size()!=344||release.values().stream().mapToInt(List::size).sum()!=175)
            throw new AssertionError("wrong pure halo or actual job count");
        int steps=0,peak=0;
        while(live.hasPendingStage()){
            var next=live.nextNativeBiomeJob();
            if(!next.equals(real.get(steps))||!live.advance())throw new AssertionError("real stage ordering");
            peak=Math.max(peak,live.retainedNativeBiomeRows());steps++;
            if(live.hasPendingStage()&&live.take().isPresent())throw new AssertionError("early publication");
        }
        if(steps!=344||live.nativeBiomeBlocks()!=25||live.generatedTerrainSteps()!=225
                ||live.retainedNativeBiomeRows()!=225||peak>400||live.advance())
            throw new AssertionError("incomplete real cohort/halo lifetime");
        var columns=live.takeManagedGeneratedFull().orElseThrow();
        if(columns.size()!=9||live.retainedNativeBiomeRows()!=0)throw new AssertionError("terminal owner retained rows");
        byte[] actual=FreshStockLighting.parkManagedGeneratedFull(columns.get(AT),0).bytes();
        try(var in=Objects.requireNonNull(NativeStockBiomeLiveCohortTest.class.getResourceAsStream("native-managed-generated-full.nbt"))){
            if(!Arrays.equals(actual,in.readAllBytes()))throw new AssertionError("normal stock factory changed native FULL");
        }
        System.out.println("normal stock factory: 344 real stages, 25 immutable biome blocks, 175 pure halo rows released at last read, peak "+peak+", 225 terminal terrain tables then zero, exact native FULL "+actual.length+" bytes; fixed and generic refusal");
    }
}
