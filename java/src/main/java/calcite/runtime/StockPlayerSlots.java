package calcite.runtime;

import calcite.game.PlayerInventory;
import calcite.wire.NbtCodec.*;
import calcite.wire.ProtocolException;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.Component;
import calcite.wire.ScalarItemStacks.NumberValue;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.StockItemData;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.EnumMap;
import java.util.Set;

/** Current-version player inventory and equipment persistence. */
public final class StockPlayerSlots {
    private static final ScalarItemStacks REGISTRY = ScalarItemStacks.builtin();
    private static final Set<String> SLOT_KEYS = Set.of("Slot", "id", "count", "components");
    private StockPlayerSlots() {}

    /** Unsupported or invalid rows fail the whole restore rather than dropping unfamiliar saved items. */
    public static PlayerInventory<Stack> restore(CompoundTag player) throws ProtocolException {
        var data = player.children();
        var worn = new EnumMap<PlayerInventory.Equipment,Stack>(PlayerInventory.Equipment.class);
        Tag equipment = data.get("equipment");
        if (equipment != null) {
            if (!(equipment instanceof CompoundTag slots)) throw new ProtocolException("invalid saved equipment");
            for (var entry : slots.children().entrySet()) {
                PlayerInventory.Equipment kind = null;
                for (var candidate : PlayerInventory.Equipment.values())
                    if (candidate.saveKey().equals(entry.getKey())) kind = candidate;
                if (kind == null || !(entry.getValue() instanceof CompoundTag item))
                    throw new ProtocolException("unsupported saved equipment slot");
                var decoded = StockItemData.fromSavedPlay(item);
                if (decoded.status() != StockItemData.Read.DecodedStatus.OK || decoded.stack() == null)
                    throw new ProtocolException("unsupported saved equipment item");
                ordinary(decoded.stack());
                worn.put(kind, decoded.stack());
            }
        }
        var items = new ArrayList<PlayerInventory.Slotted<Stack>>();
        if (data.containsKey("Inventory")) {
            if (!(data.get("Inventory") instanceof ListTag list) || list.elements().size() > PlayerInventory.SLOTS) {
                throw new ProtocolException("unsupported saved player inventory shape");
            }
            boolean[] seen = new boolean[PlayerInventory.SLOTS];
            for (Tag row : list.elements()) {
                if (!(row instanceof CompoundTag item) || !(item.children().get("Slot") instanceof ByteTag raw)) {
                    throw new ProtocolException("stock saved inventory requires a slotted item");
                }
                if (!SLOT_KEYS.containsAll(item.children().keySet())) throw new ProtocolException("unknown saved stock slot field");
                int slot = Byte.toUnsignedInt(raw.value());
                if (slot >= seen.length || seen[slot]) throw new ProtocolException("unsupported or duplicate ordinary inventory slot");
                seen[slot] = true;
                var decoded = StockItemData.fromSavedPlay(item);
                if (decoded.status() != StockItemData.Read.DecodedStatus.OK || decoded.stack() == null) {
                    throw new ProtocolException("unsupported item in saved ordinary inventory");
                }
                ordinary(decoded.stack());
                items.add(new PlayerInventory.Slotted<>(slot, decoded.stack()));
            }
        }
        return PlayerInventory.restore(items, worn);
    }

    /** Replace ordinary inventory only; do not change pose or unrelated saved fields. */
    public static CompoundTag write(CompoundTag prior, PlayerInventory<Stack> inventory, int selected) throws ProtocolException {
        if (selected < 0 || selected >= PlayerInventory.HOTBAR_SLOTS) throw new ProtocolException("invalid selected inventory slot");
        restore(prior); // Never replace persisted out-of-scope data.
        var snapshot = inventory.snapshot(selected);
        for (int n = 0; n <= 4; n++) {
            if (inventory.menuSlot(n) != null) throw new ProtocolException("stock ordinary inventory requires a closed crafting grid");
        }
        var records = new ArrayList<Tag>(snapshot.items().size());
        for (var item : snapshot.items()) {
            ordinary(item.stack());
            var saved = StockItemData.toSavedPlay(item.stack());
            if (saved == null) throw new ProtocolException("saved ordinary stack cannot be empty");
            var fields = new HashMap<String, Tag>(16);
            fields.putAll(saved.children());
            fields.put("Slot", new ByteTag((byte) item.slot()));
            records.add(new CompoundTag(fields));
        }
        var result = new LinkedHashMap<>(prior.children());
        result.put("Inventory", new ListTag(records.isEmpty() ? 0 : 10, records));
        if (!snapshot.writeEquipment()) result.remove("equipment");
        else {
            var equipment = new LinkedHashMap<String,Tag>();
            for (var entry : snapshot.equipment().entrySet()) {
                ordinary(entry.getValue());
                equipment.put(entry.getKey().saveKey(), StockItemData.toSavedPlay(entry.getValue()));
            }
            result.put("equipment", new CompoundTag(equipment));
        }
        return new CompoundTag(result);
    }

    static void ordinary(Stack stack) throws ProtocolException {
        for (var change : stack.patch()) {
            if (change.component() == Component.BUNDLE_CONTENTS || change.component() == Component.CONTAINER
                    || change.component() == Component.PROFILE) {
                throw new ProtocolException("stock ordinary saved slots do not own containers or display profiles");
            }
        }
        var maximum = REGISTRY.effective(stack, Component.MAX_STACK_SIZE);
        int allowed = maximum instanceof NumberValue n ? n.value() : 1;
        if (stack.count() > allowed || allowed > 1 && REGISTRY.effective(stack, Component.MAX_DAMAGE) != null) {
            throw new ProtocolException("saved ordinary stock stack outside authoritative item bounds");
        }
    }
}
