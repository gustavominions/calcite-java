package calcite.runtime;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Four-phase region executor (server/regions.calx). Workers never receive another actor's
 * mutable state. The host owns entity state, migration and saves. Notes are delivered only at the
 * barrier; escalations are ordered by input sequence and sender id. Worker callbacks must finish
 * without waiting for another worker. Use close outside callbacks, after the owning loop stops.
 */
public final class RegionScheduler<M> implements AutoCloseable {
    public record Mail<M>(long from,M note) {}
    public record Escalation<M>(long sequence,long from,M note) {}
    public record Placement(Collection<RegionLayout.Player> players, Collection<RegionLayout.Ticket> tickets) {
        public Placement { players=List.copyOf(players); tickets=List.copyOf(tickets); }
        public static Placement empty() {return new Placement(List.of(),List.of());}
    }
    private record Delivery<M>(long to,M note) {}
    /** All access to this context must be inside its actor's packet/world callback. */
    public static final class Turn<M> {
        private final long actor;
        private final RegionLayout.Snapshot layout;
        private final Deque<Mail<M>> inbox;
        private final ArrayList<Delivery<M>> outbox=new ArrayList<>();
        private final ArrayList<Escalation<M>> escalated=new ArrayList<>();
        private Thread activeThread;
        private Turn(long actor,RegionLayout.Snapshot layout,List<Mail<M>> inbox) {
            this.actor=actor;this.layout=layout;this.inbox=new ArrayDeque<>(inbox);
        }
        public long actor(){return actor;}
        public RegionLayout.Snapshot layout(){return layout;}
        /** Copy of the unread notes. Taking a snapshot does not consume them. */
        public List<Mail<M>> inbox(){return List.copyOf(inbox);}
        public Optional<Mail<M>> nextMail(){
            requireActive();
            return Optional.ofNullable(inbox.pollFirst());
        }
        void requireActive(){
            if(Thread.currentThread()!=activeThread)throw new IllegalStateException("operation requires the actor's active turn");
        }
        public void send(long target,M message){requireActive();outbox.add(new Delivery<>(target,Objects.requireNonNull(message)));}
        public void escalate(long sequence,M message){
            requireActive();
            escalated.add(new Escalation<>(sequence,actor,Objects.requireNonNull(message)));
        }
        private void run(java.util.function.Consumer<Turn<M>> action){
            activeThread=Thread.currentThread();
            try{action.accept(this);}finally{activeThread=null;}
        }
    }
    /** The coordinator can append to actor outboxes during the global or barrier phase. */
    public static final class Global<M>{
        private final List<Turn<M>> turns;
        private final Thread thread=Thread.currentThread();
        private boolean active=true;
        private Global(List<Turn<M>> turns){this.turns=turns;}
        public void send(long from,long to,M note){
            if(!active||Thread.currentThread()!=thread)throw new IllegalStateException("coordinator phase has ended or belongs to another thread");
            int lo=0,hi=turns.size();
            while(lo<hi){
                int mid=(lo+hi)>>>1;var turn=turns.get(mid);
                if(turn.actor<from)lo=mid+1;
                else if(turn.actor>from)hi=mid;
                else{turn.outbox.add(new Delivery<>(to,Objects.requireNonNull(note)));return;}
            }
            throw new IllegalArgumentException("unknown actor "+from);
        }
    }
    public interface Work<M> {
        void packets(Turn<M> turn);
        void global(List<Escalation<M>> ordered, RegionLayout.Snapshot layout);
        default void global(List<Escalation<M>> ordered,RegionLayout.Snapshot layout,Global<M> actors){
            global(ordered,layout);
        }
        void world(Turn<M> turn);
        /** Called after all worlds complete, before relayout. May run console commands. */
        Placement barrier();
        default Placement barrier(Global<M> actors){return barrier();}
        /** Called on the coordinator after the new ownership map is published. */
        default void migrated(RegionLayout.Snapshot before,RegionLayout.Snapshot after){}
    }
    private final RegionLayout layout=new RegionLayout();
    private final ExecutorService workers;
    private final int parallelism;
    private Placement lastPlacement;
    private final AtomicBoolean busy=new AtomicBoolean();
    private final NavigableMap<Long,List<Mail<M>>> pending=new TreeMap<>();
    private final Map<Long,List<Escalation<M>>> deferred=new HashMap<>();
    private volatile boolean failed,closed;
    public RegionScheduler(int parallelism) {
        if(parallelism<1) throw new IllegalArgumentException("parallelism");
        // Parallelism is explicitly bounded for simulation; work is not CPU-unbounded per sender.
        this.parallelism=parallelism;
        workers=Executors.newFixedThreadPool(parallelism,Thread.ofPlatform().daemon().name("calcite-region-",0).factory());
        pending.put(RegionLayout.GLOBAL,List.of());
    }
    public RegionLayout.Snapshot layout(){return layout.snapshot();}
    public void tick(Work<M> work){
        Objects.requireNonNull(work);
        if(!busy.compareAndSet(false,true))throw new IllegalStateException("overlapping coordinator operations");
        try{
            if(closed || failed) throw new IllegalStateException("scheduler closed or failed");
            var before=layout.snapshot();
            var turns=new ArrayList<Turn<M>>();
            for(var e:pending.entrySet()){
                var turn=new Turn<>(e.getKey(),before,e.getValue());
                var previous=deferred.remove(e.getKey());
                if(previous!=null)turn.escalated.addAll(previous);
                turns.add(turn);
            }
            phase(turns,work::packets);
            var escalations=new ArrayList<Escalation<M>>();
            for(var t:turns){
                escalations.addAll(t.escalated);
                t.escalated.clear();
            }
            escalations.sort((a,b)->{
                int c=Long.compareUnsigned(a.sequence,b.sequence);return c==0?Long.compare(a.from,b.from):c;
            });
            var global=new Global<M>(turns);
            try{work.global(List.copyOf(escalations),before,global);}
            finally{global.active=false;}
            phase(turns,work::world);
            var barrierActors=new Global<M>(turns);
            Placement placement;
            try{placement=Objects.requireNonNull(work.barrier(barrierActors));}
            finally{barrierActors.active=false;}
            var delivered=new TreeMap<Long,List<Mail<M>>>();
            for(var t:turns)delivered.put(t.actor,new ArrayList<>(t.inbox));
            for(var t:turns)for(var e:t.outbox)
                delivered.getOrDefault(e.to,delivered.get(RegionLayout.GLOBAL)).add(new Mail<>(t.actor,e.note));
            // Immutable placement records can be reused across stationary ticks without sorting.
            if(!placement.equals(lastPlacement)){
                layout.update(placement.players,placement.tickets);lastPlacement=placement;
            }
            var after=layout.snapshot();
            pending.clear();
            pending.put(RegionLayout.GLOBAL,delivered.remove(RegionLayout.GLOBAL));
            for(var r:after.regions()){
                var kept=delivered.remove(r.id());
                pending.put(r.id(),kept==null?new ArrayList<>():kept);
            }
            for(var turn:turns)if(!turn.escalated.isEmpty())deferred.put(turn.actor,turn.escalated);
            // Append retiring actors' mail in old actor-id order to each heir's retained mail.
            for(var r:before.regions()) {
                var retired=delivered.remove(r.id());
                if(retired==null)continue;
                long heir=heir(r,after);
                pending.get(heir).addAll(retired);
                var commands=deferred.remove(r.id());
                if(commands!=null){
                    var inherited=deferred.computeIfAbsent(heir,id->new ArrayList<>());
                    for(var cmd:commands)inherited.add(new Escalation<>(cmd.sequence,heir,cmd.note));
                }
            }
            work.migrated(before,after);
        }catch(RuntimeException|Error ex){failed=true;throw ex;}
        finally{busy.set(false);}
    }
    static long heir(RegionLayout.Region old,RegionLayout.Snapshot after){
        for(int player:old.players()){
            long owner=after.regionOfPlayer(player);
            if(owner!=RegionLayout.GLOBAL)return owner;
        }
        for(var ticket:old.tickets()){
            long owner=after.regionOfTicket(ticket.dim(),ticket.x(),ticket.z());
            if(owner!=RegionLayout.GLOBAL)return owner;
        }
        return RegionLayout.GLOBAL;
    }
    private void phase(List<Turn<M>> actors, java.util.function.Consumer<Turn<M>> action){
        // One CPU gives the coordinating thread all turns and avoids a worker round trip.
        if(actors.size()==1||parallelism==1){actors.forEach(t->t.run(action));return;}
        // Bounded work packets retain load balancing without allocating one Future per actor.
        int lanes=Math.min(actors.size(),parallelism);
        int stripes=lanes>Integer.MAX_VALUE/4?actors.size():Math.min(actors.size(),4*lanes);
        var jobs=new CompletableFuture<?>[stripes];
        for(int i=0;i<stripes;i++){
            int lo=(int)((long)i*actors.size()/stripes),hi=(int)((long)(i+1)*actors.size()/stripes);
            jobs[i]=CompletableFuture.runAsync(()->{for(int j=lo;j<hi;j++)actors.get(j).run(action);},workers);
        }
        var barrier=CompletableFuture.allOf(jobs);
        try {
            barrier.get();
        }catch(InterruptedException ex){
            // let every actor give up its turn before the coordinator exits
            barrier.exceptionally(ignored->null).join();
            Thread.currentThread().interrupt();
            throw new IllegalStateException("coordinator interrupted",ex);
        }catch(ExecutionException ex){Throwable t=ex.getCause();if(t instanceof Error e)throw e;if(t instanceof RuntimeException r)throw r;throw new IllegalStateException(t);}
    }
    public synchronized void close(){
        if(!busy.compareAndSet(false,true))throw new IllegalStateException("close after tick completes");
        try{closed=true;workers.close();}
        finally{busy.set(false);}
    }
}
