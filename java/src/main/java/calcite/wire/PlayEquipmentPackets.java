package calcite.wire;

import calcite.game.PlayerInventory.Equipment;
import calcite.wire.ScalarItemStacks.Stack;
import java.util.List;
import java.util.Objects;

/** Clientbound equipment updates in the pinned EquipmentSlot order. */
public final class PlayEquipmentPackets {
    private static final int ID = PacketRegistry.id(MinecraftProtocol.State.PLAY, PacketRegistry.Direction.CLIENTBOUND, "set_equipment");
    private PlayEquipmentPackets() {}
    public record Slot(Equipment kind, Stack stack) {
        public Slot { Objects.requireNonNull(kind); }
    }
    public static byte[] write(int entity, List<Slot> slots) throws ProtocolException {
        if (entity < 0 || slots.isEmpty() || slots.size() > Equipment.values().length)
            throw new ProtocolException("invalid equipment update");
        var out = new PacketWriter().varInt(ID).varInt(entity);
        var seen = java.util.EnumSet.noneOf(Equipment.class);
        for (int i = 0; i < slots.size(); i++) {
            var slot = slots.get(i);
            if (!seen.add(slot.kind())) throw new ProtocolException("duplicate equipment slot");
            out.u8(slot.kind().ordinal() | (i + 1 < slots.size() ? 128 : 0));
            ScalarItemStacks.builtin().stockMapCodec().write(out, slot.stack());
        }
        return out.toByteArray();
    }
}
