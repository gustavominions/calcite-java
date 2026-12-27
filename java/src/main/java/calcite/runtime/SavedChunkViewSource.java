package calcite.runtime;

import calcite.world.ChunkPacket;
import calcite.world.ChunkPos;
import calcite.world.SavedChunkFeed;
import calcite.world.StockChunkBlockView;
import java.nio.file.Path;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;

/** Bounded, per-dimension loading from already persisted FULL/readable Anvil chunks. */
public final class SavedChunkViewSource implements PlayerChunkView.Chunks, AutoCloseable {
    @FunctionalInterface public interface Reader { Optional<ChunkPacket> read(ChunkPos c)throws IOException; }
    private record StockReader(SavedChunkFeed.ClientReader feed,StockChunkBlockView view) implements Reader {
        @Override public Optional<ChunkPacket> read(ChunkPos pos)throws IOException { return feed.read(pos); }
    }

    /** Reuse this bound reader at a realm handoff to keep the same FULL and subsequent-delta view. */
    public static Reader forStockClient(Path folder,SavedChunkFeed.Dimension dimension,StockChunkBlockView view) {
        return new StockReader(SavedChunkFeed.forStockClient(folder,dimension,view),view);
    }

    /** Caller owns the configuration exchange to which the biome view was bound. */
    public static Reader forConfiguredClient(Path folder,SavedChunkFeed.Dimension dimension,StockChunkBlockView view) {
        return new StockReader(SavedChunkFeed.forConfiguredClient(folder,dimension,view),view);
    }

    List<byte[]> blockDeltas(List<byte[]> bodies)throws IOException {
        if(!(reader instanceof StockReader source))return bodies;
        ArrayList<byte[]> mapped=null;
        for(int i=0;i<bodies.size();i++) {
            byte[] raw=bodies.get(i),body=source.view().projectDelta(raw);
            if(body!=raw&&mapped==null)mapped=new ArrayList<>(bodies.subList(0,i));
            if(mapped!=null&&body.length>0)mapped.add(body);
        }
        if(mapped==null)return bodies;
        return bodies instanceof calcite.wire.SharedPlayPackets shared?shared.projected(mapped):List.copyOf(mapped);
    }

    public enum FailureKind { MISSING, UNSENDABLE }
    public record Failure(FailureKind kind,String message) {}
    private final Thread owner=Thread.currentThread();
    private final Reader reader;
    private final ThreadPoolExecutor loader;
    private final int limit;
    private final TicketedStockChunks frontier;
    private final LinkedHashMap<ChunkPos,Future<Optional<ChunkPacket>>> reading=new LinkedHashMap<>();
    private final LinkedHashMap<ChunkPos,ChunkPacket> ready=new LinkedHashMap<>();
    private final HashMap<ChunkPos,Failure> failed=new HashMap<>();
    private StockViewReceipt.Writer audit;
    void audit(StockViewReceipt.Writer writer){
        owner();if(frontier==null||closed||audit!=null)throw new IllegalStateException("invalid ticketed view audit");
        audit=Objects.requireNonNull(writer);
    }
    void carryAudit(SavedChunkViewSource next,String dimension){if(audit!=null)next.audit(audit.reenter(dimension));}
    void acceptedBatch(List<ChunkPos> positions){if(audit!=null)audit.write(StockViewReceipt.Kind.ACCEPTED_BATCH,positions);}
    private boolean closed;
    private long lastSeenReady;
    private Predicate<ChunkPos> ticketed;
    private UnaryOperator<ChunkPacket> projection;

