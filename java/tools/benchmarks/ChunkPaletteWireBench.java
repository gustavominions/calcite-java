import calcite.world.ChunkProperties;
import calcite.world.WorldChunk;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Random;

public class ChunkPaletteWireBench {
    static volatile byte[][] retained;
    public static void main(String[] args) throws Exception {
        var chunks = new WorldChunk[3];
        int min = -64;
        var properties = ChunkProperties.vanilla26_4_1();
        var random = new Random(927L);
        for (int i = 0; i < chunks.length; i++) {
            var chunk = new WorldChunk(min, 24, properties);
            int maxState = new int[]{8, 121, 301}[i];
            for (int y = min; y < 128; y++) for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
                chunk.setBlock(x, y, z, 1 + random.nextInt(maxState));
                if (i != 0 && y < 0) chunk.setBiome(x, y, z, random.nextInt(6));
            }
            chunks[i] = chunk;
        }
        var digest = MessageDigest.getInstance("SHA-256");
        for (int r = 0; r < 22; r++) {
            var packets = new byte[100][];
            long start = System.nanoTime();
            for (int i = 0; i < packets.length; i++)
                packets[i] = chunks[i % chunks.length].writePacketSections();
            long dt = System.nanoTime() - start;
            retained = packets;
            if (r >= 8) System.out.println(dt / (packets.length * 1000.0));
            for (int i = 0; i < 3; i++) digest.update(packets[i]);
        }
        System.out.println(HexFormat.of().formatHex(digest.digest()));
    }
}
