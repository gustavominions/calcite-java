package calcite.runtime;

import calcite.world.ChunkPacket;
import calcite.world.ChunkPos;
import java.io.IOException;
import java.util.*;

import static calcite.runtime.PlayerChunkViewTest.*;

/** Source-derived native send_first_again/next_again, through the actual sender. */
public final class StockChunkResendQueueTest {
    private static final class Source implements PlayerChunkView.Chunks {
        final Set<ChunkPos> blocked=new HashSet<>();
        final List<ChunkPos> probes=new ArrayList<>();
        int normalReads;
        public Optional<ChunkPacket> ready(ChunkPos c){normalReads++;return Optional.of(small(c));}
        public Optional<ChunkPacket> resendReady(ChunkPos c){probes.add(c);return blocked.contains(c)?Optional.empty():Optional.of(small(c));}
    }
    private static PlayerChunkView open(Source source,int radius,PlayerChunkView.Rate rate){
        var view=new PlayerChunkView(source,rate,PlayerChunkView.DEFAULT_BYTES_PER_TICK);
        view.track(new PlayerChunkView.View(ORIGIN,radius),true);return view;
    }
    private static List<ChunkPos> turn(PlayerChunkView v)throws Exception{
        var batches=v.next(ORIGIN,false);checkBatches(batches);return chunks(batches);
    }
    private static void ack(PlayerChunkView v,float rate){while(v.unacknowledged()!=0)v.batchReceived(rate);}
    private static void drain(PlayerChunkView v,int radius)throws Exception{
        int size=new PlayerChunkView.View(ORIGIN,radius).chunks().size(),sent=0;
        while(sent<size){var batch=turn(v);require(!batch.isEmpty());sent+=batch.size();ack(v,256);}
        eq(sent,size);
    }
    public static void main(String[] args)throws Exception{
        var src=new Source();var v=open(src,2,PlayerChunkView.Rate.vanilla());
        var first=turn(v);eq(first.size(),9);var c=first.getFirst();
        require(v.sendFirstAgain(List.of(c,c,new ChunkPos(900,900))));eq(v.queuedResends(),1);
        require(v.sent(c)&&!v.pending(c));require(turn(v).isEmpty());eq(src.probes.size(),0);
        ack(v,64);var combined=turn(v);eq(combined.size(),41);eq(combined.getLast(),c);
        eq(Collections.frequency(combined,c),1);eq(v.queuedResends(),0);require(v.sent(c)&&!v.pending(c));
        ack(v,1);var all=new PlayerChunkView.View(ORIGIN,2).chunks();
        var asked=all.subList(0,20);src.blocked.addAll(asked.subList(0,17));
        src.probes.clear();int normal=src.normalReads;require(v.sendFirstAgain(asked));eq(v.queuedResends(),20);
        require(turn(v).isEmpty());eq(src.probes,asked.subList(0,17));eq(src.normalReads,normal);
        src.probes.clear();eq(turn(v),List.of(asked.get(17)));eq(src.probes,List.of(asked.get(17)));
        ack(v,1);
        // The newest priority comes first and removes its older duplicate.
        var a=asked.get(18);var b=asked.get(19);require(v.sendFirstAgain(List.of(b,a,b)));
        src.probes.clear();
        try{v.sendNext(ORIGIN,false,ignored->{throw new IOException("fixture transport refusal");});throw new AssertionError("send accepted");}
        catch(IOException expected){eq(expected.getMessage(),"fixture transport refusal");}
        eq(v.unacknowledged(),0);eq(v.queuedResends(),19);require(v.sent(a)&&v.sent(b));
        eq(turn(v),List.of(b));ack(v,1);
        eq(turn(v),List.of(a));ack(v,1);
        // Existing realm handoff copies only flow, never old resend or view membership.
        var replacement=v.rebuildCarryingFlow(new Source(),PlayerChunkView.DEFAULT_BYTES_PER_TICK);
        eq(replacement.queuedResends(),0);require(!replacement.sent(c));eq(replacement.desiredPerTick(),v.desiredPerTick());
        // Real view retirement drops all old demand-less resend receipts.
        v.retire();eq(v.queuedResends(),0);require(turn(v).isEmpty());

        // Native per-tick cap and 1024 admission bound; all requested
        // positions have already been delivered by the ordinary sender.
        var largeSrc=new Source();var large=open(largeSrc,32,PlayerChunkView.Rate.calcite());drain(large,32);
        var seen=new PlayerChunkView.View(ORIGIN,32).chunks();
        var bound=seen.subList(0,1024);require(large.sendFirstAgain(bound));eq(large.queuedResends(),1024);
        // Overflow of the near view's individual requests sends the whole existing
        // view, not new demand, and retains first accepted key priority.
        var overflow=seen.get(1024);
        eq(large.requestResends(List.of(overflow),ORIGIN),PlayerChunkView.ResendAdmission.WHOLE_VIEW);
        eq(large.queuedResends(),seen.size());
        require(large.sendFirstAgain(List.of(bound.getLast(),bound.getLast())));
        var expected=new ArrayList<ChunkPos>();expected.add(bound.getLast());expected.add(overflow);
        var rest=seen.stream().filter(at->!expected.contains(at)).sorted(Comparator.comparingInt((ChunkPos at)->at.distanceSquared(ORIGIN)).thenComparingInt(ChunkPos::x).thenComparingInt(ChunkPos::z)).limit(62).toList();
        expected.addAll(rest);largeSrc.probes.clear();eq(turn(large),expected);eq(largeSrc.probes,expected);
        eq(large.queuedResends(),seen.size()-64);
        int reads=largeSrc.normalReads;require(large.sendFirstAgain(List.of(new ChunkPos(700,700))));
        eq(largeSrc.normalReads,reads);eq(large.queuedResends(),seen.size()-64);
        require(!large.sendFirstAgain(List.of(new ChunkPos(1875000,0))));
        eq(large.queuedResends(),seen.size()-64);
        large.retire();eq(large.queuedResends(),0);
        System.out.println("stock single resend queue: normal-first/ACK credit, 17-probe rotation, dedupe/latest priority, transport refusal, 1024/64 bounds, no demand read and retirement passed");
    }
}
