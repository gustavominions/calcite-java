package calcite.runtime;

import calcite.data.JsonReader;
import calcite.world.HistoricalPlayerProgress.Fallback;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static calcite.runtime.PlayerProgressFiles.Kind.ADVANCEMENTS;
import static calcite.runtime.PlayerProgressFiles.Kind.STATISTICS;

public final class PlayerProgressFilesTest {
    public static void main(String[] args) throws Exception {
        Path world = Files.createTempDirectory("calcite-progress-read");
        try {
            UUID player = UUID.fromString("00000000-0000-0000-0000-000000000017");
            var files = new PlayerProgressFiles(world);
            require(files.load(STATISTICS,player).isEmpty() && !Files.exists(world.resolve("players")), "absent read doesn't create");
            var stats = Files.createDirectories(world.resolve("players/stats")).resolve(player+".json");
            String original = "{\"DataVersion\":2709,\"stats\":{\"minecraft:custom\":{\"play_one_minute\":8}},\"tail\":true}";
            Files.writeString(stats,original);
            var changed = files.load(STATISTICS,player).orElseThrow();
            var expected = JsonReader.parseDocument("{\"DataVersion\":2709,\"stats\":{\"minecraft:custom\":{\"minecraft:play_time\":8}},\"tail\":true}");
            require(changed.data().equals(expected) && changed.version()==2709 && changed.fallback()==Fallback.NONE, "typed old stats");
            require(Files.readString(stats).equals(original), "old stats file never rewritten");
            try {
                new PlayerStatisticsFiles(world).load(player,false);
                throw new AssertionError("historical API changed current-only statistics gate");
            } catch (java.io.IOException expectedCurrentOnly) {
                require(expectedCurrentOnly.getMessage().contains("requires conversion"), "same current-only refusal");
            }

            var advancements = Files.createDirectories(world.resolve("players/advancements")).resolve(player+".json");
            Files.writeString(advancements,"{\"DataVersion\":4310,\"nether/use_lodestone\":{\"done\":true},\"minecraft:story/root\":{}}");
            var earned = files.load(ADVANCEMENTS,player).orElseThrow();
            var entries = (Map<?,?>)earned.data();
            require(new ArrayList<>(entries.keySet()).equals(List.of("minecraft:adventure/use_lodestone","minecraft:story/root","DataVersion")),
                    "advancement rename and source version placed last");
            require(earned.fallback()==Fallback.NONE && earned.version()==4310, "version not stamped at read");

            String duplicate = "{\"DataVersion\":4310,\"minecraft:nether/use_lodestone\":{},\"minecraft:adventure/use_lodestone\":{}}";
            Files.writeString(advancements,duplicate);
            var rejected = files.load(ADVANCEMENTS,player).orElseThrow();
            require(rejected.fallback()==Fallback.FIXER_REJECTED && rejected.data().equals(JsonReader.parseDocument(duplicate)),
                    "retain original when fix would merge duplicate advancements");
            Files.writeString(advancements,"{\"DataVersion\":1e10000,\"minecraft:story/root\":{}}");
            var badVersion = files.load(ADVANCEMENTS,player).orElseThrow();
            require(badVersion.fallback()==Fallback.BAD_VERSION && badVersion.version()==null, "unreadable version isn't a legacy default");

            Files.writeString(advancements,"null");
            var presentNull = files.load(ADVANCEMENTS,player);
            require(presentNull.isPresent() && presentNull.get().data()==null, "separate absent file and JSON null");
            Files.writeString(advancements,"{\"DataVersion\":5141,\"minecraft:story/root\":{}}");
            entries = (Map<?,?>)files.load(ADVANCEMENTS,player).orElseThrow().data();
            require(new ArrayList<>(entries.keySet()).equals(List.of("DataVersion","minecraft:story/root")), "current JSON order unchanged");

            Files.delete(stats);
            Path old = stats.resolveSibling("old_name.json");
            Files.writeString(old, original);
            var denied = files.locateStats(player,"../old_name");
            require(denied.path().equals(stats) && denied.warning().isEmpty() && Files.exists(old), "unreadable username doesn't move");
            var located = files.locateStats(player,"old_name");
            require(located.path().equals(stats) && located.warning().isEmpty() && Files.notExists(old)
                    && Files.readString(stats).equals(original), "legacy stats moved byte for byte");
            Files.writeString(old,"{}");
            files.locateStats(player,"old_name");
            require(Files.readString(old).equals("{}") && Files.readString(stats).equals(original), "existing UUID wins");
            Files.delete(stats);
            Files.createSymbolicLink(stats, stats.resolveSibling("missing.json"));
            located = files.locateStats(player,"old_name");
            require(located.path().equals(old) && located.warning().isPresent() && Files.isSymbolicLink(stats), "collision leaves legacy and link");
            Files.delete(stats);
            Files.delete(old);
            Files.createSymbolicLink(old, advancements);
            located = files.locateStats(player,"old_name");
            require(located.path().equals(stats) && Files.isSymbolicLink(old) && Files.notExists(stats), "legacy symlink isn't moved");
        } finally {
            try (var tree = Files.walk(world)) {
                for (Path path : tree.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
        System.out.println("Player progress: read-time historical stats and advancement migrations leave files unchanged");
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
