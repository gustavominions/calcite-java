package calcite.world;

import calcite.runtime.TicketedStockChunks.Storage;
import calcite.world.StockWorldGeneration.FreshBatchInputs;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * Isolated adapter boundary, not used by TicketedStockChunks. Only an actual
 * save-owner implementation may supply AtomicCapture; it does not exist in live
 * runtime yet. The engine may compute speculative results but only strict
 * storage publications can become READY.
 */
final class DetachedFreshBatchAdapter {
    record Lane(ChunkPos position,AtomicBoolean permitted,long gameTime) {
        Lane { Objects.requireNonNull(position);Objects.requireNonNull(permitted); }
    }

    @FunctionalInterface
    interface AtomicCapture {
        /**
         * Future owner-bound implementation: capture all lanes in ONE save-owner
         * monitor transaction from the same absent snapshot; reject if any input,
         * owner/codec/registry/lease, or permit is incompatible.
         * Never emulate this by independent per-lane capture calls.
         */
        Optional<List<Storage.FreshReadSet>> capture(StockWorldGeneration owner,Storage storage,
                                                    SavedChunkTicks ticks,List<Lane> lanes)throws IOException;
    }

    enum Disposition { READY, WITHDRAWN, ORDINARY_REQUERY }

    record Outcome(ChunkPos position,Disposition disposition,Optional<FreshStockLighting.Full> body) {
        Outcome {
            Objects.requireNonNull(position);Objects.requireNonNull(disposition);Objects.requireNonNull(body);
            if((disposition==Disposition.READY)!=body.isPresent())
                throw new IllegalArgumentException("READY must contain the storage receipt");
        }
    }

    /** Each ticket/permit and position is unique; no overlarge or scattered batch. */
    static boolean compatibleLanes(List<Lane> lanes) {
        if(lanes.size()<2||lanes.size()>25)return false;
        var positions=new HashSet<ChunkPos>();
        var permits=new IdentityHashMap<AtomicBoolean,Boolean>();
        int x0=Integer.MAX_VALUE,x1=Integer.MIN_VALUE,z0=Integer.MAX_VALUE,z1=Integer.MIN_VALUE;
        int limit=30_000_000>>4;
        for(var lane:lanes) {
            var at=lane.position();
            if(!lane.permitted().get()||!positions.add(at)||permits.put(lane.permitted(),true)!=null)return false;
            if(at.x() < -limit || at.x() >= limit || at.z() < -limit || at.z() >= limit)return false;
            x0=Math.min(x0,at.x());x1=Math.max(x1,at.x());
            z0=Math.min(z0,at.z());z1=Math.max(z1,at.z());
        }
        if((long)x1-x0>4||(long)z1-z0>4)return false;
        for(var lane:lanes)for(var at:FeatureDependencyPlan.cohort(lane.position()).terrain())
            if(at.x() < -limit+1 || at.x() >= limit-1 || at.z() < -limit+1 || at.z() >= limit-1)return false;
        return true;
    }

    /** Unsupported atomic capture or any incompatible lane declines the entire trial. */
    static Optional<Prepared> prepare(StockWorldGeneration owner,Storage storage,SavedChunkTicks ticks,
                                      List<Lane> requested,AtomicCapture capture)throws IOException {
        Objects.requireNonNull(owner);Objects.requireNonNull(storage);Objects.requireNonNull(ticks);
        Objects.requireNonNull(capture);
        var lanes=List.copyOf(requested);
        if(!compatibleLanes(lanes))return Optional.empty();
        var inputs=owner.freshBatchInputs();
        if(inputs.isEmpty())return Optional.empty();
        var reads=capture.capture(owner,storage,ticks,lanes);
        if(reads.isEmpty()||lanes.stream().anyMatch(l->!l.permitted().get()))return Optional.empty();
        var stamps=List.copyOf(reads.orElseThrow());
        checkStamps(lanes,stamps);
        return Optional.of(new Prepared(inputs.orElseThrow(),storage,ticks,lanes,stamps));
    }

    private static void checkStamps(List<Lane> lanes,List<Storage.FreshReadSet> reads)throws IOException {
        if(lanes.size()!=reads.size())throw new IOException("incomplete atomic lane capture");
        var identities=new IdentityHashMap<Storage.FreshReadSet,Boolean>();
        for(int i=0;i<lanes.size();i++) {
            var stamp=reads.get(i);
            if(!lanes.get(i).position().equals(stamp.position())||identities.put(stamp,true)!=null)
                throw new IOException("atomic lane capture changed order or reused a read set");
        }
    }

