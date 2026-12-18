package calcite.world;

import calcite.game.PlayerInventory.Equipment;
import calcite.game.PlayerInventory.Slotted;
import calcite.runtime.PlayerSaveFiles;
import calcite.runtime.SavedPlayerPosition;
import calcite.runtime.StockPlayerEquipment;
import calcite.runtime.StockPlayerSlots;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.wire.ProtocolException;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

public final class StockSavedEquipmentTest {
    public static void main(String[] args) throws Exception {
        var official = load("native");
        var original = load("calcite");
        equal(7, official.size(), "all native snapshots");
        equal(official.keySet(), original.keySet(), "same reference scenarios");
        var hex = HexFormat.of();
        for (var entry : official.entrySet()) {
            var row = entry.getValue();
            var gear = StockPlayerEquipment.read((CompoundTag) SnbtInspection.parse(row[1], true));
            var expected = original.get(entry.getKey());
            var encoded = hex.formatHex(NbtCodec.writeNetwork(StockPlayerEquipment.project(gear)));
            equal(row[2], encoded, row[0] + " exact official NBT");
            equal(expected[1], encoded, row[0] + " exact original Calcite NBT");
            String held = gear.held() == null ? "minecraft:air" : StockItemData.name(gear.held().item());
            equal(row[3], held, row[0] + " native logical held item");
            equal(expected[2], held, row[0] + " original selected slot");
        }

        var dormant = raw(official, "independent-mainhand-row");
        var before = StockPlayerEquipment.read(dormant);
        equal(StockItemData.name(before.held().item()), "minecraft:diamond_sword", "selected ordinary stack authority");
        equal(StockItemData.name(before.persistedEquipment().get(Equipment.MAINHAND).item()), "minecraft:carrot",
                "keep dormant mainhand backing row without moving it into the hotbar");
        equal(StockItemData.name(before.persistedEquipment().get(Equipment.OFFHAND).item()), "minecraft:shield", "offhand retained");
        rejects(() -> StockPlayerSlots.restore(dormant), "old ordinary TCP route still cannot open real equipment");

        var unknown = new CompoundTag(Map.of("equipment", new CompoundTag(Map.of("guest", new CompoundTag(Map.of())))));
        rejects(() -> StockPlayerEquipment.read(unknown), "unknown persisted equipment must not be silently erased");
        rejects(() -> StockPlayerEquipment.write(unknown, before), "unsupported original save must not be overwritten");
        rejects(() -> StockPlayerEquipment.read(new CompoundTag(Map.of("SelectedItemSlot", new IntTag(9)))),
                "only existing hotbar positions are accepted");
        var duplicated = new ArrayList<Slotted<calcite.wire.ScalarItemStacks.Stack>>(before.ordinary());
        duplicated.add(before.ordinary().getFirst());
        rejects(() -> StockPlayerEquipment.project(new StockPlayerEquipment.Snapshot(duplicated, before.persistedEquipment(), 8)),
                "no silent duplicate slot replacement in the bounded write path");
        files(dormant, before);
        System.out.println("Stock equipment persistence: seven exact vanilla/Calcite save projections, logical mainhand isolation and GZIP save/reopen.");
    }

    private static void files(CompoundTag source, StockPlayerEquipment.Snapshot before) throws Exception {
        var path = Files.createTempDirectory("calcite-detached-stock-equipment");
        try {
            var storage = new PlayerSaveFiles(path, Clock.systemUTC());
            var player = new UUID(314, 159);
            var unrelated = new LinkedHashMap<>(source.children());
            unrelated.put("FixtureOwner", new StringTag("unchanged"));
            unrelated.put("XpTotal", new IntTag(31));
            unrelated.put("EnderItems", new ListTag(0, java.util.List.of()));
            var original = PlayerSaveFiles.withPose(new CompoundTag(unrelated), "minecraft:overworld",
                    new SavedPlayerPosition.Position(0.5, 64, 0.5), new SavedPlayerPosition.Rotation(5, 0));
            storage.save(player, original);
            var changed = new StockPlayerEquipment.Snapshot(before.ordinary(), before.persistedEquipment(), 0);
            storage.save(player, StockPlayerEquipment.write(storage.load(player).orElseThrow().data(), changed));
            var saved = new PlayerSaveFiles(path, Clock.systemUTC()).load(player).orElseThrow().data();
            var read = StockPlayerEquipment.read(saved);
            equal(read.selected(), 0, "selected physical slot update saved");
            equal(read.held(), null, "an empty selected slot doesn't use the stale mainhand row");
            equal(read.persistedEquipment(), before.persistedEquipment(), "retained original equipment");
            equal(read.ordinary(), before.ordinary(), "retained original ordinary stacks");
            for (String k : java.util.List.of("FixtureOwner", "XpTotal", "EnderItems", "Pos", "Rotation", "Dimension", "DataVersion")) {
                equal(saved.children().get(k), original.children().get(k), "preserve unrelated " + k);
            }
        } finally {
            try (var all = Files.walk(path)) {
                for (var file : all.sorted(Comparator.reverseOrder()).toList()) Files.delete(file);
            }
        }
    }

    private static CompoundTag raw(Map<String, String[]> nativeRows, String id) {
        return (CompoundTag) SnbtInspection.parse(nativeRows.get(id)[1], true);
    }

    private static Map<String, String[]> load(String source) throws Exception {
        String resource = "/calcite/world/stock-saved-equipment-" + source + "-26.4.1.tsv";
        var input = StockSavedEquipmentTest.class.getResourceAsStream(resource);
        var values = new LinkedHashMap<String, String[]>();
        try (var r = new BufferedReader(new InputStreamReader(Objects.requireNonNull(input), StandardCharsets.UTF_8))) {
            for (String line; (line = r.readLine()) != null;) {
                if (line.startsWith("#") || line.isBlank()) continue;
                var row = line.split("\t", -1);
                equal(source.equals("native") ? 4 : 3, row.length, "reference shape");
                if (values.putIfAbsent(row[0], row) != null) throw new AssertionError("duplicate scenario " + row[0]);
            }
        }
        return values;
    }

    @FunctionalInterface private interface Probe { void run() throws Exception; }
    private static void rejects(Probe run, String why) throws Exception {
        try { run.run(); } catch (ProtocolException expected) { return; }
        throw new AssertionError(why);
    }
    private static void equal(Object expected, Object actual, String why) {
        if (!Objects.equals(expected, actual)) throw new AssertionError(why + ": expected " + expected + ", got " + actual);
    }
}
