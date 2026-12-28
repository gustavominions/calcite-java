package calcite.runtime;

import calcite.wire.PlayContainerPackets;
import calcite.wire.ProtocolException;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.StockItemData;
import java.io.IOException;
import java.util.*;

/**
 * One tracked view offered by a trusted local AfterTick extension to one admitted peer entry.
 * This is not a guest ABI or a physical chest. The top slots belong to the extension, not
 * the player: edits must be accepted by its store before the live cursor or inventory moves.
 */
public final class LocalStockMenu extends StockMenuContents {
    @FunctionalInterface public interface Store {
        /** Compare and replace the plugin-owned top atomically. On false or IOException the
         * implementation must leave its prior image intact. No calls back into the server. */
        boolean replace(List<Stack> expected,List<Stack> replacement)throws IOException;
    }
    private final UUID player;
    private final long entry;
    private final int kind;
    private final long put,take;
    private final String title;
    private final Store store;
    private volatile List<Stack> image;
    private volatile boolean used,closed;

    public LocalStockMenu(UUID player,long entry,String title,List<Stack> slots,long put,long take,Store store)
            throws ProtocolException {
        this.player=Objects.requireNonNull(player);this.entry=entry;this.store=Objects.requireNonNull(store);
        if(entry<=0||title==null||title.length()>256)throw new IllegalArgumentException("invalid local menu receipt or title");
        this.title=title;
        var initial=copy(slots);int size=initial.size();
        if(size!=5&&(size<9||size>54||size%9!=0))throw new IllegalArgumentException("only hopper and generic rows");
        if((put>>>size)!=0||(take>>>size)!=0||(put|take)==0)throw new IllegalArgumentException("invalid interactive masks");
        for(var s:initial)if(s!=null){
            if(s.count()<=0||s.count()>99||StockItemData.encodingError(s)!=null)
                throw new IllegalArgumentException("invalid local menu stack");
            StockItemData.toSavedPlay(s);
        }
        kind=size==5?16:size/9-1;this.put=put;this.take=take;image=initial;
    }
    private static List<Stack> copy(List<Stack> v){return Collections.unmodifiableList(new ArrayList<>(v));}
    public List<Stack> snapshot(){return image;}
    public boolean isClosed(){return closed;}
    synchronized boolean claim(UUID id,long incarnation) {
        if(used||!player.equals(id)||entry!=incarnation)return false;
        used=true;return true;
    }
    boolean publish(List<Stack> replacement){
        var next=copy(replacement);var before=image;
        if(before.equals(next))return true;
        try{if(!store.replace(before,next))return false;}
        catch(IOException refused){return false;}
        image=next;return true;
    }
    int size(){return image.size();}
    Stack slot(int i){return image.get(i);}
    boolean takes(int n){return ((take>>>n)&1)!=0;}
    boolean puts(int n,Stack s){return ((put>>>n)&1)!=0;}
    boolean mayPlace(Stack s){return false;} // never ignore the per-slot mask
    void set(int n,Stack s){throw new IllegalStateException("local menu writes require a staged click");}
    byte[] open(int id)throws ProtocolException{return PlayContainerPackets.writeOpenScreen(
            new PlayContainerPackets.OpenScreen(id,kind,new PlayContainerPackets.LiteralTitle(title)));}
    boolean sameOwner(){return used&&!closed;}
    boolean stillSaved(){return true;}
    boolean readable(){return sameOwner();}
    void refresh(){}
    void closed(boolean spectator){closed=true;}
    void save(){} // publish() accepted the top before any player mutation
}