    static final class Prepared {
        private final FreshBatchInputs inputs;
        private final Storage storage;
        private final SavedChunkTicks ticks;
        private final List<Lane> lanes;
        private final List<Storage.FreshReadSet> reads;
        private boolean used;
        private Prepared(FreshBatchInputs inputs,Storage storage,SavedChunkTicks ticks,
                         List<Lane> lanes,List<Storage.FreshReadSet> reads) {
            this.inputs=inputs;this.storage=storage;this.ticks=ticks;this.lanes=lanes;this.reads=reads;
        }

        /**
         * Prototype only: no worker scheduling or holder/send admission. A READY
         * callback is a durable storage receipt, not an admitted ticket. Canceled
         * work can still compute until the batch kernel supports job-boundary
         * cancellation, but cannot be published.
         */
        void execute(Consumer<Outcome> result)throws IOException {
            if(used)throw new IllegalStateException("batch read sets are single use");
            used=true;
            var publisher=new OrderedPublisher(storage,lanes,reads,result);
            var centers=lanes.stream().map(Lane::position).toList();
            var times=new LinkedHashMap<ChunkPos,Long>();
            for(var lane:lanes)times.put(lane.position(),lane.gameTime());
            var batch=FreshUnstructuredBatch.fromStockOwner(inputs,centers);
            try {
                batch.generateAnchorReuse(inputs.owner().sky(),ticks,times,(at,generated)->{
                    try { publisher.accept(at,generated); }
                    catch(IOException failed){throw new UncheckedIOException(failed);}
                });
                publisher.finish();
            }catch(UncheckedIOException failed){throw failed.getCause();}
        }
    }

    /**
     * Preserve the chosen lane order at storage, regardless of the computation
     * callback order. After the first stale lane, do not let another speculative
     * write overtake its required ordinary reread. This deliberately sacrifices
     * reuse on ambiguous orders. No call to publishIfAbsent with speculative bytes.
     */
    static final class OrderedPublisher {
        private final Storage storage;
        private final List<Lane> lanes;
        private final List<Storage.FreshReadSet> reads;
        private final Consumer<Outcome> result;
        private final Map<ChunkPos,FreshStockLighting.Generated> pending=new HashMap<>();
        private final HashSet<ChunkPos> expected=new HashSet<>(),seen=new HashSet<>();
        private int next;
        private boolean ordinaryRequired;

        OrderedPublisher(Storage storage,List<Lane> lanes,List<Storage.FreshReadSet> reads,
                         Consumer<Outcome> result)throws IOException {
            this.storage=Objects.requireNonNull(storage);this.lanes=List.copyOf(lanes);
            this.reads=List.copyOf(reads);this.result=Objects.requireNonNull(result);
            checkStamps(this.lanes,this.reads);
            for(var lane:lanes)if(!expected.add(lane.position()))throw new IOException("duplicate lane");
        }

        void accept(ChunkPos at,FreshStockLighting.Generated generated)throws IOException {
            if(!expected.contains(at)||!seen.add(at)||!at.equals(generated.document().position())
                    ||!at.equals(generated.full().packet().position()))
                throw new IOException("incorrect detached lane result");
            pending.put(at,generated);
            while(next<lanes.size()) {
                var lane=lanes.get(next);
                var row=pending.remove(lane.position());
                if(row==null)break;
                var read=reads.get(next++);
                Outcome outcome;
                if(!lane.permitted().get())outcome=new Outcome(lane.position(),Disposition.WITHDRAWN,Optional.empty());
                else if(ordinaryRequired)outcome=new Outcome(lane.position(),Disposition.ORDINARY_REQUERY,Optional.empty());
                else {
                    // The storage owner rechecks the original permit and read set under
                    // its lease. The preliminary check above is not an authorization.
                    var committed=storage.publishFresh(read,row);
                    outcome=switch(committed.status()) {
                        case READY -> {
                            var saved=committed.body().orElseThrow();
                            if(saved.document()==null||!lane.position().equals(saved.document().position())
                                    ||!lane.position().equals(saved.packet().position()))
                                throw new IOException("wrong durable lane receipt");
                            yield new Outcome(lane.position(),Disposition.READY,committed.body());
                        }
                        case WITHDRAWN -> new Outcome(lane.position(),Disposition.WITHDRAWN,Optional.empty());
                        case STALE -> {
                            ordinaryRequired=true;
                            yield new Outcome(lane.position(),Disposition.ORDINARY_REQUERY,Optional.empty());
                        }
                    };
                }
                result.accept(outcome);
            }
        }
        void finish()throws IOException {
            if(next!=lanes.size()||seen.size()!=lanes.size()||!pending.isEmpty())
                throw new IOException("incomplete speculative lane outputs");
        }
    }
}
