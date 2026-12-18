package calcite.game;

import calcite.wire.PlayContainerPackets;
import calcite.wire.ProtocolException;
import java.util.Objects;

/** Connects authenticated Play inventory input to the owner; no socket or production routing. */
public final class PlayInventoryBinding<S> {
    private final InventoryMenu<S> menu;
    private final PlayContainerPackets.Bounds bounds;

    public PlayInventoryBinding(InventoryMenu<S> menu, PlayContainerPackets.Bounds bounds) {
        this.menu = Objects.requireNonNull(menu);
        this.bounds = Objects.requireNonNull(bounds);
    }

    public InventoryMenu.Outcome click(byte[] body) throws ProtocolException {
        var incoming = PlayContainerPackets.readHeader(body);
        if (!menu.beginClick()) return InventoryMenu.Outcome.UNREADY;
        return menu.click(incoming.header(), PlayContainerPackets.readPredictions(incoming.payload(), bounds));
    }

    public boolean close(byte[] body) throws ProtocolException {
        return menu.close(PlayContainerPackets.readClose(body));
    }
}
