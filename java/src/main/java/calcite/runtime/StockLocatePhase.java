package calcite.runtime;

import calcite.game.BlockPos;
import calcite.wire.ProtocolException;
import java.io.IOException;
import java.util.*;
import static calcite.runtime.LocateSearchTape.*;

/**
 * Owner-confined handoff of the two positive, already-proved known-only locate replies.
 * The native packet owner's Reads-before-Answered order is explicit here. Live completion
 * eligibility must be supplied by the caller; this is neither a worker nor a command dispatcher.
 */
public final class StockLocatePhase implements AutoCloseable {
    public record Acceptance(long request,Optional<Found> immediate){}
    public record Answer(long request,Found found){}
    public record Turn(List<Long> reads,List<Answer> answered) {
        public Turn {reads=List.copyOf(reads);answered=List.copyOf(answered);}
    }
    public record Waiting(int answers,int reads){}
    @FunctionalInterface public interface Ready {boolean ready(Stage stage,long request);}
    private record Pending(long id,TicketedStockLevel.PendingLocate receipt){}
    private final Thread owner=Thread.currentThread();
    private final ReplayInputTape tape;
    private final Map<Integer,TicketedStockLevel> levels;
    private final ArrayList<Pending> answers=new ArrayList<>(),reads=new ArrayList<>();
    private long next;
    private long nextScan;
    private record ScanPending(int dimension,TicketedStockLevel.PendingLocateScan scan){}
    private final Map<Long,ScanPending> scans=new LinkedHashMap<>();
    public record ScanPoll(boolean ready,Optional<Acceptance> accepted){}

    /**
     * Explicit bounded saved-start scan on the caller's storage worker. This is not yet the
     * native asynchronous command scheduler: it does not answer missing/generated starts.
     */
    public OptionalLong submitSavedScan(int dimension,String structure,BlockPos from,
                                        java.util.concurrent.ExecutorService worker)throws IOException{
        check();if(scans.size()>=8)return OptionalLong.empty();
        var level=levels.get(dimension);if(level==null)throw new IllegalArgumentException("unknown locate level slot");
        var submitted=level.submitLocateScan(structure,from,Objects.requireNonNull(worker));
        if(submitted.isEmpty())return OptionalLong.empty();
        long token=nextScan=Math.incrementExact(nextScan);
        scans.put(token,new ScanPending(dimension,submitted.orElseThrow()));return OptionalLong.of(token);
    }

    /** Nonblocking completion cut. Only a current real proof may enter the ordered answer/reads owner. */
    public ScanPoll pollSavedScan(long token,boolean inTime)throws IOException{
        check();var pending=scans.get(token);
        if(pending==null)throw new IllegalArgumentException("unknown locate scan");
        if(!pending.scan().ready())return new ScanPoll(false,Optional.empty());
        scans.remove(token);busy=true;TicketedStockLevel.PendingLocate proof=null;
        try{
            var completed=pending.scan().take();
            if(completed.isEmpty())return new ScanPoll(true,Optional.empty());
            proof=completed.orElseThrow();
            return new ScanPoll(true,accept(pending.dimension(),proof,inTime));
        }catch(IOException|RuntimeException failure){if(proof!=null)proof.abandon();failed=true;throw failure;}
        finally{busy=false;pending.scan().close();}
    }
    private boolean closed,busy,failed;
    public StockLocatePhase(ReplayInputTape tape,Map<Integer,TicketedStockLevel> levelSlots){
        this.tape=Objects.requireNonNull(tape);levels=Map.copyOf(levelSlots);
        if(levels.isEmpty()||levels.keySet().stream().anyMatch(d->d<0)
                ||new HashSet<>(levels.values()).size()!=levels.size())
            throw new IllegalArgumentException("invalid locate level slots");
    }

    /** The caller has already decided command eligibility; unsupported searches produce no acceptance. */
    public Optional<Acceptance> ask(int dimension,String structure,
                                    BlockPos from,boolean inTime)throws IOException{
        return ask(dimension,structure,from,inTime,false);
    }
    Optional<Acceptance> askCached(int dimension,String structure,BlockPos from)throws IOException{
        if(tape.mode()!=ReplayInputTape.Mode.LIVE)throw new IllegalStateException("cached live locate is not a recording owner");
        return ask(dimension,structure,from,true,true);
    }
    private Optional<Acceptance> ask(int dimension,String structure,BlockPos from,boolean inTime,
            boolean cachedOnly)throws IOException{
        check();busy=true;TicketedStockLevel.PendingLocate receipt=null;
        try{
            var level=levels.get(dimension);
            if(level==null)throw new IllegalArgumentException("unknown locate level slot");
            var made=cachedOnly?level.prepareLocateCached(structure,from):level.prepareLocate(structure,from);
            if(made.isEmpty())return Optional.empty();
            receipt=made.get();return accept(dimension,receipt,inTime);
        }catch(IOException|RuntimeException failure){if(receipt!=null)receipt.abandon();failed=true;throw failure;}
        finally{busy=false;}
    }

