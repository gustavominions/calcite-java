package calcite.runtime;

import calcite.game.PlayerInventory;
import calcite.game.PlayerInventory.Equipment;
import calcite.game.PlayerInventory.Slotted;
import calcite.wire.NbtCodec.*;
import calcite.wire.ProtocolException;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.StockItemData;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Detached current-version equipment and selected hotbar save data. Performs no equip action. */
public final class StockPlayerEquipment {
    private static final Set<String> ITEM_KEYS = Set.of("id", "count", "components");
    private StockPlayerEquipment() {}

    public record Snapshot(List<Slotted<Stack>> ordinary, Map<Equipment, Stack> persistedEquipment, int selected) {
        public Snapshot {
            ordinary = List.copyOf(ordinary);
            persistedEquipment = Map.copyOf(persistedEquipment);
        }
        /** MAINHAND is the selected ordinary stack, not a stale backing equipment row. */
        public Stack held() {
            return ordinary.stream().filter(e -> e.slot() == selected).findFirst().map(Slotted::stack).orElse(null);
        }
    }

    public static Snapshot read(CompoundTag player) throws ProtocolException {
        var fields = player.children();
        int selected = 0;
        if (fields.containsKey("SelectedItemSlot")) {
            if (!(fields.get("SelectedItemSlot") instanceof IntTag slot)) throw new ProtocolException("invalid selected stock slot type");
            selected = slot.value();
        }
        checkSelected(selected);
        var worn = new EnumMap<Equipment, Stack>(Equipment.class);
        if (fields.containsKey("equipment")) {
            if (!(fields.get("equipment") instanceof CompoundTag raw)) throw new ProtocolException("invalid stock equipment shape");
            for (var entry : raw.children().entrySet()) {
                var gear = named(entry.getKey());
                if (!(entry.getValue() instanceof CompoundTag tag) || !ITEM_KEYS.containsAll(tag.children().keySet())) {
                    throw new ProtocolException("unsupported stock equipment row");
                }
                var decoded = StockItemData.fromSaved(tag);
                if (decoded.status() != StockItemData.Read.DecodedStatus.OK || decoded.stack() == null) {
                    throw new ProtocolException("unsupported persisted stock equipment item");
                }
                StockPlayerSlots.ordinary(decoded.stack());
                worn.put(gear, decoded.stack());
            }
        }
        var untouched = new LinkedHashMap<>(fields);
        untouched.remove("equipment");
        var normal = StockPlayerSlots.restore(new CompoundTag(untouched));
        return new Snapshot(normal.snapshot(selected).items(), worn, selected);
    }

    /** Canonical projection of only Inventory, SelectedItemSlot and the optional equipment compound. */
    public static CompoundTag project(Snapshot snapshot) throws ProtocolException {
        checkSelected(snapshot.selected());
        var seen = new HashSet<Integer>();
        for (var e : snapshot.ordinary()) {
            if (e.slot() < 0 || e.slot() >= PlayerInventory.SLOTS || !seen.add(e.slot())) {
                throw new ProtocolException("unsupported or duplicate ordinary slot in stock equipment snapshot");
            }
            StockPlayerSlots.ordinary(e.stack());
        }
        var ordinary = PlayerInventory.restore(snapshot.ordinary(), Map.<Equipment, Stack>of());
        var saved = StockPlayerSlots.write(new CompoundTag(Map.of()), ordinary, snapshot.selected());
        var result = new HashMap<String, Tag>(16);
        result.put("Inventory", saved.children().get("Inventory"));
        result.put("SelectedItemSlot", new IntTag(snapshot.selected()));
        var worn = new HashMap<String, Tag>(16);
        for (var e : snapshot.persistedEquipment().entrySet()) {
            StockPlayerSlots.ordinary(e.getValue());
            var item = StockItemData.toSaved(e.getValue());
            if (item == null) throw new ProtocolException("persisted equipment may not contain an empty item");
            worn.put(e.getKey().saveKey(), item);
        }
        // PlayerEquipment.isEmpty also observes the selected stack, while its CODEC stores the backing map.
        if (!worn.isEmpty() || snapshot.held() != null) result.put("equipment", new CompoundTag(worn));
        return new CompoundTag(result);
    }

    /** Merge edited, detached stock fields without erasing unrelated player data. */
    public static CompoundTag write(CompoundTag prior, Snapshot changed) throws ProtocolException {
        read(prior); // fail closed when prior equipment is outside this optional stock projection
        var result = new LinkedHashMap<>(prior.children());
        result.remove("equipment");
        result.putAll(project(changed).children());
        return new CompoundTag(result);
    }

    private static void checkSelected(int slot) throws ProtocolException {
        if (slot < 0 || slot >= PlayerInventory.HOTBAR_SLOTS) throw new ProtocolException("stock selected slot outside hotbar");
    }

    private static Equipment named(String key) throws ProtocolException {
        for (Equipment slot : Equipment.values()) if (slot.saveKey().equals(key)) return slot;
        throw new ProtocolException("unknown persisted equipment slot");
    }
}
