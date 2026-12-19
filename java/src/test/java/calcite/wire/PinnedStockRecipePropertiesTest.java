package calcite.wire;

import calcite.test.StandaloneSkip;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

public final class PinnedStockRecipePropertiesTest {
    public static void main(String[] args) throws IOException {
        rejects("minecraft:invented\tsmelting\tminecraft:air\n".getBytes(StandardCharsets.US_ASCII), null,
                "stock recipe properties export SHA-256 mismatch");
        rejects(new byte[64 * 1024 + 1], null, "stock recipe properties export exceeds 64 KiB");
        if (args.length == 0) {
            StandaloneSkip.missing("local stock recipe property and registry exports");
            return;
        }

        var file = Path.of(args[0]);
        var registry = PinnedVanillaRegistrySnapshot.load(Path.of(args[1]));
        var table = PinnedStockRecipeProperties.load(file, registry);
        var sets = table.itemSets();
        equal(List.of("smithing_base", "smithing_template", "smithing_addition", "furnace_input",
                "blast_furnace_input", "smoker_input", "campfire_input", "brewing_input", "brewing_reagent"),
                sets.stream().map(set -> set.key().substring(10)).toList());
        equal(List.of(37, 19, 11, 163, 62, 9, 9, 3, 22), sets.stream().map(set -> set.itemIds().size()).toList());
        for (var set : sets) {
            int previous = 0;
            for (int id : set.itemIds()) {
                if (previous >= id) throw new AssertionError("unsorted or duplicate stock property ID");
                previous = id;
            }
        }
        var wire = table.wire();
        equal(869, wire.length);
        if (args.length == 3 && !Arrays.equals(Files.readAllBytes(Path.of(args[2])), wire))
            throw new AssertionError("stock recipe property bytes differ from the original");
        var rows = Files.readAllBytes(file);
        rejects(rows, null, "stock recipe properties require the verified registry export");
        rows[0] ^= 1;
        rejects(rows, registry, "stock recipe properties export SHA-256 mismatch");
        System.out.println("Pinned stock recipe properties: all nine item sets, exact original numeric layout");
    }

    private static void rejects(byte[] rows, PinnedVanillaRegistrySnapshot registry, String reason) throws IOException {
        try {
            PinnedStockRecipeProperties.load(new ByteArrayInputStream(rows), registry);
            throw new AssertionError("invalid stock recipe property export accepted");
        } catch (ProtocolException expected) {
            equal(reason, expected.getMessage());
        }
    }

    private static void equal(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) throw new AssertionError("expected " + expected + ", got " + actual);
    }
}
