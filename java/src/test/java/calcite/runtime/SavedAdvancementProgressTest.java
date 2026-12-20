package calcite.runtime;

import calcite.world.SavedAdvancementProgress;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static calcite.runtime.PlayerProgressFiles.Kind.ADVANCEMENTS;
import static calcite.world.SavedAdvancementProgress.formatObtained;
import static calcite.world.SavedAdvancementProgress.parseObtained;

public final class SavedAdvancementProgressTest {
    public static void main(String[] args) throws Exception {
        dates();
        var world=Files.createTempDirectory("calcite-advancement-input");
        try {
            var player=UUID.fromString("00000000-0000-0000-0000-000000000017");
            var files=new PlayerProgressFiles(world);
            require(files.loadAdvancements(player).isEmpty(),"missing progress");
            var file=Files.createDirectories(world.resolve("players/advancements")).resolve(player+".json");
            String original="""
                    {"DataVersion":4310,
                     "minecraft:adventure/adventuring_time":{"criteria":{"minecraft:plains":"1970-01-01 01:00:05 +0100"}},
                     "end/elytra":{"criteria":{"elytra":"1970-01-01 01:00:01 +0100"},"done":false},
                     ":story/root":{"criteria":{"crafting_table":"1970-01-01 00:00:01 +0000"},"done":0},
                     "nether/use_lodestone":{"done":true,"criteria":null},
                     "rig:empty":{"criteria":{},"done":null}}
                    """;
            Files.writeString(file,original);
            // The existing raw-file route still returns source values after data fixes, without
            // normalizing timestamps, resource IDs or file order.
            var raw=(Map<?,?>)files.load(ADVANCEMENTS,player).orElseThrow().data();
            require(raw.keySet().iterator().next().equals("minecraft:adventure/adventuring_time")
                    && raw.containsKey(":story/root"),"old/raw route unchanged");
            var normalized=files.loadAdvancements(player).orElseThrow().progress();
            require(normalized.stream().map(SavedAdvancementProgress.Progress::id).toList().equals(List.of(
                    "minecraft:end/elytra","minecraft:story/root","minecraft:adventure/adventuring_time",
                    "minecraft:adventure/use_lodestone","rig:empty")),"stable oldest-first order after migration");
            require(normalized.get(0).obtained().equals(Map.of("elytra",1000L))
                    && normalized.get(1).firstObtained().orElseThrow()==1000L,"one instant through distinct offsets");
            require(normalized.get(0).isDone(List.of(List.of("pickaxe","elytra")))
                    && !normalized.get(0).isDone(List.of(List.of("elytra"),List.of("missing")))
                    && !normalized.get(0).isDone(List.of())
                    && !normalized.get(3).isDone(List.of(List.of("found"))),"requirements override saved done flag");
            require(Files.readString(file).equals(original),"normalizing claims doesn't publish them");
            Files.writeString(file,"{\"DataVersion\":1e10000,\"rig:old\":{}}");
            var fallback=files.loadAdvancements(player).orElseThrow();
            require(fallback.sourceVersion()==null
                    && fallback.fallback()==calcite.world.HistoricalPlayerProgress.Fallback.BAD_VERSION
                    && fallback.progress().getFirst().id().equals("rig:old"),"valid raw claims survive a bad version");

            for (String bad:List.of(
                    "{\"DataVersion\":5141,\"story/root\":{},\":story/root\":{}}",
                    "{\"DataVersion\":5141,\"Uppercase\":{}}",
                    "{\"DataVersion\":5141,\"rig:one\":{},\"rig:two\":{\"done\":\"yes\"}}",
                    "{\"DataVersion\":5141,\"rig:one\":{\"criteria\":{\"x\":null}}}",
                    "null")) {
                Files.writeString(file,bad);
                try { files.loadAdvancements(player); throw new AssertionError("accepted invalid typed progress"); }
                catch(IOException expected) {
                    require(expected.getCause() instanceof IllegalArgumentException,"typed cause retained");
                }
                require(Files.readString(file).equals(bad),"invalid file retained");
            }
        } finally {
            try(var tree=Files.walk(world)) {
                for (Path p:tree.sorted(Comparator.reverseOrder()).toList()) Files.delete(p);
            }
        }
        System.out.println("Saved advancement claims: chronology, raw fallback boundary, and native timestamp rules");
    }

    private static void dates() {
        // Source: Calcite test/advancement_tree.calx smart_dates.
        for (var pair:List.of(
                List.of("2026-04-31 12:00:00 +0000","2026-04-30 12:00:00 +0000"),
                List.of("2026-02-31 12:00:00 +0000","2026-02-28 12:00:00 +0000"),
                List.of("2024-02-30 12:00:00 +0000","2024-02-29 12:00:00 +0000"),
                List.of("2026-12-31 24:00:00 +0100","2027-01-01 00:00:00 +0100"),
                List.of("+0000002026-01-01 00:00:00 +0000","2026-01-01 00:00:00 +0000"),
                List.of("2026-01-01 00:00:00 -0000","2026-01-01 00:00:00 +0000")))
            require(parseObtained(pair.getFirst())==parseObtained(pair.getLast()),"SMART date "+pair.getFirst());
        for (String bad:List.of("12026-01-01 00:00:00 +0000","+2026-01-01 00:00:00 +0000",
                "-2026-01-01 00:00:00 +0000","0000-01-01 00:00:00 +0000","2026-01-32 00:00:00 +0000",
                "2026-01-01 24:00:01 +0000","2026-01-01 24:01:00 +0000","2026-01-01 00:00:00 +1801",
                "2026-01-01 00:00:00 +1830","2026-01-01 00:00:00 +2400","2026-01-01 00:00:00 +0060",
                "2026-01-01 00:00:00 Z","+999999999-01-01 00:00:00 +0000")) {
            try { parseObtained(bad); throw new AssertionError("accepted malformed date: "+bad); }
            catch(IllegalArgumentException expected) {}
        }
        require(parseObtained("1969-12-31 24:00:00 +0000")==0
                && parseObtained("1970-01-01 00:00:00 +1800")==-64800000
                && parseObtained("1970-01-01 00:00:00 -1800")==64800000,"epoch and inclusive offset bounds");
        String far="+12026-01-01 00:00:00 +0000";
        require(formatObtained(parseObtained(far),ZoneOffset.UTC).equals(far),"year with more than four digits");
        ZoneId zone=ZoneId.of("America/New_York");
        require(formatObtained(Instant.parse("2026-01-01T00:00:00Z").toEpochMilli(),zone).endsWith("-0500")
                && formatObtained(Instant.parse("2026-07-01T00:00:00Z").toEpochMilli(),zone).endsWith("-0400"),
                "the offset belongs to the claimed instant, not the current date");
    }

    private static void require(boolean condition,String message) {
        if(!condition)throw new AssertionError(message);
    }
}
