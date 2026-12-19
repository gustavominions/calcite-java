package calcite.runtime;

import calcite.wire.NbtCodec.CompoundTag;
import calcite.runtime.PlayerSaveFiles.CheckpointSource;

import java.io.IOException;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * One resident player's save handoff, split between the live owner and its storage lane.
 * The caller retains the world lease and UUID reservation; this type neither makes nor releases them.
 */
final class ResidentPlayerCheckpoint {
    enum Status { SAVED, REFUSED, POSSIBLY_PARTIAL }
    record Receipt(Status status,IOException failure) {}
    private record Completion(Receipt receipt,CheckpointSource next) {}

    private final Thread owner=Thread.currentThread();
    private CheckpointSource source;
    private Work pending;
    private Receipt fenced;
    private boolean sealed,handedOff;

    ResidentPlayerCheckpoint(CheckpointSource source){this.source=Objects.requireNonNull(source);}

    /** A pending write stays single-flight; a new deadline does not make another disk baseline. */
    Optional<Work> offer(CompoundTag snapshot)throws IOException{
        owner();
        if(fenced!=null)throw new IOException("resident player checkpoint is fenced",fenced.failure());
        if(sealed)throw new IOException("resident player checkpoint no longer accepts snapshots");
        if(pending!=null)return Optional.empty();
        return Optional.of(pending=new Work(source,Objects.requireNonNull(snapshot)));
    }

    /** Only a rejected dispatch may abandon a work item, and only before a worker claims it. */
    boolean abandonUnstarted(Work work){
        owner();
        if(work==null||work!=pending||!work.claimed.compareAndSet(false,true))return false;
        pending=null;
        return true;
    }

    /** Consume results on the owner. Advance to the exact writer-produced baseline, never a reread. */
    Optional<Receipt> poll(){
        owner();
        if(pending==null)return Optional.empty();
        var completed=pending.finished.get();
        if(completed==null)return Optional.empty();
        pending=null;
        var receipt=completed.receipt();
        if(receipt.status()==Status.SAVED)source=completed.next();
        else fenced=receipt;
        return Optional.of(receipt);
    }

    void seal(){owner();sealed=true;}

    /** No final writer can overtake an unfinished resident write or reuse a fenced baseline. */
    CheckpointSource handoffBaseline()throws IOException{
        owner();
        if(fenced!=null)throw new IOException("resident player checkpoint requires inspection",fenced.failure());
        if(!sealed||pending!=null||handedOff)throw new IOException("resident player checkpoint is not ready for handoff");
        handedOff=true;
        return source;
    }

    private void owner(){
        if(Thread.currentThread()!=owner)throw new IllegalStateException("resident checkpoint belongs to its live owner");
    }

    final class Work {
        private final CheckpointSource before;
        private final CompoundTag snapshot;
        private final AtomicBoolean claimed=new AtomicBoolean();
        private final AtomicReference<Completion> finished=new AtomicReference<>();

        private Work(CheckpointSource before,CompoundTag snapshot){
            this.before=before;this.snapshot=snapshot;
        }

        /** Called once by storage. Compression and publication never occur on the live owner. */
        void write(PlayerSaveFiles files){
            if(Thread.currentThread()==owner)throw new IllegalStateException("resident checkpoint requires a storage lane");
            Objects.requireNonNull(files);
            if(!claimed.compareAndSet(false,true))throw new IllegalStateException("resident checkpoint already claimed");
            boolean[] started={false};
            try{
                var plan=PlayerSaveFiles.prepareCheckpoint(before,snapshot);
                var next=files.publishCheckpoint(plan,()->started[0]=true);
                finished.set(new Completion(new Receipt(Status.SAVED,null),next));
            }catch(IOException|RuntimeException failure){
                var reported=failure instanceof IOException io?io:new IOException("resident player checkpoint failed",failure);
                failure(started[0],reported);
            }catch(Error fatal){
                failure(started[0],new IOException("resident player storage stopped unexpectedly",fatal));
                throw fatal;
            }
        }

        private void failure(boolean writing,IOException failure){
            var status=writing?Status.POSSIBLY_PARTIAL:Status.REFUSED;
            finished.set(new Completion(new Receipt(status,failure),null));
        }
    }
}
