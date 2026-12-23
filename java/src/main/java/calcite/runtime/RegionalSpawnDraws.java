package calcite.runtime;

import calcite.world.WorldgenRandom.Legacy;
import java.util.*;

/** Native MobMaking draws for a spawn wave with entities otherwise on one owner (D2575).
 * Id stride width includes every slot, including global and empty slots. Per-region entity
 * seed streams are separate from the terrain/spawning RNG. */
final class RegionalSpawnDraws {
    private final Thread owner=Thread.currentThread();
    private final int dimension;
    private List<Long> ids=List.of();
    private Set<Long> activeIds=Set.of();
    private final Map<Long,RegionCounters.Seeds.State> retained=new HashMap<>();
    private RegionLayout.Snapshot placed;
    private Batch pending;
    private boolean failed;

    RegionalSpawnDraws(int dimension){this.dimension=dimension;}
    void relayout(RegionLayout.Snapshot layout){
        check();if(pending!=null)throw new IllegalStateException("entity draws still lent");
        if(placed==layout)return;placed=layout;
        if(!layout.playersApart(dimension)){ids=List.of();activeIds=Set.of();retained.clear();return;}
        var live=new ArrayList<Long>();live.add(RegionLayout.GLOBAL);live.addAll(layout.splitWorkRegions(dimension));
        if(!ids.equals(live)){ids=List.copyOf(live);activeIds=Set.copyOf(live);retained.keySet().retainAll(activeIds);}
    }
    List<Long> ids(){check();return ids;}
    Optional<RegionCounters.Seeds.State> retained(long id){check();return Optional.ofNullable(retained.get(id));}

    /** Advance the coordinator seed once if any actual spawn slot needs its initial fork.
     * The caller must reserve the global entity ID counter until finish returns the highest
     * taken stride ID. `now` is the recorded tick clock, not the worker's clock. */
    Batch begin(Collection<Long> active,StockEntityIds allocator,RegionCounters.Seeds base,long now){
        check();if(pending!=null||ids.isEmpty()||base.snapshot().idle())throw new IllegalStateException("invalid entity draw wave");
        var wanted=new HashSet<>(active);
        if(wanted.size()!=active.size()||!activeIds.containsAll(wanted))throw new IllegalArgumentException("invalid active spawn slots");
        var reserved=allocator.reserve();
        try{var batch=begin(active,reserved.last(),base,now);batch.reserved=reserved;return batch;}
        catch(RuntimeException|Error failure){reserved.close();throw failure;}
    }
    Batch begin(Collection<Long> active,int last,RegionCounters.Seeds base,long now){
        check();if(pending!=null||ids.isEmpty()||last<0||base.snapshot().idle())throw new IllegalStateException("invalid entity draw wave");
        var wanted=new HashSet<>(active);
        if(wanted.size()!=active.size()||!activeIds.containsAll(wanted))throw new IllegalArgumentException("invalid active spawn slots");
        boolean unseeded=false;for(long id:wanted)if(!retained.containsKey(id)){unseeded=true;break;}
        if(unseeded)base.take(0,now);
        var seedBase=base.snapshot();var slots=new LinkedHashMap<Long,Slot>();
        for(int i=0;i<ids.size();i++){
            long id=ids.get(i);if(!wanted.contains(id))continue;
            var held=retained.get(id);var seeds=held==null?RegionCounters.Seeds.fromState(seedBase).fork(id):RegionCounters.Seeds.fromState(held);
            slots.put(id,new Slot(placed,dimension,id,i,ids.size(),last,now,seeds));
        }
        return pending=new Batch(this,last,slots);
    }

