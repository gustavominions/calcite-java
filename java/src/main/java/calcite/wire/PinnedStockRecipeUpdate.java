package calcite.wire;

import java.util.Objects;

/** Explicit complete vanilla UpdateRecipes snapshot; never supplies recipe-book state. */
public final class PinnedStockRecipeUpdate {
    private static final String BODY_HASH = "034b7790dd1b0bcc16e37262db728fd58f442540eeae3983f2a6af8d8ea70a19";

    private final PlayRecipePackets.Update update;
    private final byte[] body;

    private PinnedStockRecipeUpdate(PlayRecipePackets.Update update, byte[] body) {
        this.update = update;
        this.body = body;
    }

    /** Both inputs must have been loaded and checked against the exact stock exports. */
    public static PinnedStockRecipeUpdate compose(PinnedStockRecipeProperties properties, PinnedStockStonecutter stonecutter)
            throws ProtocolException {
        var update = new PlayRecipePackets.Update(Objects.requireNonNull(properties).itemSets(),
                Objects.requireNonNull(stonecutter).wireEntries());
        byte[] body = PlayRecipePackets.writeUpdate(update);
        if (!BODY_HASH.equals(PinnedVanillaRegistrySnapshot.sha256(body)))
            throw new ProtocolException("stock UpdateRecipes packet SHA-256 mismatch");
        return new PinnedStockRecipeUpdate(update, body);
    }

    public PlayRecipePackets.Update update() { return update; }
    /** Includes the packet ID but not transport framing. */
    public byte[] body() { return body.clone(); }
}
