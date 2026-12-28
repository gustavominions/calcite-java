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
    public interface HeldOwner extends java.util.function.BooleanSupplier {
        Lease hold(LocalStockMenu exact,Close close)throws IOException;
        default boolean synchronous(){return false;}
        default boolean admit(LocalStockMenu exact){return true;}
        default boolean replaces(LocalStockMenu prior){return false;}
        default Optional<LocalStockMenu> replacement(LocalStockMenu exact){return Optional.empty();}
    }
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
    private final boolean memoryOwned;
    private final Thread memoryThread;private Thread claimedOwner;
    private Lease retirement;
    private volatile List<Stack> image;
    private volatile boolean used,closed;
    private boolean shutdownSealed,shutdownReported;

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
        this(player,entry,title,slots,put,take,Objects.requireNonNull(store),observer,ownerLive,false);
    }
    /** Explicit trusted game owner: guest top data lives in this window's own memory, as in
     * Calx. No user-supplied Store runs between an item transfer and its top publication. */
    public static LocalStockMenu memoryOwned(UUID player,long entry,String title,List<Stack> slots,long put,long take,
                                             Observer observer,HeldOwner ownerLive)throws ProtocolException {
        if(!ownerLive.synchronous())throw new IllegalArgumentException("memory menu requires its synchronous owner");
        return new LocalStockMenu(player,entry,title,slots,put,take,null,observer,ownerLive,true);
    }
    private LocalStockMenu(UUID player,long entry,String title,List<Stack> slots,long put,long take,Store store,
                           Observer observer,java.util.function.BooleanSupplier ownerLive,boolean memoryOwned)throws ProtocolException {
        this.ownerLive=Objects.requireNonNull(ownerLive);
        this.observer=Objects.requireNonNull(observer);
        this.player=Objects.requireNonNull(player);this.entry=entry;this.store=store;this.memoryOwned=memoryOwned;this.memoryThread=memoryOwned?Thread.currentThread():null;
        if(entry<=0||title==null||title.length()>256)throw new IllegalArgumentException("invalid local menu receipt or title");
        this.title=title;
        var initial=copy(slots);int size=initial.size();
        if(size==3){if(!memoryOwned||(put|take)!=0)throw new IllegalArgumentException("anvil is a read-only guest button view");}
        else if(size!=5&&(size<9||size>54||size%9!=0))throw new IllegalArgumentException("only hopper and generic rows");
        if((put>>>size)!=0||(take>>>size)!=0)throw new IllegalArgumentException("invalid interactive masks");
        validate(initial);
        kind=size==3?9:size==5?16:size/9-1;this.put=put;this.take=take;image=initial;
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
        if(!onMemoryOwner()||!sameOwner()||expected!=revision||pending!=null||slots.size()!=size())return false;
        if(newTitle!=null){
            if(size()<9||newTitle.length()>256)return false;
            PlayContainerPackets.writeOpenScreen(new PlayContainerPackets.OpenScreen(1,kind,
                    new PlayContainerPackets.LiteralTitle(newTitle)));
        }
        var next=copy(slots);validate(next);pending=new Change(expected,next,newTitle,false);return true;
    }
    public synchronized boolean close(long expected){
        if(!onMemoryOwner()||!sameOwner()||expected!=revision||pending!=null)return false;
        pending=new Change(expected,List.of(),null,true);return true;
    }
    public synchronized boolean canChange(long expected){return onMemoryOwner()&&sameOwner()&&expected==revision&&pending==null;}
    /** Only the already admitted owner can withdraw its exact unapplied batch. */
    public synchronized void cancelQueued(long expected){if(onMemoryOwner()&&pending!=null&&pending.revision()==expected)pending=null;}
    boolean synchronous(){return ownerLive instanceof HeldOwner held&&held.synchronous();}
    boolean replaces(LocalStockMenu prior){return memoryOwned&&prior.memoryOwned&&onMemoryOwner()&&prior.onMemoryOwner()
            &&ownerLive instanceof HeldOwner held&&held.replaces(prior);}
    Optional<LocalStockMenu> replacement(){return memoryOwned&&onMemoryOwner()&&ownerLive instanceof HeldOwner held?
            held.replacement(this):Optional.empty();}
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
        if(!onMemoryOwner()||used||closed||!ownerLive.getAsBoolean()||!player.equals(id)||entry!=incarnation)return false;
        // No new guest authority: only the receipt of the already loaded SPI instance can
        // hold this real window until its own owner closes it before retiring that instance.
        if(memoryOwned&&ownerLive instanceof HeldOwner held&&!held.admit(this))return false;
        if(interactive())try{
            if(ownerLive instanceof calcite.plugin.PluginHost.LocalOwnerReceipt receipt){var lease=receipt.holdMenu(this,close);retirement=lease::close;}
            else if(ownerLive instanceof HeldOwner receipt)retirement=receipt.hold(this,close::close);
        }catch(IOException refused){return false;}
        claimedOwner=Thread.currentThread();used=true;return true;
    }
    boolean publish(List<Stack> replacement){
        if(!onMemoryOwner())return false;var next=copy(replacement);var before=image;
        if(before.equals(next))return true;
        try{if(!memoryOwned&&!store.replace(before,next))return false;}
        catch(IOException refused){return false;}
        image=next;return true;
    }
    private boolean onMemoryOwner(){return !memoryOwned||memoryThread==Thread.currentThread();}
    /** Stop retires guest tracking, not the physical held cursor. Only the exact
     * admitted memory owner can seal it, while its final snapshot is still live.
     * A sealed window cannot accept more guest or player edits. */
    public synchronized boolean sealForShutdown(HeldOwner exact){
        if(ownerLive!=exact||!memoryOwned||!onMemoryOwner()||claimedOwner!=Thread.currentThread()
                ||!used||closed||shutdownSealed||!interactive()||!ownerLive.getAsBoolean())return false;
        shutdownSealed=true;pending=null;
        event(Phase.CLOSED,List.of(),null,null,false);
        shutdownReported=true;return true;
    }
    boolean canShutdownDropTop(){return memoryOwned&&onMemoryOwner()&&claimedOwner==Thread.currentThread()
            &&shutdownSealed&&shutdownReported&&!closed;}
    boolean canDropTop(){return memoryOwned&&onMemoryOwner()&&claimedOwner==Thread.currentThread()&&sameOwner();}
    /** Pure, exact one-slot withdrawal receipt. Arbitrary local stores cannot acquire one. */
    static final class PreparedTopDrop {
        private final LocalStockMenu menu;private final List<Stack> before,after;private final long revision;private final Stack removed;
        private PreparedTopDrop(LocalStockMenu menu,List<Stack> before,List<Stack> after,long revision,Stack removed){
            this.menu=menu;this.before=before;this.after=after;this.revision=revision;this.removed=removed;
        }
        boolean current(Stack exact){return menu.canDropTop()&&menu.image==before&&menu.revision==revision&&menu.pending==null&&removed.equals(exact);}
        // Only the same physical-item owner calls this after both receipts have passed. No store or guest callback.
        void publish(){menu.image=after;}
    }
    PreparedTopDrop prepareTopDrop(int slot,Stack removed,List<Stack> replacement){
        if(!canDropTop()||pending!=null||slot<0||slot>=size()||!takes(slot)||removed==null||removed.count()<=0)return null;
        var before=image;if(replacement.size()!=before.size())return null;var here=before.get(slot);
        if(here==null||here.item()!=removed.item()||!here.patch().equals(removed.patch())||removed.count()>here.count())return null;
        int left=here.count()-removed.count();Stack remainder=left==0?null:new Stack(here.item(),left,here.patch());
        for(int i=0;i<before.size();i++)if(!Objects.equals(replacement.get(i),i==slot?remainder:before.get(i)))return null;
        return new PreparedTopDrop(this,before,copy(replacement),revision,removed);
    }
    int size(){return image.size();}
    Stack slot(int i){return image.get(i);}
    boolean takes(int n){return ((take>>>n)&1)!=0;}
    boolean puts(int n,Stack s){return ((put>>>n)&1)!=0;}
    boolean mayPlace(Stack s){return false;} // never ignore the per-slot mask
    void set(int n,Stack s){throw new IllegalStateException("local menu writes require a staged click");}
    byte[] open(int id)throws ProtocolException{return PlayContainerPackets.writeOpenScreen(
            new PlayContainerPackets.OpenScreen(id,kind,new PlayContainerPackets.LiteralTitle(title)));}
    boolean sameOwner(){return used&&!closed&&!shutdownSealed&&ownerLive.getAsBoolean();}
    boolean stillSaved(){return true;}
    boolean readable(){return sameOwner();}
    void refresh(){}
    void closed(boolean spectator){closed(spectator,false);}
    void closed(boolean spectator,boolean playerPresent){
        Lease retired;
        synchronized(this){if(closed)return;closed=true;pending=null;retired=retirement;retirement=null;}
        if(retired!=null)retired.release();
        if(!shutdownReported)event(Phase.CLOSED,List.of(),null,null,playerPresent);
    }
    void save(){} // publish() accepted the top before any player mutation
}
