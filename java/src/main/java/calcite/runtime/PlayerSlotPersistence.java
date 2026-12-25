package calcite.runtime;

import calcite.game.PlayerInventory;
import calcite.wire.NbtCodec.*;
import calcite.wire.ProtocolException;
import java.util.*;

/** Current-version saved inventory layout, shared by the stock owner and explicitly
 * selected named persistence codecs. Stack representation/validation stays with
 * each registry, while strict non-destructive slot/equipment checks stay here. */
final class PlayerSlotPersistence {
    private static final Set<String> SLOT_KEYS = Set.of("Slot", "id", "count", "components");
    private PlayerSlotPersistence() {}
    interface Codec<T> {
        T read(CompoundTag saved,String unsupported)throws ProtocolException;
        CompoundTag write(T stack)throws ProtocolException;
    }

    /** Unsupported or invalid rows fail the whole restore rather than dropping unfamiliar saved items. */
    static <T> PlayerInventory<T> restore(CompoundTag player,Codec<T> codec) throws ProtocolException {
        var data = player.children();
        var worn = new EnumMap<PlayerInventory.Equipment,T>(PlayerInventory.Equipment.class);
        Tag equipment = data.get("equipment");
        if (equipment != null) {
            if (!(equipment instanceof CompoundTag slots)) throw new ProtocolException("invalid saved equipment");
            for (var entry : slots.children().entrySet()) {
                PlayerInventory.Equipment kind = null;
                for (var candidate : PlayerInventory.Equipment.values())
                    if (candidate.saveKey().equals(entry.getKey())) kind = candidate;
                if (kind == null || !(entry.getValue() instanceof CompoundTag item))
                    throw new ProtocolException("unsupported saved equipment slot");
                worn.put(kind,codec.read(item,"unsupported saved equipment item"));
            }
        }
        var items = new ArrayList<PlayerInventory.Slotted<T>>();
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
                items.add(new PlayerInventory.Slotted<>(slot,codec.read(item,"unsupported item in saved ordinary inventory")));
            }
        }
        return PlayerInventory.restore(items, worn);
    }

    /** Replace ordinary inventory only; do not change pose or unrelated saved fields. */
    static <T> CompoundTag write(CompoundTag prior, PlayerInventory<T> inventory, int selected,Codec<T> codec) throws ProtocolException {
        if (selected < 0 || selected >= PlayerInventory.HOTBAR_SLOTS) throw new ProtocolException("invalid selected inventory slot");
        restore(prior,codec); // Never replace persisted out-of-scope data.
        var snapshot = inventory.snapshot(selected);
        for (int n = 0; n <= 4; n++) {
            if (inventory.menuSlot(n) != null) throw new ProtocolException("stock ordinary inventory requires a closed crafting grid");
        }
        var records = new ArrayList<Tag>(snapshot.items().size());
        for (var item : snapshot.items()) {
            var saved = codec.write(item.stack());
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
                equipment.put(entry.getKey().saveKey(),codec.write(entry.getValue()));
            }
            result.put("equipment", new CompoundTag(equipment));
        }
        return new CompoundTag(result);
    }

}
