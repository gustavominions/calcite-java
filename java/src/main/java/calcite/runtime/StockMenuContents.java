package calcite.runtime;

import calcite.wire.ProtocolException;
import calcite.wire.ScalarItemStacks.Stack;
import java.io.IOException;

/** Top slots only. The open-window owner, never its backing, owns the cursor and player slots. */
abstract class StockMenuContents {
    abstract int size();
    abstract Stack slot(int n);
    abstract void set(int n,Stack stack);
    abstract byte[] open(int id)throws ProtocolException;
    abstract boolean sameOwner();
    abstract boolean stillSaved();
    abstract boolean readable();
    abstract void refresh()throws ProtocolException;
    abstract void closed(boolean spectator);
    abstract void save()throws IOException;
    abstract boolean mayPlace(Stack stack);
    boolean takes(int slot){return true;}
    boolean puts(int slot,Stack stack){return mayPlace(stack);}
}