    public SavedChunkViewSource(SavedChunkFeed feed,int slots){this(Objects.requireNonNull(feed)::read,slots);}
    public SavedChunkViewSource(Reader reader,int slots){
        this.reader=Objects.requireNonNull(reader);
        frontier=null;
        if(slots<1||slots>64)throw new IllegalArgumentException("invalid concurrent chunk buffer");
        limit=slots;
        loader=new ThreadPoolExecutor(1,1,0L,TimeUnit.MILLISECONDS,new ArrayBlockingQueue<>(slots),
                Thread.ofVirtual().name("calcite-anvil-view-",0).factory(),new ThreadPoolExecutor.AbortPolicy());
    }
    private SavedChunkViewSource(TicketedStockChunks frontier){
        this.frontier=Objects.requireNonNull(frontier);reader=null;loader=null;limit=64;
        lastSeenReady=frontier.lastReadyOrder();
    }
    /** The shared level owns this frontier and settles its ticket graph before Play views pump. */
    public static SavedChunkViewSource ticketed(TicketedStockChunks frontier){return new SavedChunkViewSource(frontier);}
    boolean uses(TicketedStockChunks source){owner();return !closed&&frontier==source;}
    /** A detached admission column is already readable before the view asks for its first batch. */
    void seedPrepared(ChunkPacket admitted){
        owner();
        if(frontier!=null||closed||!reading.isEmpty()||!ready.isEmpty()||!failed.isEmpty())
            throw new IllegalStateException("prepared source seed requires an unused view");
        ready.put(admitted.position(),admitted);
    }
    private void owner(){if(Thread.currentThread()!=owner)throw new IllegalStateException("saved view source is coordinator-owned");}
    void restrictTo(Predicate<ChunkPos> permitted){
        owner();
        if(closed||ticketed!=null||!reading.isEmpty()||!ready.isEmpty())
            throw new IllegalStateException("saved distance must bind before the first view read");
        ticketed=Objects.requireNonNull(permitted);
    }
    private boolean eligible(ChunkPos p){return ticketed==null||ticketed.test(p);}
    void projectWith(UnaryOperator<ChunkPacket> edit){
        owner();
        if(closed||projection!=null||!reading.isEmpty()||!ready.isEmpty())
            throw new IllegalStateException("saved edit must bind its view before chunk reads");
        projection=Objects.requireNonNull(edit);
    }
    @Override public Optional<ChunkPacket> ready(ChunkPos c){
        owner();
        if(frontier!=null){
            var result=eligible(c)?frontier.ready(c).map(packet->projection==null?packet:projection.apply(packet)):Optional.<ChunkPacket>empty();
            if(audit!=null)audit.write(result.isPresent()?StockViewReceipt.Kind.READY:StockViewReceipt.Kind.NOT_READY,List.of(c));
            return result;
        }
        if(!eligible(c))return Optional.empty();
        var original=ready.get(c);
        return Optional.ofNullable(original==null||projection==null?original:projection.apply(original));
    }
    @Override public Optional<ChunkPacket> resendReady(ChunkPos c){
        owner();
        return closed||frontier==null||audit!=null||projection!=null||!eligible(c)
                ?Optional.empty():frontier.publishedResend(c);
    }
    public Optional<Failure> failure(ChunkPos c){owner();return Optional.ofNullable(failed.get(c));}
    public int buffered(){owner();return frontier==null?reading.size()+ready.size():frontier.buffered();}

    /**
     * Accept at most requestBudget new reads per world tick. Publish finished reads in submission
     * order; keep at most slots worth of requested/ready-but-unsent chunks. Retire moved-out work.
     */
    public void pump(PlayerChunkView view,int requestBudget)throws IOException{
        pump(view,requestBudget,false);
    }

    void pumpStock(PlayerChunkView view,int requestBudget)throws IOException{
        requireStockView(view);
        pump(view,requestBudget,true);
    }

