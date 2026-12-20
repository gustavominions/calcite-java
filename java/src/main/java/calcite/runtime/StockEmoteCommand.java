package calcite.runtime;

import calcite.wire.NbtCodec.StringTag;
import calcite.wire.NbtCodec.Tag;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.PlayChatPackets;
import java.io.IOException;
import java.util.Objects;
import java.util.Optional;

/** Unsigned stock /me presentation. The owner resolves message selectors and selects recipients. */
public final class StockEmoteCommand {
    private StockEmoteCommand() {}

    @FunctionalInterface
    public interface MessageResolver {
        /** Resolve the message as the authorized command source, including any selectors. */
        Tag resolve(String message, int permission) throws IOException;
    }

    /**
     * Produce the disguised chat packet for an unsigned action. The caller must deliver it only
     * to eligible chat recipients and handle signed commands through the signed chat path.
     */
    public static Optional<byte[]> execute(String command, int permission,
            PreparedCohortService.Player source, PinnedVanillaRegistrySnapshot registries,
            MessageResolver resolver) throws IOException {
        Objects.requireNonNull(command);
        Objects.requireNonNull(source);
        Objects.requireNonNull(registries);
        Objects.requireNonNull(resolver);
        if (permission < 0 || permission > 4) throw new IllegalArgumentException("invalid operator level");
        if (!command.startsWith("me ") || command.length() == 3) return Optional.empty();
        int type = registries.networkId("minecraft:chat_type", "minecraft:emote_command").orElseThrow(
                () -> new IllegalStateException("missing stock emote chat type"));
        Tag content = Objects.requireNonNull(resolver.resolve(command.substring(3), permission));
        var bound = new PlayChatPackets.ChatType(type, new StringTag(source.name()), Optional.empty());
        return Optional.of(PlayChatPackets.writeDisguised(new PlayChatPackets.Disguised(content, bound)));
    }
}