    private Optional<Acceptance> accept(int dimension,TicketedStockLevel.PendingLocate receipt,boolean inTime)throws IOException{
        receipt.admit();
        var pending=new Pending(Math.incrementExact(next),receipt);
        var came=tape.locateCame(Stage.ASKED,dimension,Optional.of(inTime?receipt.answer():Late.INSTANCE));
        if(came.isEmpty()){
            // An old recording had no asynchronous observation: the general synchronous
            // native search is still unavailable in this owner.
            receipt.abandon();return Optional.empty();
        }
        next=pending.id;
        if(came.get()==Late.INSTANCE){
            answers.add(pending);return Optional.of(new Acceptance(next,Optional.empty()));
        }
        var found=match(came.get(),receipt.answer());receipt.acceptedAnswer();reads.add(pending);
        return Optional.of(new Acceptance(next,Optional.of(found)));
    }

    /** One packet-phase cut. A late answer transferred below cannot retire reads until the next cut. */
    public Turn advance(Ready eligible)throws IOException{
        check();busy=true;
        try{
            Objects.requireNonNull(eligible);
            var complete=new ArrayList<Long>();var shown=new ArrayList<Answer>();
            for(int i=0;i<reads.size();){
                var pending=reads.get(i);
                var came=take(Stage.READS,i,pending,eligible);
                if(came.isEmpty()){i++;continue;}
                match(came.get(),pending.receipt.reads());
                pending.receipt.acceptedReads();reads.remove(i);complete.add(pending.id);
            }
            for(int i=0;i<answers.size();){
                var pending=answers.get(i);
                var came=take(Stage.ANSWERED,i,pending,eligible);
                if(came.isEmpty()){i++;continue;}
                var found=match(came.get(),pending.receipt.answer());
                pending.receipt.acceptedAnswer();answers.remove(i);reads.add(pending);
                shown.add(new Answer(pending.id,found));
            }
            return new Turn(complete,shown);
        }catch(IOException|RuntimeException failure){failed=true;throw failure;}
        finally{busy=false;}
    }
    private Optional<Came> take(Stage stage,int index,Pending pending,Ready eligible)throws IOException{
        // Verify the owning level's receipt even while waiting, without touching the tape on
        // a stale generation. Replay never asks the live completion predicate.
        var found=stage==Stage.READS?pending.receipt.reads():pending.receipt.answer();
        var live=tape.mode()!=ReplayInputTape.Mode.REPLAY&&eligible.ready(stage,pending.id)
                ?Optional.<Came>of(found):Optional.<Came>empty();
        pending.receipt.current(stage==Stage.READS?2:1);
        return tape.locateCame(stage,index,live);
    }
    private static Found match(Came got,Found expected)throws ProtocolException{
        if(!(got instanceof Found f))throw new ProtocolException("unexpected late locate completion");
        // Native elapsed nanoseconds are diagnostic, not deterministic.
        var withoutTime=new Found(f.at(),f.chunk(),f.structure(),f.biome(),f.invalid(),f.placed(),f.stoppedAt(),
                f.missing(),f.problems(),expected.nanos(),f.logged(),f.reads(),f.scans());
        if(!withoutTime.equals(expected))throw new ProtocolException("locate completion does not match known level proof");
        return f;
    }
    public Waiting waiting(){check();return new Waiting(answers.size(),reads.size());}
    private void check(){
        if(Thread.currentThread()!=owner||closed||busy||failed)throw new IllegalStateException("locate phase owner unavailable");
    }
    /** Stop without fabricating answers or reads for remaining searches. */
    @Override public void close(){
        if(Thread.currentThread()!=owner||closed||busy)throw new IllegalStateException("locate phase close scope");
        closed=true;
        for(var p:reads)p.receipt.abandon();
        for(var p:answers)p.receipt.abandon();
        reads.clear();answers.clear();
        for(var pending:scans.values())pending.scan().close();
        scans.clear();
    }
}
