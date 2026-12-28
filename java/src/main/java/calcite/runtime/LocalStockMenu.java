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
    /** Existing owner-confined retirement binding shared by the trusted SPI and guest adapter. */
    @FunctionalInterface public interface Close {boolean close()throws IOException;}
    @FunctionalInterface public interface Lease {void release();}
    public interface HeldOwner extends java.util.function.BooleanSupplier {Lease hold(LocalStockMenu exact,Close close)throws IOException;default boolean synchronous(){return false;}}
    public enum Phase { OPENED, CLICK, CLOSED, REJECTED }
    /** The callback receives the committed read-only view, not a live inventory handle. */
    public record Event(Phase phase,long revision,List<Stack> top,List<Stack> visible,Stack carried,
                        PlayContainerPackets.Header click,boolean playerPresent) {}
    @FunctionalInterface public interface Observer { void receive(Event event); }
    record Change(long revision,List<Stack> slots,String title,boolean close) {}
    private final Observer observer;
    private long revision;
    private Change pending;
    private final UUID player;
    private final long entry;
    private final int kind;
    private final long put,take;
    private volatile String title;
    private final java.util.function.BooleanSupplier ownerLive;
    private final Store store;
    private Lease retirement;
    private volatile List<Stack> image;
    private volatile boolean used,closed;

    public LocalStockMenu(UUID player,long entry,String title,List<Stack> slots,long put,long take,Store store)
            throws ProtocolException {
        this(player,entry,title,slots,put,take,store,event->{});
    }
    public LocalStockMenu(UUID player,long entry,String title,List<Stack> slots,long put,long take,Store store,
                         Observer observer)throws ProtocolException {
        this(player,entry,title,slots,put,take,store,observer,()->true);
    }
    public LocalStockMenu(UUID player,long entry,String title,List<Stack> slots,long put,long take,Store store,
                         Observer observer,java.util.function.BooleanSupplier ownerLive)throws ProtocolException {
        this.ownerLive=Objects.requireNonNull(ownerLive);
        this.observer=Objects.requireNonNull(observer);
        this.player=Objects.requireNonNull(player);this.entry=entry;this.store=Objects.requireNonNull(store);
        if(entry<=0||title==null||title.length()>256)throw new IllegalArgumentException("invalid local menu receipt or title");
        this.title=title;
        var initial=copy(slots);int size=initial.size();
        if(size!=5&&(size<9||size>54||size%9!=0))throw new IllegalArgumentException("only hopper and generic rows");
        if((put>>>size)!=0||(take>>>size)!=0)throw new IllegalArgumentException("invalid interactive masks");
        validate(initial);
        kind=size==5?16:size/9-1;this.put=put;this.take=take;image=initial;
    }
    private static void validate(List<Stack> initial)throws ProtocolException {
        for(var s:initial)if(s!=null){
            if(s.count()<=0||s.count()>99||StockItemData.encodingError(s)!=null)
                throw new IllegalArgumentException("invalid local menu stack");
            StockItemData.toSavedPlay(s);
        }
    }
    private static List<Stack> copy(List<Stack> v){return Collections.unmodifiableList(new ArrayList<>(v));}
    public List<Stack> snapshot(){return image;}
    public boolean isClosed(){return closed;}
    public synchronized long revision(){return revision;}
    /** Queue one complete edit against the exact observed revision; stale or conflicting writes
     * are refused before they can change the current view. Only the owner tick applies it. */
    public synchronized boolean edit(long expected,List<Stack> slots)throws ProtocolException{
        return edit(expected,slots,null);
    }
    /** Generic row titles and complete slot replacements share the same view revision and commit. */
    public synchronized boolean edit(long expected,List<Stack> slots,String newTitle)throws ProtocolException{
        if(!sameOwner()||expected!=revision||pending!=null||slots.size()!=size())return false;
        if(newTitle!=null){
            if(size()==5||newTitle.length()>256)return false;
            PlayContainerPackets.writeOpenScreen(new PlayContainerPackets.OpenScreen(1,kind,
                    new PlayContainerPackets.LiteralTitle(newTitle)));
        }
        var next=copy(slots);validate(next);pending=new Change(expected,next,newTitle,false);return true;
    }
    public synchronized boolean close(long expected){
        if(!sameOwner()||expected!=revision||pending!=null)return false;
        pending=new Change(expected,List.of(),null,true);return true;
    }
    public synchronized boolean canChange(long expected){return sameOwner()&&expected==revision&&pending==null;}
    /** Only the already admitted owner can withdraw its exact unapplied batch. */
    public synchronized void cancelQueued(long expected){if(pending!=null&&pending.revision()==expected)pending=null;}
    boolean synchronous(){return ownerLive instanceof HeldOwner held&&held.synchronous();}
    synchronized Change takeChange(){
        var next=pending;pending=null;return next!=null&&sameOwner()&&next.revision()==revision?next:null;
    }
    private void event(Phase phase,List<Stack> visible,Stack carried,PlayContainerPackets.Header click,boolean playerPresent){
        if(!ownerLive.getAsBoolean())return;
        try{observer.receive(new Event(phase,revision(),snapshot(),copy(visible),carried,click,playerPresent));}
        catch(RuntimeException fault){System.getLogger(LocalStockMenu.class.getName()).log(System.Logger.Level.WARNING,"local menu observer failed",fault);}
    }
    void opened(){event(Phase.OPENED,List.of(),null,null,true);}
    void clicked(List<Stack> visible,Stack carried,PlayContainerPackets.Header click){
        synchronized(this){revision++;}event(Phase.CLICK,visible,carried,click,true);
    }
    synchronized boolean edited(String nextTitle){
        revision++;
        if(nextTitle==null||title.equals(nextTitle))return false;
        title=nextTitle;return true;
    }
    void rejected(){rejectBeforeOpen(false);}
    public void rejectBeforeOpen(boolean playerPresent){if(!used&&!closed){closed=true;event(Phase.REJECTED,List.of(),null,null,playerPresent);}}

    boolean interactive(){return (put|take)!=0;}
    synchronized boolean claim(UUID id,long incarnation,calcite.plugin.PluginHost.LocalMenuClose close) {
        if(used||closed||!ownerLive.getAsBoolean()||!player.equals(id)||entry!=incarnation)return false;
        // No new guest authority: only the receipt of the already loaded SPI instance can
        // hold this real window until its own owner closes it before retiring that instance.
        if(interactive())try{
            if(ownerLive instanceof calcite.plugin.PluginHost.LocalOwnerReceipt receipt){var lease=receipt.holdMenu(this,close);retirement=lease::close;}
            else if(ownerLive instanceof HeldOwner receipt)retirement=receipt.hold(this,close::close);
        }catch(IOException refused){return false;}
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
    boolean sameOwner(){return used&&!closed&&ownerLive.getAsBoolean();}
    boolean stillSaved(){return true;}
    boolean readable(){return sameOwner();}
    void refresh(){}
    void closed(boolean spectator){closed(spectator,false);}
    void closed(boolean spectator,boolean playerPresent){
        Lease retired;
        synchronized(this){if(closed)return;closed=true;pending=null;retired=retirement;retirement=null;}
        if(retired!=null)retired.release();
        event(Phase.CLOSED,List.of(),null,null,playerPresent);
    }
    void save(){} // publish() accepted the top before any player mutation
}
