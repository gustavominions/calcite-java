package calcite.runtime;

import calcite.data.JsonReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public final class PlayerStatisticsFilesTest {
    private static final String CUSTOM = "minecraft:custom";
    private static final String JUMP = "minecraft:jump";

    private PlayerStatisticsFilesTest() {}

    public static void main(String[] args) throws Exception {
        var registry = StatisticRegistry.VANILLA_26_4_1;
        check(registry.find(CUSTOM, JUMP).orElseThrow().equals(new StatisticRegistry.Ids(8, 23)), "custom stat registry IDs");
        check(registry.find("minecraft:mined", "minecraft:stone").orElseThrow().equals(new StatisticRegistry.Ids(0, 1)), "block IDs");
        check(registry.criterion("custom:jump").orElseThrow().equals("minecraft.custom:minecraft.jump"), "scoreboard criteria");
        check(registry.criterion("unknown:jump").isEmpty(), "unknown criterion");
        check(JsonReader.parseDocument("\ufeff { \"stats\": 1, \"stats\": 2 }").toString().contains("text=2"), "duplicate file keys");
        check(JsonReader.parseDocument("null unread text") == null, "strict top-level null");
        try {
            JsonReader.parseDocument("\"\\ud800\"");
            throw new AssertionError("malformed UTF-16 was not rejected");
        } catch (IllegalArgumentException expected) {
            check(expected.getMessage().contains("surrogate"), "valid UTF-16 in saved documents");
        }

        var stats = new PlayerStatistics(true);
        stats.awardCustom("jump", 3);
        stats.set(CUSTOM, JUMP, Integer.MAX_VALUE);
        stats.awardCustom("jump", 10);
        check(stats.value(CUSTOM,JUMP) == Integer.MAX_VALUE, "upper saturation");
        stats.set(CUSTOM, JUMP, Integer.MIN_VALUE);
        stats.awardCustom("jump", -1);
        check(stats.value(CUSTOM,JUMP) == Integer.MAX_VALUE, "low 32 bit wrap");
        stats.resetCustom("jump");
        check(stats.takeScored().equals(List.of(
                new PlayerStatistics.ScoreChange("minecraft.custom:minecraft.jump", Optional.of(3)),
                new PlayerStatistics.ScoreChange("minecraft.custom:minecraft.jump", Optional.of(10)),
                new PlayerStatistics.ScoreChange("minecraft.custom:minecraft.jump", Optional.of(-1)),
                new PlayerStatistics.ScoreChange("minecraft.custom:minecraft.jump", Optional.empty()))), "award and reset scoring impulses");
        check(stats.takeScored().isEmpty() && stats.takeDirty().equals(List.of(new PlayerStatistics.Count(CUSTOM,JUMP,0)))
                && stats.takeDirty().isEmpty(), "dirty and scoreboard streams clear independently");

        Path temp = Files.createTempDirectory("calcite-player-statistics-test");
        try {
            UUID player = UUID.fromString("00000000-0000-0000-0000-000000000017");
            var first = new PlayerStatisticsFiles(temp);
            check(first.load(player, false).isEmpty() && !Files.exists(temp.resolve("players")), "fresh reads leave disk alone");
            stats.awardCustom("jump", 9);
            first.save(player, stats);
            Path folder = temp.resolve("players").resolve("stats");
            Path file = folder.resolve(player + ".json");
            check(Files.readString(file).equals("{\n  \"stats\": {\n    \"minecraft:custom\": {\n      \"minecraft:jump\": 9\n    }\n  },\n  \"DataVersion\": 5141\n}"),
                    "exact current-version serialized file");
            var loaded = new PlayerStatisticsFiles(temp).load(player, true).orElseThrow();
            check(loaded.value(CUSTOM,JUMP) == 9 && loaded.takeDirty().isEmpty(), "durable reload does not mark dirty");
            loaded.markAllDirty();
            loaded.awardCustom("jump", 2);
            check(loaded.takeDirty().equals(List.of(new PlayerStatistics.Count(CUSTOM,JUMP,11))), "reconnect sends latest only once");
            first.save(player, loaded);
            check(first.load(player, true).orElseThrow().value(CUSTOM,JUMP) == 11, "atomic replacement");

            var broken = List.of(
                    "{\"DataVersion\":5023,\"stats\":{}}".getBytes(StandardCharsets.UTF_8),
                    "{\"DataVersion\":5141,\"stats\":{invalid}}".getBytes(StandardCharsets.UTF_8),
                    "{\"DataVersion\":5141,\"stats\":{\"custom\":{\"unknown\":4}}}".getBytes(StandardCharsets.UTF_8),
                    new byte[] {(byte) 0xc3, 0x28}, new byte[(1 << 20) + 1]);
            for (byte[] bad : broken) {
                Files.write(file, bad);
                requireFailure(() -> first.load(player, false), "corrupt or outdated read");
                requireFailure(() -> first.save(player, stats), "corrupt or outdated overwrite");
                check(java.util.Arrays.equals(Files.readAllBytes(file), bad), "old file remains unmodified");
            }
            Files.delete(file);
            Path borrowed = temp.resolve("borrowed");
            Files.writeString(borrowed, stats.saveJson());
            Files.createSymbolicLink(file, borrowed);
            requireFailure(() -> first.load(player, false), "symlink read");
            requireFailure(() -> first.save(player, stats), "symlink overwrite");
            check(Files.isSymbolicLink(file) && Files.readString(borrowed).equals(stats.saveJson()), "symlink target untouched");
            Files.delete(file);
            Files.delete(folder);
            Files.createSymbolicLink(folder, temp);
            requireFailure(() -> first.load(player, false), "symlink folder read");
            requireFailure(() -> first.save(player, stats), "symlink folder save");
            try (var listing = Files.list(temp)) {
                check(listing.noneMatch(path -> path.getFileName().toString().endsWith(".pending")), "no orphan staging file");
            }
        } finally {
            try (var paths = Files.walk(temp)) {
                for (var path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
        System.out.println("Player statistics files: real atomic saves, reconnect scope, and non-destructive invalid/legacy/link handling");
    }

    private interface Failing { void run() throws IOException; }

    private static void requireFailure(Failing attempt, String message) throws IOException {
        try {
            attempt.run();
            throw new AssertionError("Not refused: " + message);
        } catch (IOException expected) {
            if (expected.getMessage() == null) throw expected;
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
