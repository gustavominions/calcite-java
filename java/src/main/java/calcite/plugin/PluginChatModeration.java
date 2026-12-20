package calcite.plugin;

import calcite.wire.AuthenticatedPlayChat;
import calcite.wire.NbtCodec;
import calcite.wire.PlayChatPackets;
import calcite.runtime.PlaySignedChatAudience;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import static calcite.wire.NbtCodec.*;

/** Bridges the Java SPI to signed chat without exposing a writable signed message. */
public final class PluginChatModeration {
    private PluginChatModeration() {}

    public static Optional<PlaySignedChatAudience.Moderation> moderate(PluginHost plugins,
            AuthenticatedPlayChat.MessageAccepted message) throws IOException {
        UUID sender = message.profile().id();
        byte[] player = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
                .putLong(sender.getMostSignificantBits()).putLong(sender.getLeastSignificantBits()).array();
        byte[] filter = NbtCodec.writeNetwork(new CompoundTag(Map.of("type", new IntTag(0))));
        byte[] excluded = NbtCodec.writeNetwork(new ListTag(8, java.util.List.of()));
        var event = plugins.dispatch(new PluginEvent("player_chat", PluginEvent.Scope.REGION, true,
                Map.of("player", player, "message", message.content().getBytes(StandardCharsets.UTF_8),
                        "filter_mask", filter, "excluded_recipients", excluded),
                Set.of("filter_mask", "excluded_recipients")));
        if (event.cancelled()) return Optional.empty();
        var fields = event.fields();
        PlayChatPackets.Mask mask = new PlayChatPackets.Pass();
        var recipients = new LinkedHashSet<UUID>();
        try {
            var tag = NbtCodec.readNetwork(fields.get("filter_mask"));
            if (tag instanceof CompoundTag compound && compound.children().get("type") instanceof IntTag type) {
                if (type.value() == 1) mask = new PlayChatPackets.FullyFiltered();
                else if (type.value() == 2 && compound.children().get("mask") instanceof LongArrayTag bits)
                    mask = new PlayChatPackets.Partial(BitSet.valueOf(bits.value()).toByteArray());
            }
        } catch (IOException | IllegalArgumentException malformed) {
            // Invalid SPI edits leave the original filter in place.
        }
        try {
            var tag = NbtCodec.readNetwork(fields.get("excluded_recipients"));
            if (tag instanceof ListTag list && list.elements().size() <= 4096) {
                for (var value : list.elements()) {
                    if (!(value instanceof StringTag text)) continue;
                    try {
                        UUID id = UUID.fromString(text.value());
                        if (id.toString().equals(text.value())) recipients.add(id);
                    } catch (IllegalArgumentException malformed) { /* Ignore an invalid recipient. */ }
                }
            }
        } catch (IOException | IllegalArgumentException malformed) {
            // An invalid list excludes nobody.
        }
        return Optional.of(new PlaySignedChatAudience.Moderation(mask, !(mask instanceof PlayChatPackets.Pass),
                Set.copyOf(recipients)));
    }
}
