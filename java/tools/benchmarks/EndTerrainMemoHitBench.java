package calcite.world;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.Map;

/** Compares the legacy two-stage and direct worldgen memo hit on real End snapshots. */
public final class EndTerrainMemoHitBench {
    private static volatile FeatureRegion.Chunk[] retained;
    public static void main(String[] args) throws Exception {
        boolean direct = switch (args[0]) { case "direct" -> true; case "old" -> false; default -> throw new IllegalArgumentException(); };
        var assets = SurfaceAssets.open(Path.of(args[1]));
        var carvers = CarverAssets.open(Path.of(args[2]));
        var source = ClimateBiomeSource.read(Map.of("type","minecraft:the_end"));
        var worker = new CarverTerrain(assets,carvers,"minecraft:end",42,source,null,null);
        var memo = new StockTerrainMemo(16L << 20);
        var level = new NoiseTerrain.Level(0,256);
        var columns = new ChunkPos[]{new ChunkPos(0,0),new ChunkPos(8,12),
                new ChunkPos(64,-1),new ChunkPos(64,0),new ChunkPos(65,1),new ChunkPos(66,2),
                new ChunkPos(-68,0),new ChunkPos(-67,1)};
        for (var pos : columns) memo.terrain(worker,pos,level);
        int work = 96;
        long checksum = 1;
        for (int r=0;r<29;r++) {
            var out = new FeatureRegion.Chunk[work];
            long start = System.nanoTime();
            for (int i=0;i<work;i++) {
                var at = columns[i & (columns.length-1)];
                out[i] = direct ? memo.featureChunk(worker,at,level) : new FeatureRegion.Chunk(memo.terrain(worker,at,level));
            }
            long elapsed = System.nanoTime()-start;
            retained=out;
            for (int i=0;i<columns.length;i++) {
                var chunk=out[i];
                checksum=31*checksum+Arrays.hashCode(chunk.blocks);
                checksum=31*checksum+Arrays.hashCode(chunk.nonAir);
                checksum=31*checksum+Arrays.hashCode(chunk.baseFloor);
                checksum=31*checksum+Arrays.hashCode(chunk.baseSurface);
                checksum=31*checksum+chunk.post.hashCode();
            }
            if(r>=12)System.out.println(elapsed/(work*1000.0));
        }
        if(memo.snapshot().hits()!=29L*work)throw new AssertionError(memo.snapshot());
        System.out.println("checksum "+checksum);
    }
}
