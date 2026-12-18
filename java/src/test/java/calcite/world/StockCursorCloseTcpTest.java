package calcite.world;

import calcite.wire.PinnedVanillaRegistrySnapshot;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Objects;

public final class StockCursorCloseTcpTest {
    public static void main(String[] args) throws Exception {
        String path = System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
        if (path == null) {
            System.out.println("Stock cursor-close TCP fixture skipped: official registry export not supplied.");
            return;
        }
        var nativeBytes = new LinkedHashMap<String, byte[]>();
        var stream = StockCursorCloseTcpTest.class.getResourceAsStream("/calcite/world/stock-cursor-close-tcp-native-26.4.1.tsv");
        try (var r = new BufferedReader(new InputStreamReader(Objects.requireNonNull(stream), StandardCharsets.UTF_8))) {
            for (String line; (line = r.readLine()) != null;) {
                if (line.startsWith("#")) continue;
                var f = line.split("\t", -1);
                if (f.length != 2 || nativeBytes.putIfAbsent(f[0], HexFormat.of().parseHex(f[1])) != null) {
                    throw new AssertionError("duplicated or invalid native close observation");
                }
            }
        }
        if (nativeBytes.size() != 7) throw new AssertionError("six official packets and one native save expected");
        Path root = Files.createTempDirectory("calcite-stock-cursor-close");
        try { StockInventoryTcpTest.cursorClose(root, PinnedVanillaRegistrySnapshot.load(Path.of(path)), nativeBytes); }
        finally {
            try (var all = Files.walk(root)) {
                for (var file : all.sorted(Comparator.reverseOrder()).toList()) Files.delete(file);
            }
        }
        System.out.println("Stock cursor-close TCP: explicit ordinary owner, exact vanilla physical placement and subsequent repairs, saved no-drop return.");
    }
}
