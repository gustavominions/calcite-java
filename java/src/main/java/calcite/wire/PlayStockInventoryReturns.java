package calcite.wire;

import calcite.wire.ScalarItemStacks.Stack;
import java.util.Objects;
import static calcite.wire.PacketRegistry.Direction.CLIENTBOUND;
import static calcite.wire.PlayPacketSupport.*;

/** Clientbound stock set_player_inventory projection for physical slots 0 through 35, not a click command. */
public final class PlayStockInventoryReturns {
    public static final int UPDATE = id(CLIENTBOUND, "set_player_inventory");
    private static final PlayContainerPackets.StackCodec<Stack> STACKS = ScalarItemStacks.builtin().stockLiteralCodec();
    private PlayStockInventoryReturns() {}
    public record Placed(int physicalSlot, Stack stack) {
        public Placed { Objects.requireNonNull(stack); }
    }
    public static Placed read(byte[] body) throws ProtocolException {
        var r = expect(body, UPDATE);
        int slot = physical(r.varInt());
        Stack stack = STACKS.read(r);
        if (stack == null) throw new ProtocolException("ordinary cursor return cannot produce an empty stack");
        r.finish();
        return new Placed(slot, stack);
    }
    public static byte[] write(Placed placed) throws ProtocolException {
        if (placed.stack().item() == 0) throw new ProtocolException("ordinary cursor return cannot produce air");
        var w = new PacketWriter().varInt(UPDATE).varInt(physical(placed.physicalSlot()));
        STACKS.write(w, placed.stack());
        return finish(w);
    }
    /** Physical armor and offhand slots omitted by an open container, including clears. */
    public static byte[] equipment(int slot,Stack stack)throws ProtocolException{
        if(slot<36||slot>40)throw new ProtocolException("not an equipment index");
        var w=new PacketWriter().varInt(UPDATE).varInt(slot);
        ScalarItemStacks.builtin().stockMapCodec().write(w,stack);
        return finish(w);
    }
    private static int physical(int slot) throws ProtocolException {
        if (slot < 0 || slot >= 36) throw new ProtocolException("stock return outside ordinary player inventory");
        return slot;
    }
}
