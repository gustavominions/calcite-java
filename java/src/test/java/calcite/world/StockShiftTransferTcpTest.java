package calcite.world;

import calcite.wire.PinnedVanillaRegistrySnapshot;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class StockShiftTransferTcpTest {
    private static final List<String> ORIGINAL = List.of("join", "repair-slot-11", "repair-slot-36", "repair-slot-44",
            "stale-full", "saved-after", "reconnect");

    public static void main(String[] args) throws Exception {
        var official = verifiedFixture();
        String path = System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
        if (path == null) {
            System.out.println("Stock shift-transfer original/official bytes matched; TCP skipped: verified registry export not supplied.");
            System.out.println("ok");
            return;
        }
        Path root = Files.createTempDirectory("calcite-stock-shift-transfer");
        try { StockInventoryTcpTest.shiftTransfer(root, PinnedVanillaRegistrySnapshot.load(Path.of(path)), official); }
        finally {
            try (var all = Files.walk(root)) {
                for (var file : all.sorted(Comparator.reverseOrder()).toList()) Files.delete(file);
            }
        }
        System.out.println("Stock shift-transfer TCP: original and official exact ordinary menu traffic, native save and owner reconnect.");
    }

    static Map<String, byte[]> verifiedFixture() throws Exception {
        var official = fixture("native");
        var original = fixture("calcite");
        if (official.size() != 11 || !List.copyOf(original.keySet()).equals(ORIGINAL)) {
            throw new AssertionError("unexpected official/original stock quick-transfer fixture provenance");
        }
        for (String key : ORIGINAL) {
            if (!Arrays.equals(original.get(key), official.get(key))) {
                throw new AssertionError("official and original Calcite did not agree on " + key);
            }
        }
        return official;
    }

    private static Map<String, byte[]> fixture(String source) throws Exception {
        var name = "/calcite/world/stock-shift-transfer-tcp-" + source + "-26.4.1.tsv";
        var stream = StockShiftTransferTcpTest.class.getResourceAsStream(name);
        var results = new LinkedHashMap<String, byte[]>();
        try (var reader = new BufferedReader(new InputStreamReader(Objects.requireNonNull(stream, name), StandardCharsets.UTF_8))) {
            for (String line; (line = reader.readLine()) != null;) {
                if (line.startsWith("#")) continue;
                String[] f = line.split("\t", -1);
                if (f.length != 2 || results.putIfAbsent(f[0], HexFormat.of().parseHex(f[1])) != null) {
                    throw new AssertionError("invalid or duplicate " + source + " shift-transfer observation");
                }
            }
        }
        return results;
    }
}
