package calcite.wire;

import java.util.List;
import calcite.wire.ScalarItemStacks.Stack;

/** The temporary physical-slot projection for open_book, without any menu or inventory edit. */
public final class PlayBookPresentation {
    private static final ScalarItemStacks ITEMS=ScalarItemStacks.builtin();
    private static final PlayContainerPackets.StackCodec<Stack> STACKS=ITEMS.stockMapCodec();
    private static final int SET=PlayStockInventoryReturns.UPDATE;
    private static final int OPEN=PacketRegistry.id(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,"open_book");
    private final byte[] stack;

    public PlayBookPresentation(Stack book)throws ProtocolException {
        if(book==null||!ITEMS.item(book.item()).key().equals("minecraft:written_book")
                ||!(ITEMS.effective(book,ScalarItemStacks.Component.WRITTEN_BOOK) instanceof ScalarItemStacks.WrittenBook))
            throw new ProtocolException("expected written book content");
        var w=new PacketWriter();STACKS.write(w,book);stack=w.toByteArray();
    }

    public int size(){return stack.length;}

    public List<byte[]> packets(int selected,Stack original)throws ProtocolException {
        if(selected<0||selected>8)throw new ProtocolException("selected slot outside hotbar");
        var restore=new PacketWriter().varInt(SET).varInt(selected);
        STACKS.write(restore,original);
        return List.of(new PacketWriter().varInt(SET).varInt(selected).raw(stack).toByteArray(),
                new PacketWriter().varInt(OPEN).varInt(0).toByteArray(),restore.toByteArray());
    }
}
