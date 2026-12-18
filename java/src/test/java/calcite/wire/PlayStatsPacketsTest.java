package calcite.wire;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;

import static calcite.wire.PlayStatsPackets.Kind.*;
import static calcite.wire.PlayRespawnPackets.ClientCommand.*;

public final class PlayStatsPacketsTest {
    private static final HexFormat HEX = HexFormat.of();
    private final Map<String, Map<String, Integer>> ids = new HashMap<>();
    private final Map<String, byte[]> nativeAwards = new LinkedHashMap<>();
    private final Map<String, byte[]> nativeRequests = new LinkedHashMap<>();
    private final PlayerStatsCounter.RegistryView view = new PlayerStatsCounter.RegistryView() {
        @Override public int id(String r, String k) { return ids.getOrDefault(r, Map.of()).getOrDefault(k, -1); }
        @Override public boolean shownAsBaseItem(String name) { return name.equals("test:visual"); }
    };

    public static void main(String[] args) throws Exception {
        var test = new PlayStatsPacketsTest();
        test.loadFixture();
        test.nativeParity();
        test.boundedMalformedAndDetached();
    }

    private void loadFixture() throws Exception {
        try (var bytes = PlayStatsPacketsTest.class.getResourceAsStream("/calcite/wire/stats-wire-779.txt");
             var lines = new BufferedReader(new InputStreamReader(bytes, StandardCharsets.UTF_8))) {
            for (String line; (line = lines.readLine()) != null;) {
                var cells = line.split(" ");
                switch (cells[0]) {
                    case "id" -> check(ids.computeIfAbsent(cells[1], k -> new HashMap<>())
                            .put(cells[2], Integer.parseInt(cells[3])) == null, "duplicate fixture registry key");
                    case "a" -> nativeAwards.put(cells[1], HEX.parseHex(cells[2]));
                    case "r" -> nativeRequests.put(cells[1], HEX.parseHex(cells[2]));
                    default -> throw new AssertionError("unknown pinned fixture row");
                }
            }
        }
        check(nativeAwards.size() == 9 && nativeRequests.size() == 3, "complete capture");
    }

    private void nativeParity() throws Exception {
        request("stats", REQUEST_STATS);
        request("respawn", PERFORM_RESPAWN);
        request("rules", REQUEST_GAMERULE_VALUES);
        var stats = new PlayerStatsCounter();
        verify("empty", stats.respond(REQUEST_STATS, view).orElseThrow());
        var key = List.of(key(MINED, "stone"), key(CRAFTED, "crafting_table"), key(USED, "stick"),
                key(BROKEN, "wooden_pickaxe"), key(PICKED_UP, "diamond"), key(DROPPED, "iron_ingot"),
                key(KILLED, "zombie"), key(KILLED_BY, "skeleton"), key(CUSTOM, "play_time"));
        for (int i = 0; i < key.size(); i++) stats.set(key.get(i), i * 37 - 2);
        stats.set(key.get(2), 129);
        stats.set(key.get(8), 2_147_483_642);
        stats.award(key.get(8), 11);
        check(stats.value(key.get(8)) == Integer.MAX_VALUE, "upper saturation");
        stats.set(new PlayerStatsCounter.Key(CRAFTED, "test:visual"), 912);
        stats.set(new PlayerStatsCounter.Key(USED, "test:unmapped"), 981);
        check(stats.respond(PERFORM_RESPAWN, view).isEmpty(), "other command cannot consume stats");
        check(stats.respond(REQUEST_GAMERULE_VALUES, view).isEmpty(), "rules command cannot consume stats");
        var mixed = stats.respond(REQUEST_STATS, view).orElseThrow();
        verify("mixed", mixed);
        check(mixed.stats().size() == 9, "missing and custom-as-base keys withheld");
        verify("clean", stats.respond(REQUEST_STATS, view).orElseThrow());
        var customs = new String[40];
        ids.get("custom_stat").forEach((name, id) -> customs[id] = name);
        for (int i = 0; i < customs.length; i++) {
            var k = new PlayerStatsCounter.Key(CUSTOM, customs[i]);
            stats.set(k, (i - 5) * 128);
            if (i % 11 == 0) stats.award(k, Integer.MAX_VALUE);
            if (i % 7 == 0) stats.award(k, -17);
        }
        verify("grown", stats.takeDirty(view));
        stats.markAllDirty();
        var rejoin = stats.takeDirty(view);
        check(rejoin.stats().size() == 48, "joined cohort includes every resolved entry once");
        verify("rejoin", rejoin);
        stats.set(key.get(8), 0);
        stats.set(key.get(0), Integer.MIN_VALUE);
        stats.award(key.get(0), -1);
        stats.set(key.get(6), Integer.MIN_VALUE);
        check(stats.value(key.get(0)) == Integer.MAX_VALUE, "signed underflow wraps");
        verify("delta", stats.takeDirty(view));
        stats.set(key.get(8), 42);
        verify("no_registry", stats.takeDirty((r, k) -> -1));
        verify("no_retry", stats.takeDirty(view));
        stats.markAllDirty();
        verify("rejoin_after_unknown", stats.takeDirty(view));
    }

    private void boundedMalformedAndDetached() throws Exception {
        for (String bad : List.of("0300", "04", "04ffffffff0f", "04818004", "0401", "0401090000",
                "0401ff010000", "040108ffffffff0f00", "04010801808080808000", "0402080100080101", "040000")) {
            try { PlayStatsPackets.readAward(HEX.parseHex(bad)); }
            catch (ProtocolException e) { continue; }
            throw new AssertionError("accepted malformed stats " + bad);
        }

        var c = PlayerStatsCounter.fromDecoded(List.of(
                new PlayerStatsCounter.Counted(key(CUSTOM, "play_time"), 0),
                new PlayerStatsCounter.Counted(key(MINED, "stone"), -33)));
        check(c.value(key(MINED, "stone")) == -33, "decoded state preserved");
        check(c.takeDirty(view).stats().isEmpty(), "decoded data starts clean");
        c.markAllDirty();
        var sent = c.takeDirty(view);
        check(sent.stats().containsAll(List.of(new PlayStatsPackets.Stat(CUSTOM, 1, 0),
                new PlayStatsPackets.Stat(MINED, 1, -33))), "zero remains a legitimate measured stat");
        c.markAllDirty();
        check(c.takeDirty((r, k) -> "stat_type".equals(r) ? 9 : view.id(r, k)).stats().isEmpty(),
                "unexpected remapped stat types refused");
    }

    private static PlayerStatsCounter.Key key(PlayStatsPackets.Kind kind, String path) {
        return new PlayerStatsCounter.Key(kind, "minecraft:" + path);
    }

    private void request(String label, PlayRespawnPackets.ClientCommand action) throws Exception {
        byte[] nativeBody = nativeRequests.get(label);
        check(PlayRespawnPackets.readClientCommand(nativeBody) == action, "native command " + label);
        check(Arrays.equals(nativeBody, PlayRespawnPackets.writeClientCommand(action)), "encoded command " + label);
    }

    private void verify(String label, PlayStatsPackets.Award produced) throws Exception {
        byte[] bytes = nativeAwards.get(label);
        check(PlayStatsPackets.readAward(bytes).equals(produced), "native semantic order " + label);
        check(Arrays.equals(bytes, PlayStatsPackets.writeAward(produced)), "native exact bytes " + label);
    }

    private static void check(boolean ok, String description) {
        if (!ok) throw new AssertionError(description);
    }
}
