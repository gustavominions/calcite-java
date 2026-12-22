package calcite.runtime;

import java.util.*;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Actor-owned mutable state and entity/item migration for the four-phase scheduler. Corresponds to
 * server/regions.calx Contents.strays/adopt, explicit handoffs, and lay_out. Requests from different
 * actors never concurrently mutate the same contents. Entity trees/passengers form one item I.
 * Implementations are responsible for preserving the local container's original order in strays.
 */
public final class RegionActors<C extends RegionActors.Contents<I>,I,M> implements AutoCloseable {
    public record Handoff<I>(long to,I item){public Handoff{Objects.requireNonNull(item);}}
    /** A value row, never a reference into another owner's entity storage. */
    public record EntityRead(int dimension,int id,UUID uuid,calcite.game.Vec3 position,float health){
        public EntityRead{Objects.requireNonNull(uuid);Objects.requireNonNull(position);}
    }
    private record Frozen(long owner,EntityRead row){}
    private record UuidKey(int dimension,UUID uuid){}
    private record Cut(Map<Long,Frozen> ids,Map<UuidKey,Frozen> uuids){
        static final Cut EMPTY=new Cut(Map.of(),Map.of());
    }
    private static long key(int dimension,int id){return (long)dimension<<32|Integer.toUnsignedLong(id);}
    public interface Contents<I>{
        /** Extract all items changing owner (all of them if this actor is retired). */
        List<Handoff<I>> strays(long self,RegionLayout.Snapshot ownership);
        /** Append in arrival order; sender may already have retired by the next tick. */
        void adopt(I item,long from);
        /** Opt-in living entity reads. Both methods project the same local rows, including dying ones. */
        default void copyEntityReads(Consumer<EntityRead> sink){}
        default EntityRead entityRead(int dimension,int id){return null;}
        default EntityRead entityRead(int dimension,UUID uuid){
            EntityRead[] match={null};
            copyEntityReads(row->{if(row.dimension==dimension&&row.uuid.equals(uuid))match[0]=row;});
            return match[0];
        }
    }
    public interface Work<C,I,M>{
        void packets(Actor<C,I,M> actor);
        void global(List<RegionScheduler.Escalation<M>> commands,RegionLayout.Snapshot ownership);
        /** The coordinator may give its local actor work before the world phase. */
        default void global(List<RegionScheduler.Escalation<M>> commands,RegionLayout.Snapshot ownership,C globalContents){
            global(commands,ownership);
        }
        /** Coordinator-only access to every actor during the global phase. */
        default void global(List<RegionScheduler.Escalation<M>> commands,RegionLayout.Snapshot ownership,Coordinator<C,I,M> actors){
            global(commands,ownership,actors.contents(RegionLayout.GLOBAL));
        }
        void world(Actor<C,I,M> actor);
        RegionScheduler.Placement barrier();
        /** Console and other coordinator work before mail delivery and relayout. */
        default RegionScheduler.Placement barrier(Coordinator<C,I,M> actors){return barrier();}
    }
    private static final class State<C,I>{
        final C contents;
        final List<Handoff<I>> sent=new ArrayList<>();
        RegionCounters.IdBlock entityIds;
        RegionCounters.Drawn maps;
        State(C contents){this.contents=Objects.requireNonNull(contents);}
    }
    /** A borrow valid only on the coordinator thread during the global or barrier callback. Actor contents
     * and counter shares must not be retained or used after the callback returns. */
    public static final class Coordinator<C,I,M>{
        private final NavigableMap<Long,State<C,I>> actors;
        private final RegionScheduler.Global<M> mail;
        private final Thread thread=Thread.currentThread();
        private boolean active=true;
        private Coordinator(NavigableMap<Long,State<C,I>> actors,RegionScheduler.Global<M> mail){this.actors=actors;this.mail=mail;}
        private void check(){
            if(!active||Thread.currentThread()!=thread)throw new IllegalStateException("coordinator phase has ended or belongs to another thread");
        }
        private State<C,I> state(long id){
            check();var state=actors.get(id);
            if(state==null)throw new IllegalArgumentException("unknown actor "+id);
            return state;
        }
        public List<Long> ids(){check();return List.copyOf(actors.keySet());}
        public C contents(long id){return state(id).contents;}
        public RegionCounters.IdBlock entityIds(long id){
            var share=state(id).entityIds;
            if(share==null)throw new IllegalStateException("entity IDs not lent");
            return share;
        }
        public RegionCounters.Drawn maps(long id){
            var share=state(id).maps;
            if(share==null)throw new IllegalStateException("map counter not lent");
            return share;
        }
        public void send(long from,long to,M note){check();mail.send(from,to,note);}
        public void handOff(long from,long to,I item){check();state(from).sent.add(new Handoff<>(to,item));}
    }
    /** An actor borrowed for one callback only. The mutable contents must never escape to another worker. */
    public static final class Actor<C,I,M>{
        private final State<C,I> state;
        private final RegionScheduler.Turn<M> turn;
        private final Cut cut;
        private Actor(State<C,I> state,RegionScheduler.Turn<M> turn,Cut cut){
            this.state=state;this.turn=turn;this.cut=cut;
        }
        /** World phase only: local changes are immediate; foreign changes become visible next tick. */
        public Optional<EntityRead> entityRead(int dimension,int id){
            turn.requireActive();
            if(cut==null)throw new IllegalStateException("entity reads require a world turn");
            var local=((Contents<?>)state.contents).entityRead(dimension,id);
            if(local!=null)return Optional.of(local);
            var frozen=cut.ids.get(key(dimension,id));
            return foreign(frozen);
        }
        public Optional<EntityRead> entityRead(int dimension,UUID uuid){
            turn.requireActive();
            if(cut==null)throw new IllegalStateException("entity reads require a world turn");
            Objects.requireNonNull(uuid);
            var local=((Contents<?>)state.contents).entityRead(dimension,uuid);
            if(local!=null)return Optional.of(local);
            var frozen=cut.uuids.get(new UuidKey(dimension,uuid));
            // A recycled local numeric handle must not resolve an unrelated foreign UUID.
            if(frozen!=null&&((Contents<?>)state.contents).entityRead(dimension,frozen.row.id)!=null)
                return Optional.empty();
            return foreign(frozen);
        }
        private Optional<EntityRead> foreign(Frozen frozen){
            return frozen==null||frozen.owner==turn.actor()?Optional.empty():Optional.of(frozen.row);
        }
        public long id(){return turn.actor();}
        public C contents(){return state.contents;}
        /** The local entity ID share, borrowed only for this callback. */
        public RegionCounters.IdBlock entityIds(){
            if(state.entityIds==null)throw new IllegalStateException("entity IDs not lent");
            return state.entityIds;
        }
        public RegionCounters.Drawn maps(){
            if(state.maps==null)throw new IllegalStateException("map counter not lent");
            return state.maps;
        }
        public RegionLayout.Snapshot ownership(){return turn.layout();}
        public List<RegionScheduler.Mail<M>> inbox(){return turn.inbox();}
        public Optional<RegionScheduler.Mail<M>> nextMail(){return turn.nextMail();}
        public void send(long to,M message){turn.send(to,message);}
        public void handOff(long to,I item){turn.requireActive();state.sent.add(new Handoff<>(to,item));}
        public void escalate(long sequence,M message){turn.escalate(sequence,message);}
    }
    private final RegionScheduler<M> scheduler;
    private final Supplier<? extends C> empty;
    // Structurally immutable while workers run; sorted by monotonically allocated actor IDs.
    private NavigableMap<Long,State<C,I>> actors=new TreeMap<>();
    private volatile RegionLayout.Snapshot published;
    private boolean laid;
    private final Predicate<? super C> noWork;
    private final RegionCounters.Counter mapIds;
    private final RegionCounters.EntityIds entityIds;
    private OptionalLong counterOwner=OptionalLong.of(RegionLayout.GLOBAL);
    public RegionActors(int parallelism,Supplier<? extends C> empty){
        this(parallelism,empty,null);
    }
    /** Opt in to borrowed counters, using the global contents to decide whether a region is alone. */
    public RegionActors(int parallelism,Supplier<? extends C> empty,Predicate<? super C> noWork){
        this.empty=Objects.requireNonNull(empty);
        this.noWork=noWork;
        mapIds=noWork==null?null:new RegionCounters.Counter(-1);
        entityIds=noWork==null?null:new RegionCounters.EntityIds(0);
        var global=new State<C,I>(empty.get());
        if(mapIds!=null){
            global.entityIds=RegionCounters.IdBlock.alone(0);
            global.maps=RegionCounters.Drawn.alone(-1);
        }
        actors.put(RegionLayout.GLOBAL,global);
        scheduler=new RegionScheduler<>(parallelism);
        published=scheduler.layout();
    }
    /** Last complete layout; concurrent readers never see a region before its contents arrive. */
    public RegionLayout.Snapshot layout(){return published;}
    public void tick(Work<C,I,M> work){
        Objects.requireNonNull(work);
        scheduler.tick(new RegionScheduler.Work<>(){
            private Cut cut;
            public void packets(RegionScheduler.Turn<M> turn){work.packets(new Actor<>(actors.get(turn.actor()),turn,null));}
            public void global(List<RegionScheduler.Escalation<M>> commands,RegionLayout.Snapshot map){
                throw new IllegalStateException("global phase requires coordinator");
            }
            public void global(List<RegionScheduler.Escalation<M>> commands,RegionLayout.Snapshot map,RegionScheduler.Global<M> mail){
                var coordinator=new Coordinator<C,I,M>(actors,mail);
                try{work.global(commands,map,coordinator);}
                finally{coordinator.active=false;}
                relendCounters(actors,map,map,false);
                // Commands have committed; workers have not entered their world turns yet.
                cut=Cut.EMPTY;
                if(actors.size()>1){
                    var rows=new HashMap<Long,Frozen>();
                    var uuids=new HashMap<UuidKey,Frozen>();
                    actors.forEach((owner,state)->state.contents.copyEntityReads(row->{
                        var frozen=new Frozen(owner,row);
                        if(rows.putIfAbsent(key(row.dimension,row.id),frozen)!=null)
                            throw new IllegalStateException("duplicate entity in tick-start cut: "+row.dimension+"/"+row.id);
                        if(uuids.putIfAbsent(new UuidKey(row.dimension,row.uuid),frozen)!=null)
                            throw new IllegalStateException("duplicate entity uuid in tick-start cut: "+row.dimension+"/"+row.uuid);
                    }));
                    if(!rows.isEmpty())cut=new Cut(Map.copyOf(rows),Map.copyOf(uuids));
                }
            }
            public void world(RegionScheduler.Turn<M> turn){work.world(new Actor<>(actors.get(turn.actor()),turn,cut));}
            public RegionScheduler.Placement barrier(){
                throw new IllegalStateException("barrier requires coordinator");
            }
            public RegionScheduler.Placement barrier(RegionScheduler.Global<M> mail){
                var coordinator=new Coordinator<C,I,M>(actors,mail);
                RegionScheduler.Placement placement;
                try{placement=work.barrier(coordinator);}
                finally{coordinator.active=false;}
                for(var entry:actors.entrySet()){
                    var state=entry.getValue();if(state.sent.isEmpty())continue;
                    for(var item:state.sent)deliver(actors,entry.getKey(),item);
                    state.sent.clear();
                }
                return placement;
            }
            public void migrated(RegionLayout.Snapshot before,RegionLayout.Snapshot after){
                if(laid&&before==after){
                    relendCounters(actors,before,after,true);
                    return;
                }
                var old=actors;
                var live=new TreeMap<Long,State<C,I>>();
                live.put(RegionLayout.GLOBAL,old.get(RegionLayout.GLOBAL));
                for(var r:after.regions()){
                    var kept=old.get(r.id());live.put(r.id(),kept!=null?kept:new State<>(empty.get()));
                }
                // extract live actors first, then retired ones; deliver by sender ID
                var moves=new TreeMap<Long,List<Handoff<I>>>();
                for(var entry:live.entrySet())collect(entry,after,moves);
                for(var entry:old.entrySet())if(!live.containsKey(entry.getKey()))collect(entry,after,moves);
                for(var m:moves.entrySet())for(var t:m.getValue())deliver(live,m.getKey(),t);
                relendCounters(live,before,after,true);
                actors=live;
                laid=true;
                published=after;
            }
        });
    }
    private void relendCounters(NavigableMap<Long,State<C,I>> live,RegionLayout.Snapshot before,
                                RegionLayout.Snapshot after,boolean barrier){
        if(mapIds==null)return;
        var nextOwner=OptionalLong.empty();
        if(live.size()==1)nextOwner=OptionalLong.of(RegionLayout.GLOBAL);
        else if(live.size()==2&&noWork.test(live.get(RegionLayout.GLOBAL).contents))
            nextOwner=OptionalLong.of(live.lastKey());
        if(!barrier&&nextOwner.equals(counterOwner))return;

        var ids=new ArrayList<>(live.keySet());
        var shares=new ArrayList<RegionCounters.Drawn>();
        var blocks=new ArrayList<RegionCounters.IdBlock>();
        for(var state:live.values()){
            shares.add(state.maps==null?new RegionCounters.Drawn():state.maps);
            blocks.add(state.entityIds==null?new RegionCounters.IdBlock():state.entityIds);
        }
        var retired=new ArrayList<RegionCounters.Retired>();
        var retiredBlocks=new ArrayList<RegionCounters.IdBlock>();
        if(barrier&&before!=after)for(var region:before.regions()){
            if(live.containsKey(region.id()))continue;
            long heir=RegionScheduler.heir(region,after);
            var old=actors.get(region.id());
            retired.add(new RegionCounters.Retired(region.id(),ids.indexOf(heir),old.maps));
            retiredBlocks.add(old.entityIds);
        }
        int solo=nextOwner.isEmpty()?-1:ids.indexOf(nextOwner.orElseThrow());
        entityIds.rehand(blocks,retiredBlocks,solo);
        mapIds.rehand(shares,ids,retired,solo,barrier);
        int k=0;
        for(var state:live.values()){
            state.entityIds=blocks.get(k);
            state.maps=shares.get(k);
            k++;
        }
        counterOwner=nextOwner;
    }
    private void collect(Map.Entry<Long,State<C,I>> entry,RegionLayout.Snapshot after,
                         Map<Long,List<Handoff<I>>> moves){
        var leaving=entry.getValue().contents.strays(entry.getKey(),after);
        if(!leaving.isEmpty())moves.put(entry.getKey(),List.copyOf(leaving));
    }
    private void deliver(Map<Long,State<C,I>> live,long from,Handoff<I> handoff){
        var dest=live.getOrDefault(handoff.to,live.get(RegionLayout.GLOBAL));dest.contents.adopt(handoff.item,from);
    }
    @Override public void close(){scheduler.close();}
}
