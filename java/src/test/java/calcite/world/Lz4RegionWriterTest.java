package calcite.world;

import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HexFormat;

public final class Lz4RegionWriterTest {
    public static void main(String[] args) throws Exception {
        // SHA-256 from cx_lz4_compress in the Calx 34c6db6258fa runtime pinned by faf2c24c.
        exact(new byte[0], 21, "cd980d5feb8dc43a46ec5759c37af4abf4e91627c72aec998495d1e415401cb6");
        exact(period(1, 12), 54, "6bd18121147130b8682b7a9f432155c9e688a941e3bf4f805dc28dd9c60dc545");
        exact(period(1, 13), 52, "35b5cc33237e4c47bd3b03c0ec7d00fb8e6677f5f3c1a5ff0fc62abfaa951d7c");
        exact(period(7, 10_000), 98, "34e1763986a5f0d2603c9f3d2f7b57e235774b822e39435a759e0b25eca23a05");
        exact(noise(11, 65_535), 65_577, "ddcbcfed8079dc48ae0b5d3d255bbf3187d548db9d1f7a454135e0277b1c4aa6");
        exact(period(19, 65_536), 328, "10ddcee400c49fa027b540a80bce9e72a84ab3dc99632e99d6234ac8ad0410d1");

        var mixed = Arrays.copyOf(period(6, 65_536), 2 * 65_536 + 79);
        System.arraycopy(noise(9, 65_536), 0, mixed, 65_536, 65_536);
        System.arraycopy(period(23, 79), 0, mixed, 2 * 65_536, 79);
        exact(mixed, 65_926, "c3a7bf3d6cc1a9449bd49fbb015f5e58f6a859c45a3a9537d150ddbd02e12401");

        var splice = noise(39, 60_000);
        for (int i = 8192; i < 40_000; i++) splice[i] = splice[1800 + i % 37];
        for (int i = 48_000; i < 51_000; i++) splice[i] = splice[1400 + i % 11];
        exact(splice, 25_756, "716400a62c4698f890a23d6bcc36b9b8ad415ff637a4c61e4fd19d23ce7aae23");
        System.out.println("LZ4 region writer: eight exact Calx streams including raw, compressed and mixed blocks");
    }

    private static byte[] period(int period, int n) {
        var data = new byte[n];
        for (int i = 0; i < n; i++) data[i] = (byte) (97 + i % period);
        return data;
    }

    private static byte[] noise(long seed, int n) {
        var data = new byte[n];
        for (int i = 0; i < n; i++) {
            seed = seed * 6364136223846793005L + 1442695040888963407L;
            data[i] = (byte) (seed >>> 56);
        }
        return data;
    }

    private static void exact(byte[] raw, int length, String expected) throws Exception {
        var encoded = AnvilCompression.LZ4.compress(raw);
        var actual = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(encoded));
        if (encoded.length != length || !actual.equals(expected))
            throw new AssertionError(raw.length + " byte input: " + encoded.length + " bytes, digest " + actual);
        if (!Arrays.equals(raw, AnvilCompression.LZ4.decompress(encoded)))
            throw new AssertionError("cannot reopen the " + raw.length + " byte input");
    }
}
