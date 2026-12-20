package calcite.wire;

/** Serverbound selection of a button in an open container. */
public final class PlayContainerButtonPackets {
    public static final int ID = PacketRegistry.id(MinecraftProtocol.State.PLAY,
            PacketRegistry.Direction.SERVERBOUND, "container_button_click");
    private PlayContainerButtonPackets() {}

    public record Click(int container, int button) {}

    public static Click read(byte[] body) throws ProtocolException {
        var reader = PlayPacketSupport.expect(body, ID);
        var click = new Click(reader.varInt(), reader.varInt());
        reader.finish();
        return click;
    }

    public static byte[] write(Click click) {
        return new PacketWriter().varInt(ID).varInt(click.container()).varInt(click.button()).toByteArray();
    }
}
