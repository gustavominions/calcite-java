package calcite.world;

import calcite.runtime.TicketedStockChunks.Storage;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Bounded terrain-region mutations under the stock storage owner's existing monitor.
 * A stamp is intentionally strict: writes in a touched region (even disjoint or same-batch
 * writes) invalidate it; evicting version records conservatively invalidates older stamps.
 * No clock, file mtime, hash collision, or shared mutable chunk is involved.
 */
final class StockFreshReadVersions {
    record Read(StockFreshReadVersions owner,ChunkPos position,long revision,List<ChunkPos> regions,
                AtomicBoolean permit) implements Storage.FreshReadSet {
        Read {
            Objects.requireNonNull(owner); Objects.requireNonNull(position);
            regions=List.copyOf(regions); Objects.requireNonNull(permit);
        }
    }

    /** Internal, owner-monitor-confined expected-region ledger, not a strict read token. */
    static final class Sealed implements Storage.SealedFreshReadSet {
        private final StockFreshReadVersions owner;
        private final long observation;
        private final List<Storage.FreshLane> lanes;
        private final Map<Storage.FreshLane,Read> pending=new IdentityHashMap<>();
        private final Map<ChunkPos,Long> expected=new HashMap<>();
        private boolean invalid;
        private Sealed(StockFreshReadVersions owner,long observation,List<Storage.FreshLane> lanes) {
            this.owner=owner; this.observation=observation; this.lanes=List.copyOf(lanes);
        }
        @Override public List<Storage.FreshLane> lanes(){return lanes;}
        void abort(){invalid=true;pending.clear();}
    }

    record BeforeCreation(ChunkPos region,long regionVersion,long revision) {}

    private final int limit;
    private final LinkedHashMap<ChunkPos,Long> writes=new LinkedHashMap<>();
    private long revision,discarded;
    private boolean started,exhausted;

    StockFreshReadVersions(int limit) {
        if(limit<1) throw new IllegalArgumentException("invalid generation read-set budget");
        this.limit=limit;
    }

    Optional<Storage.FreshReadSet> capture(ChunkPos at,List<ChunkPos> regions,AtomicBoolean permit) {
        if(exhausted||!permit.get())return Optional.empty();
        if(regions.isEmpty()||regions.size()>4)throw new IllegalArgumentException("invalid generation read-set footprint");
        started=true;
        return Optional.of(new Read(this,at,revision,regions,permit));
    }

    boolean current(Read read) {
        if(read.owner()!=this||exhausted||read.revision()<discarded)return false;
        for(var region:read.regions())
            if(writes.getOrDefault(region,0L)>read.revision())return false;
        return true;
    }

    Optional<Storage.SealedFreshReadSet> seal(List<Storage.FreshLane> lanes,List<Storage.FreshReadSet> stamps) {
        if(exhausted||lanes.size()<2||lanes.size()>25||lanes.size()!=stamps.size())return Optional.empty();
        var group=new Sealed(this,revision,lanes);
        for(int i=0;i<lanes.size();i++) {
            var lane=lanes.get(i);
            if(!(stamps.get(i) instanceof Read read)||read.revision()!=revision||!current(read)
                    ||!read.position().equals(lane.position())||read.permit()!=lane.permitted()||!read.permit().get())
                return Optional.empty();
            if(group.pending.put(lane,read)!=null)return Optional.empty();
            for(var region:read.regions())group.expected.put(region,writes.getOrDefault(region,0L));
        }
        return Optional.of(group);
    }

    boolean owns(Sealed group){return group.owner==this;}

    Read consume(Sealed group,Storage.FreshLane lane) {
        if(!owns(group)||group.invalid)return null;
        return group.pending.remove(lane);
    }

    boolean current(Sealed group,Read read) {
        if(!owns(group)||group.invalid||exhausted||group.observation<discarded)return false;
        for(var region:read.regions())
            if(!Objects.equals(writes.getOrDefault(region,0L),group.expected.get(region)))return false;
        return true;
    }

    BeforeCreation beforeCreation(Read read) {
        var key=new ChunkPos(read.position().regionX(),read.position().regionZ());
        return new BeforeCreation(key,writes.getOrDefault(key,0L),revision);
    }

    /** Acknowledge only the one durable creation reported by the ordinary storage writer.
     * If evidence was lost during that write, the created column remains committed but
     * the group cannot make any further speculative publications. */
    void created(Sealed group,BeforeCreation before) {
        if(!owns(group)||group.invalid||exhausted||group.observation<discarded
                ||before.revision()==Long.MAX_VALUE||revision!=before.revision()+1
                ||writes.getOrDefault(before.region(),0L)!=revision
                ||!Objects.equals(group.expected.get(before.region()),before.regionVersion())) {
            group.abort();
            return;
        }
        group.expected.put(before.region(),revision);
    }

    void written(ChunkPos at) {
        // No active capability has ever captured a read: preserve the ordinary path.
        if(!started||exhausted)return;
        if(revision==Long.MAX_VALUE) {
            exhausted=true; writes.clear(); return;
        }
        var region=new ChunkPos(at.regionX(),at.regionZ());
        writes.remove(region);
        writes.put(region,++revision);
        if(writes.size()>limit) {
            var first=writes.entrySet().iterator();
            discarded=first.next().getValue();
            first.remove();
        }
    }
}
