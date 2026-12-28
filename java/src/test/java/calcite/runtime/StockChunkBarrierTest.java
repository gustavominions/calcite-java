package calcite.runtime;

import calcite.wire.PlayWorldPackets;
import calcite.world.ChunkPacket;
import calcite.world.ChunkPos;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public final class StockChunkBarrierTest {
    private static final ChunkPos FIRST=new ChunkPos(0,0),SECOND=new ChunkPos(1,0);
    private static final ChunkPacket.Light EMPTY_LIGHT=ChunkPacket.Light.fromLayers(List.of(),List.of());
    private static final class Peer {
        final String label;
        final Map<ChunkPos,ChunkPacket> ready=new HashMap<>();
        final PlayerChunkView view=new PlayerChunkView(pos->Optional.ofNullable(ready.get(pos)),
                PlayerChunkView.Rate.vanilla(),PlayerChunkView.DEFAULT_BYTES_PER_TICK);
        boolean closing,waitingForRealm,rejectBatch;
        Peer(String label){this.label=label;view.track(new PlayerChunkView.View(FIRST,2),true);}
        void ready(ChunkPos column){
            ready.put(column,new ChunkPacket(column,List.of(),new byte[]{0},List.of(),EMPTY_LIGHT));
            view.readyAgain(column);
        }
        boolean eligible(){return !closing&&!waitingForRealm;}
        void publish(List<String> trace){
            try {
                view.sendNext(FIRST,false,batch->{
                    eq(view.unacknowledged(),0);
                    for(var column:batch.chunks()){eq(view.sent(column),false);eq(view.pending(column),true);}
                    if(rejectBatch)throw new IOException("bounded egress rejected the batch");
                    eq(batch.packets().size(),3);
                    PlayWorldPackets.readBatchStart(batch.packets().getFirst());
                    var sent=ChunkPacket.decode(batch.packets().get(1));
                    eq(batch.chunks(),List.of(sent.position()));
                    eq(PlayWorldPackets.readBatchFinish(batch.packets().getLast()),1);
                    trace.add(label+":write:"+sent.position().x());
                });
            }catch(IOException failure){
                if(!rejectBatch)throw new UncheckedIOException(failure);
                trace.add(label+":rejected");
            }
        }
    }
    private static void eq(Object got,Object expected){
        if(!Objects.equals(got,expected))throw new AssertionError(got+" != "+expected);
    }
    public static void main(String[] args)throws Exception {
        var first=new Peer("first");var second=new Peer("second");
        var peers=List.of(first,second);
        var trace=new ArrayList<String>();
        first.ready(FIRST);second.ready(FIRST);
        trace.add("first:turn");trace.add("second:turn");
        PreparedCohortService.finishChunkBarrier(()->{
            trace.add("player list");
            eq(first.view.sent(FIRST),false);eq(second.view.sent(FIRST),false);
            eq(first.view.unacknowledged(),0);eq(second.view.unacknowledged(),0);
        },peers,Peer::eligible,p->p.publish(trace));
        eq(first.view.sent(FIRST),true);eq(second.view.sent(FIRST),true);
        eq(first.view.unacknowledged(),1);eq(second.view.unacknowledged(),1);

        first.view.batchReceived(9);second.view.batchReceived(9);
        first.ready(SECOND);second.ready(SECOND);
        first.rejectBatch=true;
        PreparedCohortService.finishChunkBarrier(()->{
            trace.add("list then close");
            second.closing=true;
        },peers,Peer::eligible,p->p.publish(trace));
        eq(first.view.sent(SECOND),false);eq(second.view.sent(SECOND),false);
        eq(first.view.pending(SECOND),true);eq(second.view.pending(SECOND),true);
        eq(first.view.unacknowledged(),0);eq(second.view.unacknowledged(),0);

        first.waitingForRealm=true;
        PreparedCohortService.finishChunkBarrier(()->trace.add("list while transferring"),peers,Peer::eligible,p->p.publish(trace));
        eq(trace,List.of("first:turn","second:turn","player list","first:write:0","second:write:0",
                "list then close","first:rejected","list while transferring"));
        // Force the recipient to leave during the actual ready-chunk lookup, after the
        // shared barrier selected it but before its batch sink accepts the bytes.
        var active=new java.util.concurrent.atomic.AtomicBoolean(true);
        var late=new PlayerChunkView(pos->{active.set(false);return Optional.of(new ChunkPacket(pos,List.of(),new byte[]{0},List.of(),EMPTY_LIGHT));},
                PlayerChunkView.Rate.vanilla(),PlayerChunkView.DEFAULT_BYTES_PER_TICK);
        late.track(new PlayerChunkView.View(FIRST,2),true);late.readyAgain(FIRST);
        BoundedPlayTranscript.sendStockChunkBatches(late,FIRST,active::get,batch->{throw new AssertionError("withdrawn recipient accepted a batch");});
        eq(active.get(),false);eq(late.sent(FIRST),false);eq(late.pending(FIRST),true);eq(late.unacknowledged(),0);
        var genuine=new Peer("genuine");genuine.ready(FIRST);
        try{BoundedPlayTranscript.sendStockChunkBatches(genuine.view,FIRST,()->true,batch->{throw new IOException("real egress failure");});throw new AssertionError("egress failure swallowed");}
        catch(IOException expected){eq(expected.getMessage(),"real egress failure");}
        eq(genuine.view.sent(FIRST),false);eq(genuine.view.unacknowledged(),0);
        System.out.println("stock chunk barrier: two-peer order, post-write credit, closed/transfer suppression; late withdrawal clean, genuine egress failure preserved");
    }
}
