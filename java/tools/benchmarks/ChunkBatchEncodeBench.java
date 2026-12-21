import calcite.runtime.PlayerChunkView;
import calcite.world.ChunkPacket;
import calcite.world.ChunkPos;
import calcite.world.NibbleLayer;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;

/** Eight connections requesting the same ready snapshots and serializing actual chunk batches. */
public final class ChunkBatchEncodeBench {
    private static volatile List<?> retained;

    public static void main(String[] args) throws Exception {
        var workload = new PlayerChunkView.View(new ChunkPos(-22, 19), 4);
        var rng = new Random(4482);
        var sectionBytes = new byte[24 * 848];
        rng.nextBytes(sectionBytes);
        var heights = new long[37];
        for (int i = 0; i < heights.length; i++) heights[i] = rng.nextLong();
        List<NibbleLayer> sky = new ArrayList<>();
        List<NibbleLayer> block = new ArrayList<>();
        for (int i = 0; i < 26; i++) {
            var layer = new NibbleLayer(0);
            layer.setSlice(i & 15, 15);
            sky.add(layer);
            block.add(i % 4 == 0 ? layer : new NibbleLayer(0));
        }
        var light = ChunkPacket.Light.fromLayers(sky, block);
        var maps = List.of(new ChunkPacket.Heightmap(1, heights), new ChunkPacket.Heightmap(4, heights),
                new ChunkPacket.Heightmap(5, heights));
        Map<ChunkPos, Optional<ChunkPacket>> packets = new HashMap<>();
        for (var pos : workload.chunks()) {
            packets.put(pos, Optional.of(new ChunkPacket(pos, maps, sectionBytes, List.of(), light)));
        }
        var digest = MessageDigest.getInstance("SHA-256");
        for (int r = 0; r < 36; r++) {
            var clients = new PlayerChunkView[8];
            for (int u = 0; u < clients.length; u++) {
                clients[u] = new PlayerChunkView(p -> packets.getOrDefault(p, Optional.empty()),
                        PlayerChunkView.Rate.calcite(), PlayerChunkView.DEFAULT_BYTES_PER_TICK);
                clients[u].track(workload, true);
            }
            List<List<PlayerChunkView.Batch>> out = new ArrayList<>();
            long start = System.nanoTime();
            for (var client : clients) out.add(client.next(workload.center(), false));
            long elapsed = System.nanoTime() - start;
            retained = out; // publish resulting arrays, checksum outside timing
            int count = 0;
            long bytes = 0;
            for (var peer : out) for (var batch : peer) {
                count += batch.chunks().size();
                for (byte[] body : batch.packets()) {
                    bytes += body.length;
                    if (r % 3 == 0) digest.update(body);
                }
            }
            if (count != 72 || bytes < sectionBytes.length * 72L) throw new AssertionError("missing chunk bodies");
            if (r >= 16) System.out.println(elapsed / 1_000_000.0);
        }
        System.out.println(HexFormat.of().formatHex(digest.digest()));
    }
}
