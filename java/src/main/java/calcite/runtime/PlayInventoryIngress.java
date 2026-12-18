package calcite.runtime;

import calcite.game.InventoryMenu;
import calcite.game.PlayInventoryBinding;
import calcite.game.PlayerInventory;
import calcite.wire.MinecraftProtocol;
import calcite.wire.PacketReader;
import calcite.wire.PacketRegistry;
import calcite.wire.PlayContainerPackets;
import calcite.wire.ProtocolException;
import calcite.wire.TcpFrameCodec;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Function;

/** Optional connection-owned container-zero input and scoped inventory-only packet output. */
public final class PlayInventoryIngress {
    private static final int CONTENT = clientbound("container_set_content");
    private static final int SLOT = clientbound("container_set_slot");
    private static final int CURSOR = clientbound("set_cursor_item");
    private final Thread owner = Thread.currentThread();
    private final InventoryMenu<?> menu;
    private final PlayInventoryBinding<?> binding;
    private Consumer<byte[]> output;
    private int emitted;
    private boolean attached;

    /**
     * Install after owner admission, using the same menu already initialized for the join packet.
     * The supplied sink is valid only in inventory dispatch/broadcast on this same owner;
     * encoding complete stacks stays with the trusted registry owner.
     */
    public <S> PlayInventoryIngress(Function<Consumer<byte[]>, InventoryMenu<S>> install,
                                    PlayContainerPackets.Bounds bounds) {
        InventoryMenu<S> owned = Objects.requireNonNull(Objects.requireNonNull(install).apply(this::emit));
        menu = owned;
        binding = new PlayInventoryBinding<>(owned, bounds);
    }

    private static int clientbound(String name) {
        return PacketRegistry.id(MinecraftProtocol.State.PLAY, PacketRegistry.Direction.CLIENTBOUND, name);
    }

    static boolean supports(int id) {
        return id == PlayContainerPackets.CLICK_ID || id == PlayContainerPackets.CLOSE_ID;
    }

    void receive(int id, byte[] body, Consumer<byte[]> out) throws ProtocolException {
        begin(out);
        try {
            if (id == PlayContainerPackets.CLICK_ID) binding.click(body);
            else if (id == PlayContainerPackets.CLOSE_ID) binding.close(body);
            else throw new IllegalArgumentException("not a container-zero ingress packet");
        } finally { output = null; }
    }

    void broadcast(Consumer<byte[]> out) {
        begin(out);
        try { menu.broadcast(); }
        finally { output = null; }
    }

    void attach() {
        if (Thread.currentThread() != owner || attached) throw new IllegalStateException("inventory route already attached or wrong owner");
        attached = true;
    }

    private void begin(Consumer<byte[]> out) {
        if (Thread.currentThread() != owner || !attached || output != null) throw new IllegalStateException("inventory owner scope");
        if (menu.world().open() != null) throw new IllegalStateException("container-zero route cannot service an open external menu");
        output = Objects.requireNonNull(out);
        emitted = 0;
    }

    private void emit(byte[] body) {
        if (Thread.currentThread() != owner || output == null) throw new IllegalStateException("inventory owner output scope");
        if (body.length == 0 || body.length > TcpFrameCodec.MAX_INFLATED_BYTES || ++emitted > PlayerInventory.MENU_SLOTS + 1)
            throw new IllegalStateException("inventory owner output bounds exceeded");
        try {
            var packet = new PacketReader(body);
            int id = packet.varInt();
            if (id != CURSOR && ((id != CONTENT && id != SLOT) || packet.varInt() != 0))
                throw new IllegalStateException("inventory owner emitted a non-container-zero update");
        } catch (ProtocolException bad) {
            throw new IllegalStateException("invalid inventory owner output", bad);
        }
        output.accept(body.clone());
    }
}
