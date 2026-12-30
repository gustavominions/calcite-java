package calcite.runtime;

import calcite.game.InventoryMenu;
import calcite.game.PlayInventoryBinding;
import calcite.game.PlayerInventory;
import calcite.wire.MinecraftProtocol;
import calcite.wire.PacketReader;
import calcite.wire.PacketRegistry;
import calcite.wire.PlayContainerPackets;
import calcite.wire.PlayStockInventoryReturns;
import calcite.wire.ProtocolException;
import calcite.wire.TcpFrameCodec;
import java.util.Objects;
import java.util.ArrayList;
import java.util.function.Consumer;
import java.util.function.Function;

/** Optional connection-owned container-zero input and scoped inventory-only packet output. */
public final class PlayInventoryIngress {
    private static final int CONTENT = clientbound("container_set_content");
    private static final int SLOT = clientbound("container_set_slot");
    private static final int CURSOR = clientbound("set_cursor_item");
    private static final int PLACED = clientbound("set_player_inventory");
    private final Thread owner = Thread.currentThread();
    private final InventoryMenu<?> menu;
    private final PlayInventoryBinding<?> binding;
    private final boolean stockCloseOutputs;
    private Consumer<byte[]> output;
    private boolean closeDispatch,gridDispatch;
    private int emitted,advancementEmitted;
    private static final int RECIPE_ADD=clientbound("recipe_book_add"),EXPERIENCE=clientbound("set_experience");
    private boolean attached;

    /**
     * Install after owner admission, using the same menu already initialized for the join packet.
     * The supplied sink is valid only in inventory dispatch/broadcast on this same owner;
     * encoding complete stacks stays with the trusted registry owner.
     */
    public <S> PlayInventoryIngress(Function<Consumer<byte[]>, InventoryMenu<S>> install,
                                    PlayContainerPackets.Bounds bounds) {
        this(install, bounds, false);
    }

    /** Explicit trusted owner opt-in; physical stock returns are confined to close dispatch. */
    public <S> PlayInventoryIngress(Function<Consumer<byte[]>, InventoryMenu<S>> install,
                                    PlayContainerPackets.Bounds bounds, boolean stockCloseOutputs) {
        this.stockCloseOutputs = stockCloseOutputs;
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
            else if (id == PlayContainerPackets.CLOSE_ID) {
                closeDispatch = true;
                binding.close(body);
            } else throw new IllegalArgumentException("not a container-zero ingress packet");
        } finally {
            closeDispatch = false;
            output = null;
        }
    }

    void creative(byte[] body,Consumer<byte[]> out,calcite.game.CreativeInventory<calcite.wire.ScalarItemStacks.Stack> creative)
            throws ProtocolException {
        begin(out);
        try{creative.receive(body);}
        finally{output=null;}
    }

    void broadcast(Consumer<byte[]> out) {
        begin(out);
        try { menu.broadcast(); }
        finally { output = null; }
    }

    void commandGridChanged(Consumer<byte[]> out) {
        begin(out);
        gridDispatch=true;
        try { menu.commandGridChanged(); }
        finally { gridDispatch=false;output=null; }
    }

    void cancelledClick(Consumer<byte[]> out){
        begin(out);
        try{menu.cancelledClick();}finally{output=null;}
    }

    void repair(Consumer<byte[]> out) {
        begin(out);
        try { menu.sendAll(); }
        finally { output=null; }
    }

    /** Clean-path menu close and full repair from the same menu, not its stale bootstrap packet. */
    byte[] cleanRegistryContent() throws ProtocolException {
        return cleanFullContent("registry resume",true);
    }

    byte[] cleanRealmContent() throws ProtocolException {
        return cleanFullContent("realm transfer",false);
    }

    private byte[] cleanFullContent(String boundary,boolean close) throws ProtocolException {
        var packets = new ArrayList<byte[]>();
        begin(packets::add);
        try {
            if (menu.world().carried() != null) throw new ProtocolException(boundary+" requires a clean inventory cursor");
            for (int slot = 0; slot <= 4; slot++)
                if (menu.world().slot(slot) != null) throw new ProtocolException(boundary+" requires an empty crafting grid");
            if(close)binding.close(PlayContainerPackets.writeClose(0));
            menu.sendAll();
            if (packets.size() != 1 || new PacketReader(packets.getFirst()).varInt() != CONTENT)
                throw new IllegalStateException(boundary+" requires one full content packet");
            return packets.getFirst();
        } finally { output = null; }
    }

    void attach() {
        if (Thread.currentThread() != owner || attached) throw new IllegalStateException("inventory route already attached or wrong owner");
        attached = true;
    }

    private void begin(Consumer<byte[]> out) {
        if (Thread.currentThread() != owner || !attached || output != null) throw new IllegalStateException("inventory owner scope");
        if (menu.world().open() != null) throw new IllegalStateException("container-zero route cannot service an open external menu");
        output = Objects.requireNonNull(out);
        emitted = 0;advancementEmitted=0;
    }

    /** Only verified player slot listeners may attach their own existing
     * stock recipe/experience reward packets to this same ordered sink. */
    void emitAdvancement(byte[] body){
        if(Thread.currentThread()!=owner||output==null||body.length==0||body.length>TcpFrameCodec.MAX_INFLATED_BYTES||
                ++advancementEmitted>2048)throw new IllegalStateException("inventory advancement output scope");
        try{
            int id=new PacketReader(body).varInt();
            if(id!=RECIPE_ADD&&id!=EXPERIENCE)throw new IllegalStateException("unsupported inventory advancement output");
        }catch(ProtocolException invalid){throw new IllegalStateException("invalid inventory advancement output",invalid);}
        output.accept(body.clone());
    }

    private void emit(byte[] body) {
        if (Thread.currentThread() != owner || output == null) throw new IllegalStateException("inventory owner output scope");
        if (body.length == 0 || body.length > TcpFrameCodec.MAX_INFLATED_BYTES || ++emitted > PlayerInventory.MENU_SLOTS + (gridDispatch ? 2 : 1))
            throw new IllegalStateException("inventory owner output bounds exceeded");
        try {
            var packet = new PacketReader(body);
            int id = packet.varInt();
            if (id == PLACED) {
                if (!stockCloseOutputs || !closeDispatch) throw new IllegalStateException("physical inventory output requires the explicit close scope");
                PlayStockInventoryReturns.read(body);
            } else if (id != CURSOR && ((id != CONTENT && id != SLOT) || packet.varInt() != 0)) {
                throw new IllegalStateException("inventory owner emitted a non-container-zero update");
            }
        } catch (ProtocolException bad) {
            throw new IllegalStateException("invalid inventory owner output", bad);
        }
        output.accept(body.clone());
    }
}
