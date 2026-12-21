package calcite.world;

import java.nio.file.Path;
import java.util.Map;

/** Reusing a stock transition must preserve every block, mark and subsequent resolver state. */
public final class StockTerrainMemoTest {
    public static void main(String[] args) throws Exception {
        if (args.length != 2) throw new IllegalArgumentException("SURFACE_ASSETS CARVER_ASSETS");
        var surfaces = SurfaceAssets.open(Path.of(args[0]));
        var carvers = CarverAssets.open(Path.of(args[1]));
        var biomes = ClimateBiomeSource.read(Map.of("type","minecraft:multi_noise","preset","minecraft:overworld"));
        var memo = new StockTerrainMemo(2 << 20);
        var level = new NoiseTerrain.Level(-64,32);
        var a = new ChunkPos(-1,0);
        var b = new ChunkPos(0,0);
        var original = worker(surfaces,carvers,biomes);
        var first = memo.terrain(original,a,level);
        var afterFirst = original.history();
        var second = memo.terrain(original,b,level);
        var afterSecond = original.history();

        var next = worker(surfaces,carvers,biomes);
        same(first,memo.terrain(next,a,level));
        if (!afterFirst.equals(next.history())) throw new AssertionError("first hit changed history");
        same(second,memo.terrain(next,b,level));
        if (!afterSecond.equals(next.history())) throw new AssertionError("second hit changed history");
        var stats = memo.snapshot();
        if (stats.hits()!=2 || stats.misses()!=2 || stats.entries()!=2 || stats.bytes()>stats.limit())
            throw new AssertionError("unexpected repeated transitions: "+stats);

        // An independently reached initial resolver state must pass through the same transitions.
        var moved = worker(surfaces,carvers,biomes);
        var reference = worker(surfaces,carvers,biomes);
        moved.chunk(64,-32,level);
        reference.chunk(64,-32,level);
        same(reference.chunk(b.x(),b.z(),level),memo.terrain(moved,b,level));
        if (!moved.history().equals(reference.history())) throw new AssertionError("history diverged on different approach");

        var bypass = new StockTerrainMemo(128);
        var tiny = worker(surfaces,carvers,biomes);
        same(first,bypass.terrain(tiny,a,level));
        if (bypass.snapshot().entries()!=0 || bypass.snapshot().bytes()!=0)
            throw new AssertionError("memo exceeded its byte cap");

        // Each expanded object must remain independent when copied into decoration.
        var hit = memo.terrain(worker(surfaces,carvers,biomes),a,level);
        var target = new FeatureRegion.Chunk(hit);
        int prior = hit.state(1,level.minY(),2);
        target.store(new FeatureRegion.Pos(-15,level.minY(),2),prior==0?1:0);
        if (hit.state(1,level.minY(),2)!=prior) throw new AssertionError("decoration mutated the cached base");
        var restored = memo.featureChunk(worker(surfaces,carvers,biomes),a,level);
        var again = new FeatureRegion.Chunk(hit);
        sameFeature(restored,again);
        restored.store(new FeatureRegion.Pos(-15,level.minY(),2),prior==0?1:0);
        restored.post.getFirst().add(123);
        restored.baseFloor[0] ^= 1;
        var fresh = memo.featureChunk(worker(surfaces,carvers,biomes),a,level);
        sameFeature(fresh,again);

        var coldMemo = new StockTerrainMemo(2 << 20);
        sameFeature(coldMemo.featureChunk(worker(surfaces,carvers,biomes),a,level),again);
        sameFeature(bypass.featureChunk(worker(surfaces,carvers,biomes),a,level),again);
        var blank = new int[256*level.height()];
        blank[11] = SurfaceAssets.state("minecraft:cave_air"); // not interchangeable with ID zero
        var emptyMarks = java.util.stream.IntStream.range(0,level.height()/16)
                .mapToObj(i->java.util.List.of(i)).toList();
        var sparse = new NoiseTerrain.Chunk(level,blank,new int[256],new int[256],emptyMarks);
        var compact = sparse.compactStock(true);
        if (compact.retainedBytes() >= sparse.compactStock().retainedBytes())
            throw new AssertionError("zero tail was not omitted");
        same(sparse,compact.expand());
        sameFeature(new FeatureRegion.Chunk(sparse),compact.featureChunk());
        blank[blank.length-1] = 65536;
        if (sparse.compactStock(true)!=null) throw new AssertionError("wide state truncated");
        System.out.println("StockTerrainMemoTest: exact terrain, transition history, byte cap and mutation isolation");
    }

    private static void sameFeature(FeatureRegion.Chunk a, FeatureRegion.Chunk b) {
        if (!a.level.equals(b.level)||!java.util.Arrays.equals(a.blocks,b.blocks)
                ||!java.util.Arrays.equals(a.nonAir,b.nonAir)||!java.util.Arrays.equals(a.baseFloor,b.baseFloor)
                ||!java.util.Arrays.equals(a.baseSurface,b.baseSurface)||!a.post.equals(b.post))
            throw new AssertionError("different decoration owner");
    }

    private static CarverTerrain worker(SurfaceAssets assets, CarverAssets carvers, ClimateBiomeSource biomes) {
        return new CarverTerrain(assets,carvers,"minecraft:overworld",42,biomes,null,null);
    }

    private static void same(NoiseTerrain.Chunk a,NoiseTerrain.Chunk b) {
        if (!a.level().equals(b.level())) throw new AssertionError("different level");
        for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
            if(a.oceanFloor(x,z)!=b.oceanFloor(x,z)||a.worldSurface(x,z)!=b.worldSurface(x,z))
                throw new AssertionError("different heightmap");
            for(int y=a.level().minY();y<a.level().topExclusive();y++)
                if(a.state(x,y,z)!=b.state(x,y,z)) throw new AssertionError("different block");
        }
        for(int sy=a.level().minY()>>4;sy<a.level().topExclusive()>>4;sy++)
            if(!a.fluidUpdates(sy).equals(b.fluidUpdates(sy))) throw new AssertionError("different fluid marks");
    }
}
