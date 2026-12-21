package calcite.world;

import java.io.*;
import java.util.*;
import java.util.zip.*;

public final class AnvilCodecBoundsTest {
    public static void main(String[] args) throws Exception {
        for (int n : new int[]{0, 1, 511, 512, 8191, 8192, 16384, 65535, 65536, 180000}) {
            byte[] raw = new byte[n];
            new Random(1234L + n).nextBytes(raw);
            for (var codec : List.of(AnvilCompression.GZIP, AnvilCompression.DEFLATE)) {
                var expected = new ByteArrayOutputStream();
                try (var out = codec == AnvilCompression.GZIP
                        ? new GZIPOutputStream(expected) : new DeflaterOutputStream(expected)) { out.write(raw); }
                assertSame(expected.toByteArray(), codec.compress(raw));
                assertSame(raw, codec.decompress(expected.toByteArray()));
            }
            assertSame(raw, AnvilCompression.readBounded(new ByteArrayInputStream(raw), n));
            if (n > 0) try {
                AnvilCompression.readBounded(new ByteArrayInputStream(raw), n - 1);
                throw new AssertionError("oversized input accepted");
            } catch (IOException expected) { /* rejected */ }
        }
        byte[] raw = new byte[]{7};
        AnvilCompression.STORED.decompress(raw)[0] = 0;
        if (raw[0] != 7) throw new AssertionError("caller-owned bytes were exposed");

        // Two compressed blocks each start with one literal. A match in the second block
        // may refer to that literal, but must not refer back into the first block.
        byte[] encoded = AnvilCompression.LZ4.compress(new byte[131072]);
        int second = 21 + (encoded[9] & 255) + ((encoded[10] & 255) << 8);
        int sequence = second + 21;
        if ((encoded[sequence] & 0xf0) != 0x10 || encoded[sequence + 2] != 1) throw new AssertionError("fixture");
        encoded[sequence + 2] = 2;
        try {
            AnvilCompression.LZ4.decompress(encoded);
            throw new AssertionError("cross-block reference accepted");
        } catch (IOException expected) {
            if (!"invalid LZ4 offset".equals(expected.getMessage())) throw expected;
        }
        System.out.println("AnvilCodecBoundsTest: exact JDK streams, caps, caller-owned storage, isolated LZ4 blocks");
    }

    private static void assertSame(byte[] a, byte[] b) {
        if (!Arrays.equals(a,b)) throw new AssertionError("different bytes");
    }
}
