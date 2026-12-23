package calcite.runtime;

import calcite.command.CommandParser;
import calcite.command.StockCommandTree;
import calcite.wire.CommandTreePacket;
import calcite.wire.ConfigurationPackets.ChatVisibility;
import calcite.wire.LoginConfigurationSession.Result;
import calcite.wire.MinecraftProtocol.State;
import calcite.wire.NbtCodec;
import calcite.wire.PacketRegistry;
import calcite.wire.PlayChatPackets;
import calcite.wire.PlayChatPresentation.SystemMessage;
import calcite.wire.PlayJoinBootstrap;
import calcite.wire.ProtocolException;
import calcite.wire.TranslatableText;
import java.io.IOException;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

/** Unsigned help only, projected by the same bounded stock tree the owner sent on join. */
final class PreparedOrdinaryHelp {
    static final int PACKET = PacketRegistry.id(State.PLAY, PacketRegistry.Direction.SERVERBOUND, "chat_command");
    private static final NbtCodec.Tag UNKNOWN_HELP = unknownHelp();

    private final Result admitted;
    private final int permission;
    private final boolean feedback;

    private PreparedOrdinaryHelp(Result admitted, int permission, boolean feedback) {
        this.admitted = Objects.requireNonNull(admitted);
        this.permission = permission;
        this.feedback = feedback;
    }

    static PreparedOrdinaryHelp bind(Result admitted, int entity, PlayJoinBootstrap.EntityEvent permissions,
                                    CommandTreePacket.Tree advertised, boolean feedback) throws IOException {
        int permission = permissions.event() - 24;
        if (permissions.entityId() != entity || permission < 0 || permission > 4 ||
                !Arrays.equals(CommandTreePacket.write(advertised), CommandTreePacket.write(StockCommandTree.player(permission))))
            throw new ProtocolException("ordinary help requires the same advertised stock tree and permission");
        return new PreparedOrdinaryHelp(admitted, permission, feedback);
    }

    boolean matches(Result verified) { return admitted == verified; }

    /** Returns the original disconnect translation for disallowed chat characters, or null. */
    String receive(byte[] packet, Consumer<byte[]> output) throws IOException {
        return receive(packet,admitted.clientInformation().chatVisibility(),output);
    }

    String receive(byte[] packet,ChatVisibility visibility,Consumer<byte[]> output)throws IOException {
        if (!(PlayChatPackets.readInbound(packet) instanceof PlayChatPackets.Command inbound))
            throw new ProtocolException("ordinary help requires an unsigned command packet");
        String command = inbound.command();
        if (command.chars().anyMatch(c -> c < 32 || c == 127 || c == 167))
            return "multiplayer.disconnect.illegal_characters";

        List<String> lines;
        try {
            if (command.equals("help")) lines = StockCommandTree.ordinaryHelp(Math.min(permission,1));
            else if (command.startsWith("help ") && command.length() > 5)
                lines = StockCommandTree.ordinaryHelp(Math.min(permission,1), command.substring(5)).orElse(null);
            else throw new ProtocolException("only ordinary help is supported on the prepared route");
        } catch (CommandParser.UnsupportedArgument unsupported) {
            throw new ProtocolException("unported ordinary help lookup argument", unsupported);
        }

        if (visibility == ChatVisibility.HIDDEN) return null;
        if (lines == null) output.accept(new SystemMessage(UNKNOWN_HELP, false).encode());
        else if (feedback) {
            for (String line : lines) output.accept(new SystemMessage(new NbtCodec.StringTag(line), false).encode());
        }
        return null;
    }

    private static NbtCodec.Tag unknownHelp() {
        // Calcite's command failure wraps the translation in a red empty text with an extra.
        // Preserve the order its NBT HashMap emits for these three fields.
        var fields = new LinkedHashMap<String, NbtCodec.Tag>();
        fields.put("color", new NbtCodec.StringTag("red"));
        fields.put("extra", new NbtCodec.ListTag(10, List.of(new TranslatableText("commands.help.failed").toNbt())));
        fields.put("text", new NbtCodec.StringTag(""));
        return new NbtCodec.CompoundTag(fields);
    }
}
