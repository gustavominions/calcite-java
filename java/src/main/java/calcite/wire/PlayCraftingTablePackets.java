package calcite.wire;

import java.io.IOException;
import java.util.Map;

/** The pinned crafting menu screen, with its translatable vanilla title. */
public final class PlayCraftingTablePackets {
    private static final int OPEN = PacketRegistry.id(MinecraftProtocol.State.PLAY,
            PacketRegistry.Direction.CLIENTBOUND, "open_screen");
    // minecraft:crafting in the pinned menu registry.
    private static final int CRAFTING = 13;
    private PlayCraftingTablePackets() {}

    public static byte[] open(int container) throws ProtocolException {
        if (container < 1 || container > 100) throw new ProtocolException("invalid crafting container id");
        try {
            var title = new NbtCodec.CompoundTag(Map.of("translate", new NbtCodec.StringTag("container.crafting")));
            return new PacketWriter().varInt(OPEN).varInt(container).varInt(CRAFTING)
                    .raw(NbtCodec.writeNetwork(title)).toByteArray();
        } catch (IOException failure) { throw new ProtocolException("crafting title encoding failed", failure); }
    }
}
