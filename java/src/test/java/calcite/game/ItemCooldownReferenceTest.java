package calcite.game;

import calcite.wire.PacketReader;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;

public final class ItemCooldownReferenceTest {
    public static void main(String[] args) throws Exception {
        var resource = Objects.requireNonNull(ItemCooldownReferenceTest.class.getResourceAsStream(
                "/calcite/game/item-cooldown-native-26.4.1.tsv"));
        ItemCooldowns cooldowns = new ItemCooldowns();
        int rows = 0;
        try (var reader = new BufferedReader(new InputStreamReader(resource, StandardCharsets.UTF_8))) {
            for (String line; (line = reader.readLine()) != null; ) {
                var f = line.split("\t", -1);
                String context = "native row " + (++rows) + ": " + line;
                switch (f[0]) {
                    case "add" -> cooldowns.add(f[1], Integer.parseInt(f[2]));
                    case "remove" -> cooldowns.remove(f[1]);
                    case "tick" -> equal(f[1], "[" + String.join(",", cooldowns.tick()) + "]", context);
                    case "sample" -> {
                        float fraction = cooldowns.left(f[1]);
                        equal(f[2], Float.isNaN(fraction) ? "nan" : Integer.toUnsignedString(Float.floatToRawIntBits(fraction)), context);
                        equal(f[3], Boolean.toString(cooldowns.isOnCooldown(f[1])), context);
                    }
                    case "restore" -> {
                        var reference = snapshot(f[1]);
                        equal(reference, cooldowns.snapshot(), context);
                        cooldowns = ItemCooldowns.restore(reference);
                        equal(reference, cooldowns.snapshot(), context);
                    }
                    case "clock" -> cooldowns = ItemCooldowns.restore(new ItemCooldowns.Snapshot(
                            Integer.parseInt(f[1]), 16, List.of()));
                    case "seconds" -> equal(Integer.parseInt(f[2]), ItemCooldowns.fromSeconds(Float.parseFloat(f[1])), context);
                    default -> throw new AssertionError(context);
                }
            }
        }
        equal(48, rows, "native fixture row count");
        System.out.println("Item cooldowns: " + rows + " native operations, exact expiry order and resumed state");
    }

    private static ItemCooldowns.Snapshot snapshot(String hex) throws Exception {
        var reader = new PacketReader(HexFormat.of().parseHex(hex));
        int ticks = reader.i32(), capacity = reader.i32(), count = reader.count(65_536);
        var entries = new ArrayList<ItemCooldowns.Cooldown>(count);
        for (int i = 0; i < count; i++) {
            entries.add(new ItemCooldowns.Cooldown(reader.string(32_767), reader.i32(), reader.i32()));
        }
        reader.finish();
        return new ItemCooldowns.Snapshot(ticks, capacity, entries);
    }

    private static void equal(Object expected, Object actual, String context) {
        if (!Objects.equals(expected, actual)) throw new AssertionError(context + " expected " + expected + ", got " + actual);
    }
}
