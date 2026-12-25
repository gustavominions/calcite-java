package calcite.world;

import calcite.runtime.TicketedStockChunks.Storage;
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
