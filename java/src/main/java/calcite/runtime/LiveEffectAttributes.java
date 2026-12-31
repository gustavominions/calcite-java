package calcite.runtime;

import calcite.game.PlayerEffects;
import calcite.game.PlayerInventory.Equipment;
import calcite.wire.PlayAttributePackets;
import calcite.wire.ScalarItemStacks.Stack;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Attribute modifiers installed by the supported living effect chain. */
final class LiveEffectAttributes {
    private final Map<Integer, LinkedHashMap<String, PlayAttributePackets.Modifier>> modifiers = new LinkedHashMap<>();
    private final Set<Integer> pending = new java.util.LinkedHashSet<>();

    void restore(List<PlayerEffects.Snapshot> effects) {
        for (var effect : effects) effect.kind().modifier().ifPresent(m -> {
            put(m.attribute(), "minecraft:" + m.path(), m.amount() * (effect.now().amplifier() + 1), m.operation());
        });
    }

    void add(int id, String name, double amount, int operation) {
        put(id, name, amount, operation);
        pending.add(id);
    }

    private void put(int id, String name, double amount, int operation) {
        if (id != 3 && id != 5 && id != 22) throw new IllegalArgumentException("unsupported effect attribute");
        var op = switch (operation) {
            case 0 -> PlayAttributePackets.Operation.ADD_VALUE;
            case 1 -> PlayAttributePackets.Operation.ADD_MULTIPLIED_BASE;
            case 2 -> PlayAttributePackets.Operation.ADD_MULTIPLIED_TOTAL;
            default -> throw new IllegalArgumentException("unsupported effect operation");
        };
        modifiers.computeIfAbsent(id, ignored -> new LinkedHashMap<>())
                .put(name, new PlayAttributePackets.Modifier(name, amount, op));
    }

    void remove(int id, String name) {
        var at = modifiers.get(id);
        if (at == null || at.remove(name) == null) return;
        if (at.isEmpty()) modifiers.remove(id);
        pending.add(id);
    }

    boolean takePending(int id) { return pending.remove(id); }
    double apply(int id, double base) {
        var at = modifiers.get(id);
        if (at == null) return base;
        double added = base;
        for (var m : at.values()) if (m.operation() == PlayAttributePackets.Operation.ADD_VALUE) added += m.amount();
        double value = added;
        for (var m : at.values()) if (m.operation() == PlayAttributePackets.Operation.ADD_MULTIPLIED_BASE)
            value += added * m.amount();
        for (var m : at.values()) if (m.operation() == PlayAttributePackets.Operation.ADD_MULTIPLIED_TOTAL)
            value *= 1 + m.amount();
        return value;
    }

    boolean active(int id) { return modifiers.containsKey(id); }
    Set<Integer> activeIds() { return Set.copyOf(modifiers.keySet()); }
    static PlayAttributePackets.Attribute packet(int id, Map<Equipment,Stack> equipment, LiveEffectAttributes effects) {
        String type = switch (id) {
            case 3 -> "minecraft:attack_damage";
            case 5 -> "minecraft:attack_speed";
            case 22 -> "minecraft:max_absorption";
            case 26 -> "minecraft:movement_speed";
            default -> throw new IllegalArgumentException("unsupported effect attribute");
        };
        double base = id == 3 ? 1 : id == 5 ? 4 : id == 26 ? (double).1F : 0;
        return new PlayAttributePackets.Attribute(id, base, effects.wire(id, StockEquipmentSlots.packetModifiers(equipment,type)));
    }
    List<PlayAttributePackets.Modifier> wire(int id, List<PlayAttributePackets.Modifier> equipment) {
        var all = new LinkedHashMap<String, PlayAttributePackets.Modifier>();
        for (var m : equipment) all.putIfAbsent(m.id(), m);
        var at = modifiers.get(id);
        if (at != null) at.forEach(all::putIfAbsent);
        return new ArrayList<>(all.values());
    }
}
