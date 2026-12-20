package calcite.runtime;

import calcite.wire.NbtCodec.*;
import calcite.world.VanillaWorldRegistries;
import java.util.Map;
import java.util.OptionalInt;

/** Reads and updates the charge property of a live respawn anchor. */
final class PlayerAnchorUse {
    private static final VanillaWorldRegistries REGISTRY = VanillaWorldRegistries.v26_4_1();
    private PlayerAnchorUse() {}

    static OptionalInt charges(int state) {
        var text = REGISTRY.commandText(state);
        if (!text.startsWith("minecraft:respawn_anchor[")) return OptionalInt.empty();
        int start = text.indexOf("charges=") + 8;
        if (start < 8 || start >= text.length()) return OptionalInt.empty();
        int value = Character.digit(text.charAt(start), 10);
        return value >= 0 && value <= 4 ? OptionalInt.of(value) : OptionalInt.empty();
    }

    static int withCharges(int charges) {
        if (charges < 0 || charges > 4) throw new IllegalArgumentException("invalid anchor charge");
        var charge = new StringTag(Integer.toString(charges));
        var properties = new CompoundTag(Map.of("charges", charge));
        return REGISTRY.blockStates().decode(new CompoundTag(Map.of(
                "id", new StringTag("minecraft:respawn_anchor"), "properties", properties)));
    }
}
