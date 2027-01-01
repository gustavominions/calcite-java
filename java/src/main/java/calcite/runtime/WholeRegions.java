package calcite.runtime;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/** CAL-1578: the server holds its live state on one thread while the sending layout still changes. */
public final class WholeRegions<C> implements TickLoop.Phases {
    public interface Work<C> {
        boolean packets(C live,long now) throws IOException;
        void global(C live,long now) throws IOException;
        void world(C live,long now) throws IOException;
        RegionScheduler.Placement barrier(C live) throws IOException;
        default void published(C live,RegionLayout.Snapshot placement) {}
        /** Stationary layouts still complete barriers; detached work weighing
         * observes the accepted world cut here, not only a roster change. */
        default void completedLayout(C live,RegionLayout.Snapshot placement) {}
        default void finish(C live,long now) throws IOException {}
    }

    public record View(RegionLayout.Snapshot layout,List<RegionLayout.Player> players,List<RegionLayout.Ticket> tickets) {
        public View {
            players=List.copyOf(players);
            tickets=List.copyOf(tickets);
        }
        public RegionLayout.Ownership ownership(){return RegionLayout.ALL;}
    }

    private final C live;
    private final Work<C> work;
    private final TickStallSnapshots stalls;
    private final java.util.function.LongSupplier nanoTime;
    private final long[] phaseNanos;
    private final RegionLayout layout=new RegionLayout();
    private volatile View view=new View(layout.snapshot(),List.of(),List.of());
    private enum Phase { IDLE, GLOBAL, WORLD, BARRIER, FINISH, BUSY, FAILED }
    private Phase phase=Phase.IDLE;
    private Thread owner;

    public WholeRegions(C live,Work<C> work) {
        this(live,work,null,System::nanoTime);
    }

    WholeRegions(C live,Work<C> work,TickStallSnapshots stalls,java.util.function.LongSupplier nanoTime) {
        this.live=Objects.requireNonNull(live);
        this.work=Objects.requireNonNull(work);
        this.stalls=stalls;
        this.nanoTime=Objects.requireNonNull(nanoTime);
        this.phaseNanos=stalls==null?null:new long[TickStallSnapshots.PHASES];
    }

    /** Published placement from the last completed barrier; live state is only loaned to phases. */
    public View view(){return view;}
    @FunctionalInterface private interface IoAction<T> { T run() throws IOException; }
    private static <T> T unchecked(IoAction<T> action){
        try{return action.run();}catch(IOException failure){throw new UncheckedIOException(failure);}
    }
    /**
     * All callbacks borrow the same live state on the first tick's owner thread. A failed
     * callback may have changed that state, so the scheduler cannot safely resume it.
     */
    private <T> T step(Phase expected,Phase next,String name,IoAction<T> action)throws IOException{
        synchronized(this){
            if((owner!=null&&owner!=Thread.currentThread())||phase!=expected)
                throw new IllegalStateException("whole-owner phase "+phase+" cannot enter "+expected);
            if(owner==null)owner=Thread.currentThread();
            phase=Phase.BUSY;
        }
        boolean completed=false,accepted=false;
        // D2616's decision belongs to the layout from the previous barrier, not
        // the new layout produced later this tick. This host still runs one owner.
        var profile=TickPhaseEvent.start(name,expected==Phase.WORLD?view.layout().splitEligibleDimensions():-1);
        long started=stalls==null?0:nanoTime.getAsLong();
        try{
            T result=action.run();
            completed=true;
            if(profile!=null)accepted=!(result instanceof Boolean value)||value;
            return result;
        }finally{
            synchronized(this){phase=completed?next:Phase.FAILED;}
            if(profile!=null)profile.complete(accepted);
            if(stalls!=null)phaseNanos[expected.ordinal()]=nanoTime.getAsLong()-started;
        }
    }
    private boolean runPackets(long now)throws IOException{
        boolean accepted=step(Phase.IDLE,Phase.GLOBAL,"packets",()->work.packets(live,now));
        if(!accepted)synchronized(this){phase=Phase.IDLE;}
        return accepted;
    }
    private void runGlobal(long now)throws IOException{
        step(Phase.GLOBAL,Phase.WORLD,"global",()->{work.global(live,now);return null;});
    }
    private void runWorld(long now)throws IOException{
        step(Phase.WORLD,Phase.BARRIER,"world",()->{work.world(live,now);return null;});
    }
    private void runBarrier()throws IOException{
        step(Phase.BARRIER,Phase.FINISH,"barrier",()->{publish(work.barrier(live));work.completedLayout(live,view.layout());return null;});
    }
    private void runFinish(long now)throws IOException{
        step(Phase.FINISH,Phase.IDLE,"finish",()->{work.finish(live,now);return null;});
    }
    /** Execute one accepted whole-owner turn, preserving checked storage failures for the host. */
    public boolean tick(long now) throws IOException {
        long started=stalls==null?0:nanoTime.getAsLong();
        if(!runPackets(now))return false;
        runGlobal(now);
        runWorld(now);
        runBarrier();
        runFinish(now);
        if(stalls!=null)stalls.accepted(started,nanoTime.getAsLong()-started,phaseNanos);
        return true;
    }
    @Override public boolean packets(long now){return unchecked(()->runPackets(now));}
    @Override public void global(long now){unchecked(()->{runGlobal(now);return null;});}
    @Override public void world(long now){unchecked(()->{runWorld(now);return null;});}
    @Override public void barrier(){
        unchecked(()->{runBarrier();return null;});
    }
    private void publish(RegionScheduler.Placement placement){
        var players=placement.players().stream().sorted(Comparator.comparingInt(RegionLayout.Player::id)).toList();
        for(int i=1;i<players.size();i++)
            if(players.get(i-1).id()==players.get(i).id())
                throw new IllegalArgumentException("duplicate region player "+players.get(i).id());
        var tickets=RegionLayout.normalize(placement.tickets());
        var before=view;
        if(before.players().equals(players)&&before.tickets().equals(tickets))return;
        layout.update(players,tickets);
        var snapshot=layout.snapshot();
        // A published placement must assign each player and ticket to exactly its
        // region. Validate the complete snapshot before making it visible.
        int playerCount=0,ticketCount=0;
        for(var region:snapshot.regions()){
            if(region.players().size()!=region.slots().size())
                throw new IllegalStateException("region player slots do not match");
            for(int player:region.players()){
                if(snapshot.regionOfPlayer(player)!=region.id())
                    throw new IllegalStateException("region player ownership does not match");
                playerCount++;
            }
            for(var ticket:region.tickets()){
                if(ticket.dim()!=region.dim()||snapshot.regionOfTicket(ticket.dim(),ticket.x(),ticket.z())!=region.id())
                    throw new IllegalStateException("region ticket ownership does not match");
                ticketCount++;
            }
        }
        if(playerCount!=players.size()||ticketCount!=tickets.size())
            throw new IllegalStateException("region placement was not fully assigned");
        work.published(live,snapshot);
        view=new View(snapshot,players,tickets);
    }
    @Override public void finish(long now){unchecked(()->{runFinish(now);return null;});}
}
