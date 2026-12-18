package calcite.runtime;

import calcite.game.ScheduledBlockTicks;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.PlayLevelInfoPackets;
import calcite.world.LevelData;
import calcite.world.PreparedOverworldEnvironment;
import calcite.world.PreparedOverworldEnvironment.Weather;
import calcite.world.PreparedOverworldTick;
import calcite.world.SavedWorldClocks;
import calcite.world.WorldgenRandom;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public final class PlayWeatherSyncTest {
    public static void main(String[] args) throws Exception {
        var trace = new ArrayList<String>();
        run(trace, "start", new Weather(0, 1, 1, false, false, false), true, 24);
        run(trace, "stop", new Weather(1, 8, 9, true, true, false), true, 86);
        run(trace, "dry", new Weather(0, 8, 9, true, true, false), false, 3);
        try (var fixture = Objects.requireNonNull(
                PlayWeatherSyncTest.class.getResourceAsStream("/wire/weather-sync-779.tsv"))) {
            var expected = new String(fixture.readAllBytes(), StandardCharsets.US_ASCII).lines().toList();
            check(trace.size() == expected.size(), "weather transcript size");
            for (int i = 0; i < expected.size(); i++)
                check(trace.get(i).equals(expected.get(i)), "weather transcript: " + trace.get(i) + " != " + expected.get(i));
        }
        System.out.println("PlayWeatherSyncTest: native fades, rain thresholds and audience choices (" + trace.size() + " rows)");
    }

    private static void run(List<String> trace, String label, Weather initial, boolean weathered, int count) throws Exception {
        var data = LevelData.parse(new CompoundTag(Map.of()));
        var clocks = SavedWorldClocks.load(Optional.empty());
        var world = new PreparedOverworldTick(data, clocks, new ScheduledBlockTicks(), new ScheduledBlockTicks());
        var environment = new PreparedOverworldEnvironment(initial, weathered, Map.of(), List.of());
        var random = new WorldgenRandom.Legacy(26041);
        for (int t = 1; t <= count; t++) {
            world.advanceClocks(t > 1, true);
            var tick = world.updateEnvironment(environment, t > 1, t != 3, random::nextInt);
            world.tickTime(t > 1, ignored -> {});
            if (t <= 3 || t == count || tick.changes().stream().anyMatch(PreparedOverworldEnvironment.Event::everyone)) {
                trace.add(line(label, t, "global", PlayWeatherSync.updates(tick, false, false)));
                trace.add(line(label, t, "mixed", PlayWeatherSync.updates(tick, false, true)));
                trace.add(line(label, t, "local", PlayWeatherSync.updates(tick, true, true)));
            }
        }
    }

    private static String line(String label, int t, String mode, List<PlayWeatherSync.Update> updates) throws Exception {
        var out = new ArrayList<String>(updates.size());
        for (var update : updates) {
            var packet = update.packet();
            check(PlayLevelInfoPackets.readGameEvent(packet).equals(update.event()), "weather packet fields");
            out.add(update.audience() + ":" + HexFormat.of().formatHex(packet));
        }
        return label + "\t" + t + "\t" + mode + "\t" + (out.isEmpty() ? "-" : String.join(",", out));
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
