package calcite.world;

import calcite.wire.NbtCodec.CompoundTag;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public final class WorldClockBanksTest {
    private static final String OVERWORLD = "minecraft:overworld", NETHER = "minecraft:the_nether",
            END = "minecraft:the_end";

    private static SavedWorldClocks load(String snbt) {
        return SavedWorldClocks.load(Optional.of((CompoundTag) SnbtInspection.parse(snbt, true)));
    }

    private static void eq(Object got, Object want) {
        if (!Objects.equals(got, want)) throw new AssertionError(got + " != " + want);
    }

    private static String bits(float value) { return Integer.toUnsignedString(Float.floatToRawIntBits(value)); }

    private static void rows(List<String> trace, String label, WorldClockBanks banks, boolean advance) {
        for (var dimension : List.of(OVERWORLD, NETHER, END)) {
            var raw = banks.effective(dimension).clocks();
            var reading = banks.readings(dimension, advance);
            var fields = new ArrayList<String>();
            for (int i = 0; i < reading.size(); i++) {
                var r = reading.get(i);
                var c = raw.get(i);
                fields.add(r.name() + "/" + r.totalTicks() + "/" + bits(r.partialTick()) + "/" + bits(c.rate())
                        + "/" + c.paused() + "/" + bits(r.effectiveRate()));
            }
            trace.add(label + " " + dimension + " " + (banks.overrides().containsKey(dimension) ? "local" : "global")
                    + " " + String.join(",", fields));
        }
    }

    private static String trace() {
        var global = load("""
                {overworld:{total_ticks:1000L,partial_tick:0.75f,rate:0.5f},
                 "minecraft:the_end":{total_ticks:501L,partial_tick:0.25f,rate:2.5f,paused:1b}}
                """);
        var empty = load("{}");
        var partial = load("{overworld:{total_ticks:900L,partial_tick:0.5f,rate:2.0f}}");
        var supplied = new HashMap<>(Map.of(NETHER, empty, END, partial));
        var initial = new WorldClockBanks(global, supplied);
        supplied.clear();

        eq(initial.effective(OVERWORLD), global);
        eq(initial.effective(NETHER), empty);
        eq(initial.effective(END), partial);
        var trace = new ArrayList<String>();
        rows(trace, "active", initial, true);
        rows(trace, "rule-off", initial, false);
        var frozen = new WorldClockBanks(global.tick(false, true),
                Map.of(NETHER, empty.tick(false, true), END, partial.tick(false, true)));
        rows(trace, "frozen", frozen, true);
        var notAdvanced = new WorldClockBanks(global.tick(true, false),
                Map.of(NETHER, empty.tick(true, false), END, partial.tick(true, false)));
        rows(trace, "rule-off-tick", notAdvanced, false);
        var next = new WorldClockBanks(global.tick(true, true),
                Map.of(NETHER, empty.tick(true, true), END, partial.tick(true, true)));
        rows(trace, "running", next, true);
        eq(initial.effective(END).clocks().getFirst().totalTicks(), 900L);
        return String.join("\n", trace) + "\n";
    }

    public static void main(String[] args) throws Exception {
        String trace = trace();
        if (args.length == 1 && args[0].equals("--trace")) System.out.print(trace);
        try (var fixture = Objects.requireNonNull(WorldClockBanksTest.class.getResourceAsStream(
                "world-clock-banks-26.4.1.txt"))) {
            eq(trace, new String(fixture.readAllBytes(), StandardCharsets.UTF_8));
        }
    }
}
