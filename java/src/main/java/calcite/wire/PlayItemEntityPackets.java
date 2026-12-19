package calcite.wire;

import calcite.wire.ScalarItemStacks.Stack;

/** Item entity's synchronized ItemStack field in protocol 779. */
public final class PlayItemEntityPackets {
    private PlayItemEntityPackets() {}
    public static byte[] metadata(int entity, Stack stack) throws ProtocolException {
        int packet = PacketRegistry.id(MinecraftProtocol.State.PLAY, PacketRegistry.Direction.CLIENTBOUND, "set_entity_data");
        var writer = new PacketWriter().varInt(packet).varInt(entity).u8(8).varInt(7);
        ScalarItemStacks.builtin().stockMapCodec().write(writer, stack);
        return writer.u8(255).toByteArray();
    }
}