    private void pump(PlayerChunkView view,int requestBudget,boolean orderedReady)throws IOException{
        owner();if(closed)throw new IllegalStateException("saved view source closed");
        if(requestBudget<0||requestBudget>limit)throw new IllegalArgumentException("invalid per-tick read budget");
        if(frontier!=null){
            if(orderedReady){
                // The shared level schedules, publishes and retires FULL demands. A Play
                // view consumes only the readiness events already published by that owner.
                takeStockReady(view);
                return;
            }
            frontier.reap();
            var active=new ArrayList<>(view.tracked());
            failed.keySet().removeIf(p->!active.contains(p));
            var center=view.layout().orElseThrow().center();
            active.sort(Comparator.comparingInt(c->c.distanceSquared(center)));
            for(var at:active){
                if(!eligible(at))continue;
                try{
                    if(frontier.advance(at,requestBudget>0))requestBudget--;
                    if(frontier.ready(at).isPresent()){
                        failed.remove(at);
                        if(!view.sent(at)&&!view.pending(at))view.readyAgain(at);
                    }
                }catch(java.io.IOException failure){
                    String message=Objects.toString(failure.getMessage(),"stock chunk unavailable");
                    failed.put(at,new Failure(FailureKind.UNSENDABLE,message.substring(0,Math.min(512,message.length()))));
                }
            }
            return;
        }
        List<ChunkPos> active=view.tracked();var visible=new HashSet<>(active);
        ready.keySet().removeIf(p->!visible.contains(p)||!eligible(p)||view.sent(p));
        failed.keySet().removeIf(p->!visible.contains(p));
        var entries=reading.entrySet().iterator();
        while(entries.hasNext()){
            var item=entries.next();var k=item.getKey();var task=item.getValue();
            if(!visible.contains(k)||!eligible(k)){cancel(task);entries.remove();continue;}
            if(!task.isDone())continue; // one worker; no wait or region-file I/O on coordinator
            entries.remove();
            try{
                var got=task.get();
                if(got.isEmpty())failed.put(k,new Failure(FailureKind.MISSING,"no saved chunk"));
                else if(!k.equals(got.get().position()))failed.put(k,new Failure(FailureKind.UNSENDABLE,"saved chunk position mismatch"));
                else{ready.put(k,got.get());view.readyAgain(k);}
            }catch(InterruptedException e){
                Thread.currentThread().interrupt();throw new IllegalStateException("view owner interrupted",e);
            }catch(ExecutionException e){
                String msg=e.getCause().getMessage();
                if(msg==null||msg.isBlank())msg="could not decode saved chunk";
                failed.put(k,new Failure(FailureKind.UNSENDABLE,msg.substring(0,Math.min(msg.length(),512))));
            }
        }
        if(requestBudget==0||buffered()>=limit||active.isEmpty())return;
        var center=view.layout().orElseThrow().center();
        var ordered=new ArrayList<>(active);
        // Saved-file bootstrap policy: load the centre and nearest columns first. The sender
        // itself still uses the exact fastutil/Guava tie order among chunks actually ready.
        ordered.sort(Comparator.comparingInt(c->c.distanceSquared(center)));
        for(var c:ordered){
            if(requestBudget==0||buffered()>=limit)break;
            if(!eligible(c)||view.sent(c)||failed.containsKey(c)||ready.containsKey(c)||reading.containsKey(c))continue;
            try{reading.put(c,loader.submit(()->reader.read(c)));requestBudget--;}
            catch(RejectedExecutionException noSlot){break;}
        }
    }
    private record Arrival(ChunkPos position,long order) {}

    /** Take level-owned completions before changing the old view or offering a chunk batch. */
    void takeStockReady(PlayerChunkView view){
        requireStockView(view);
        long through=frontier.lastReadyOrder();
        if(through==lastSeenReady){
            if(audit!=null)audit.write(StockViewReceipt.Kind.ARRIVALS,List.of());
            return;
        }
        var arrived=new ArrayList<Arrival>();
        for(var at:view.tracked()){
            if(!eligible(at))continue;
            long order=frontier.readyOrder(at);
            if(order>lastSeenReady)arrived.add(new Arrival(at,order));
        }
        arrived.sort(Comparator.comparingLong(Arrival::order));
        for(var entry:arrived)view.readyAgain(entry.position());
        if(audit!=null)audit.write(StockViewReceipt.Kind.ARRIVALS,arrived.stream().map(Arrival::position).toList());
        lastSeenReady=through;
    }

    private void requireStockView(PlayerChunkView view){
        owner();
        if(closed||frontier==null||!view.uses(this))
            throw new IllegalStateException("stock ready arrivals require their own live view");
    }

    private void cancel(Future<?> task){task.cancel(true);if(task instanceof Runnable r)loader.remove(r);}
    @Override public void close(){
        owner();if(closed)return;closed=true;
        for(var task:reading.values())cancel(task);
        reading.clear();ready.clear();failed.clear();
        if(loader!=null)loader.shutdownNow();  // read-only; do not wait in the tick owner for a blocked disk
    }
}
