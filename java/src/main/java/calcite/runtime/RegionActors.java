package calcite.runtime;

import java.util.*;
import java.util.function.Supplier;

/**
 * Actor-owned mutable state and entity/item migration for the four-phase scheduler. Corresponds to
 * server/regions.calx Contents.strays/adopt, explicit handoffs, and lay_out. Requests from different
 * actors never concurrently mutate the same contents. Entity trees/passengers form one item I.
 * Implementations are responsible for preserving the local container's original order in strays.
 */
public final class RegionActors<C extends RegionActors.Contents<I>,I,M> implements AutoCloseable {
    public record Handoff<I>(long to,I item){public Handoff{Objects.requireNonNull(item);}}
    public interface Contents<I>{
        /** Extract all items changing owner (all of them if this actor is retired). */
        List<Handoff<I>> strays(long self,RegionLayout.Snapshot ownership);
        /** Append in arrival order; sender may already have retired by the next tick. */
        void adopt(I item,long from);
    }
    public interface Work<C,I,M>{
        void packets(Actor<C,I,M> actor);
        void global(List<RegionScheduler.Escalation<M>> commands,RegionLayout.Snapshot ownership);
        void world(Actor<C,I,M> actor);
        RegionScheduler.Placement barrier();
    }
    private static final class State<C,I>{
        final C contents;
        final List<Handoff<I>> sent=new ArrayList<>();
        State(C contents){this.contents=Objects.requireNonNull(contents);}
    }
    /** An actor borrowed for one callback only. The mutable contents must never escape to another worker. */
    public static final class Actor<C,I,M>{
        private final State<C,I> state;
        private final RegionScheduler.Turn<M> turn;
        private Actor(State<C,I> state,RegionScheduler.Turn<M> turn){this.state=state;this.turn=turn;}
        public long id(){return turn.actor();}
        public C contents(){return state.contents;}
        public RegionLayout.Snapshot ownership(){return turn.layout();}
        public List<RegionScheduler.Mail<M>> inbox(){return turn.inbox();}
        public Optional<RegionScheduler.Mail<M>> nextMail(){return turn.nextMail();}
        public void send(long to,M message){turn.send(to,message);}
        public void handOff(long to,I item){state.sent.add(new Handoff<>(to,item));}
        public void escalate(long sequence,M message){turn.escalate(sequence,message);}
    }
    private final RegionScheduler<M> scheduler;
    private final Supplier<? extends C> empty;
    // Structurally immutable while workers run; sorted by monotonically allocated actor IDs.
    private NavigableMap<Long,State<C,I>> actors=new TreeMap<>();
    private volatile RegionLayout.Snapshot published;
    private boolean laid;
    public RegionActors(int parallelism,Supplier<? extends C> empty){
        this.empty=Objects.requireNonNull(empty);
        actors.put(RegionLayout.GLOBAL,new State<>(empty.get()));
        scheduler=new RegionScheduler<>(parallelism);
        published=scheduler.layout();
    }
    /** Last complete layout; concurrent readers never see a region before its contents arrive. */
    public RegionLayout.Snapshot layout(){return published;}
    public void tick(Work<C,I,M> work){
        Objects.requireNonNull(work);
        scheduler.tick(new RegionScheduler.Work<>(){
            public void packets(RegionScheduler.Turn<M> turn){work.packets(new Actor<>(actors.get(turn.actor()),turn));}
            public void global(List<RegionScheduler.Escalation<M>> commands,RegionLayout.Snapshot map){work.global(commands,map);}
            public void world(RegionScheduler.Turn<M> turn){work.world(new Actor<>(actors.get(turn.actor()),turn));}
            public RegionScheduler.Placement barrier(){
                var placement=work.barrier(); // console work happens before explicit cross-region transfers
                for(var entry:actors.entrySet()){
                    var state=entry.getValue();if(state.sent.isEmpty())continue;
                    for(var item:state.sent)deliver(actors,entry.getKey(),item);
                    state.sent.clear();
                }
                return placement;
            }
            public void migrated(RegionLayout.Snapshot before,RegionLayout.Snapshot after){
                if(laid&&before==after)return;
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
                actors=live;
                laid=true;
                published=after;
            }
        });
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
