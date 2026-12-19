package calcite.wire;

import calcite.test.StandaloneSkip;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

public final class PinnedStockStonecutterTest {
    public static void main(String[] args) throws IOException {
        rejects("minecraft:invented\tminecraft:stone\tminecraft:stone_slab\t2\n".getBytes(StandardCharsets.US_ASCII),
                "stock stonecutter export SHA-256 mismatch");
        rejects(new byte[64 * 1024 + 1], "stock stonecutter export exceeds 64 KiB");
        if (args.length == 0) {
            StandaloneSkip.missing("local stock stonecutter export");
            return;
        }
        var source = Path.of(args[0]);
        var table = PinnedStockStonecutter.load(source);
        var rows = table.rows();
        equal(382, rows.size());
        equal("minecraft:andesite_slab_from_andesite_stonecutting", rows.getFirst().recipe());
        equal("minecraft:yellow_concrete_stairs_from_yellow_concrete_stonecutting", rows.getLast().recipe());
        equal(Map.of(1, 234L, 2, 108L, 4, 32L, 8, 8L), rows.stream().collect(
                Collectors.groupingBy(row -> row.cutting().result().count(), Collectors.counting())));
        equal(382, table.wireEntries().count());
        var wire = table.wireEntries();
        byte[] body = new PacketWriter().varInt(wire.count()).raw(wire.contents()).toByteArray();
        equal(3169, body.length);
        if (args.length == 2 && !Arrays.equals(Files.readAllBytes(Path.of(args[1])), body))
            throw new AssertionError("stock stonecutter wire differs from the native body");
        var tampered = Files.readAllBytes(source);
        tampered[0] ^= 1;
        rejects(tampered, "stock stonecutter export SHA-256 mismatch");
        System.out.println("Pinned stock stonecutter: 382 ordered definitions, exact count-prefixed native wire");
    }

    private static void rejects(byte[] bytes, String reason) throws IOException {
        try {
            PinnedStockStonecutter.load(new ByteArrayInputStream(bytes));
            throw new AssertionError("invalid stock stonecutter export accepted");
        } catch (ProtocolException expected) {
            equal(reason, expected.getMessage());
        }
    }

    private static void equal(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) throw new AssertionError("expected " + expected + ", got " + actual);
    }
}
