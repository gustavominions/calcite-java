package calcite.plugin.wasm;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HexFormat;

/** Runs only the authored, hash-pinned, fixed-page fixture and four constant marker variants. */
public final class ChicoryAbiNegotiationFixture {
    private static final HexFormat HEX = HexFormat.of();
    private static final int MARKER_OPCODE = 195;

    private ChicoryAbiNegotiationFixture() {}

    public static void main(String[] ignored) throws Exception {
        byte[] fixture = HEX.parseHex(Files.readString(Path.of("fixtures/abi-negotiation.hex")).replaceAll("\\s", ""));
        var digest = HEX.formatHex(MessageDigest.getInstance("SHA-256").digest(fixture));
        if (fixture.length != 223 || !digest.equals("3575b9f532c0daa29b2147f5d7dca64b4fc629f193c500388e626e246a8b95cf")
                || !Arrays.equals(fixture, MARKER_OPCODE, MARKER_OPCODE + 5, HEX.parseHex("418180040b"), 0, 5))
            throw new AssertionError("fixture identity or constant offset changed");
        for (int marker : new int[]{0x10000, 0x10001, 0x1ffff, 0x20001}) {
            byte[] module = fixture.clone();
            module[MARKER_OPCODE + 1] = (byte) (0x80 | (marker & 0x7f));
            module[MARKER_OPCODE + 2] = (byte) (0x80 | ((marker >>> 7) & 0x7f));
            module[MARKER_OPCODE + 3] = (byte) (marker >>> 14);
            ChicoryEndpoint candidate;
            try {
                candidate = new ChicoryEndpoint("abi-negotiation", module);
            } catch (IllegalArgumentException ex) {
                if (marker != 0x20001 || !"unsupported ABI major".equals(ex.getMessage())) throw ex;
                System.out.printf("marker=%d incompatible major%n", marker);
                continue;
            }
            try (candidate) {
                if (marker == 0x20001) throw new AssertionError("different guest ABI major admitted");
                var load = candidate.load(new byte[0]);
                var call = candidate.call(0, 0, new byte[0]);
                var unload = candidate.unload();
                String hostAbi = HEX.formatHex(load.output());
                if (load.status() != 0 || !"01000100".equals(hostAbi) || call.status() != 19
                        || unload.status() != 0 || unload.output().length != 0)
                    throw new AssertionError("guest marker, host ABI query and lifecycle differ");
                System.out.printf("marker=%d load=%d host_abi=%s call=%d absent_unload=%d%n",
                        marker, load.status(), hostAbi, call.status(), unload.status());
            }
        }
    }
}