    record Identity(int entity,long seed,UUID uuid,Legacy.State afterUuid){}
    static final class Slot {
        private final RegionLayout.Snapshot layout;
        private final int dimension;
        private final long actor,now;
        private final int width,index,last;
        private final RegionCounters.IdBlock ids;
        private final RegionCounters.Seeds seeds;
        private volatile Thread borrower;
        private int taken;
        private boolean done;
        private Slot(RegionLayout.Snapshot layout,int dimension,long actor,int index,int width,int last,long now,RegionCounters.Seeds seeds){
            this.layout=layout;this.dimension=dimension;this.actor=actor;this.index=index;this.width=width;this.last=last;this.now=now;this.seeds=seeds;
            ids=RegionCounters.IdBlock.stride(last,index,width);
        }
        private void check(){
            var thread=Thread.currentThread();
            if(borrower==null)synchronized(this){if(borrower==null)borrower=thread;}
            if(borrower!=thread||done)throw new IllegalStateException("spawn draws are not held by this worker");
        }
        long actor(){return actor;}
        void requireScope(RegionLayout.Snapshot current,int dimension,long actor){
            if(layout!=current||this.dimension!=dimension||this.actor!=actor)throw new IllegalArgumentException("regional spawn draw slot does not own origin");
            check();
        }
        Identity take(){
            check();long expected=(long)last+1+index+(long)width*taken;
            if(expected>Integer.MAX_VALUE)throw new IllegalStateException("entity ID counter exhausted");
            int id=ids.take();if(id!=(int)expected)throw new IllegalStateException("entity stride mismatch");taken++;
            long seed=seeds.take(id,now);var random=new Legacy(seed);
            // world/body.calx Body.made creates the entity's own random, then insecure_uuid.
            var uuid=ResidentBodyRandom.uuid(random);
            return new Identity(id,seed,uuid,random.snapshot());
        }
        Receipt finish(){check();done=true;return new Receipt(this,ids.lastOnStride().orElse(last),seeds.snapshot());}
    }
    static final class Receipt {
        private final Slot slot;
        private final int highest;
        private final RegionCounters.Seeds.State seeds;
        private Receipt(Slot slot,int highest,RegionCounters.Seeds.State seeds){this.slot=slot;this.highest=highest;this.seeds=seeds;}
    }
    static final class Batch implements AutoCloseable {
        private final RegionalSpawnDraws coordinator;
        private final Map<Long,Slot> slots;
        private final Map<Long,Receipt> returned=new HashMap<>();
        private int highest;
        private StockEntityIds.Reservation reserved;
        private boolean completed;
        private Batch(RegionalSpawnDraws coordinator,int last,Map<Long,Slot> slots){this.coordinator=coordinator;this.highest=last;this.slots=slots;}
        List<Slot> slots(){check();return List.copyOf(slots.values());}
        Slot slot(long actor){check();var slot=slots.get(actor);if(slot==null)throw new IllegalArgumentException("inactive spawn slot");return slot;}
        void giveBack(Receipt receipt){
            check();var slot=receipt.slot;
            if(slots.get(slot.actor)!=slot||returned.putIfAbsent(slot.actor,receipt)!=null)throw new IllegalStateException("stale spawn draw receipt");
            highest=Math.max(highest,receipt.highest);
        }
        int finish(){
            check();if(returned.size()!=slots.size())throw new IllegalStateException("spawn draws still lent");
            for(var slot:slots.values())coordinator.retained.put(slot.actor,returned.get(slot.actor).seeds);
            if(reserved!=null)reserved.commit(highest);
            completed=true;coordinator.pending=null;return highest;
        }
        private void check(){coordinator.check();if(completed||coordinator.pending!=this)throw new IllegalStateException("spawn draw wave ended");}
        /** After partially constructed mobs or a consumed base seed the host cannot retry
         * this wave as though nothing happened. Fail closed if the wave did not finish. */
        @Override public void close(){
            if(completed)return;check();completed=true;coordinator.pending=null;coordinator.failed=true;if(reserved!=null)reserved.close();
        }
    }
    private void check(){if(Thread.currentThread()!=owner||failed)throw new IllegalStateException("entity draw owner scope or failed wave");}
}
