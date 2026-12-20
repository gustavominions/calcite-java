package calcite.runtime;

import calcite.wire.PacketWriter;
import calcite.wire.PlayTickDebugPackets;
import calcite.wire.ProtocolException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;

public final class LiveTickDebugSamplesTest {
    private static final long MS=1_000_000L;
    private static final String NATIVE_50MS_IDLE=
            "1f040000000002faf080000000000000000000000000000000000000000002faf08000";
    private static final String WORK_4MS=
            "1f040000000002faf08000000000003d090000000000000000000000000002bde78000";

    private static final class Peer {
        final String name;
        boolean active,op,requested;
        Peer(String name,boolean active,boolean op){this.name=name;this.active=active;this.op=op;}
        boolean eligible(){return active&&op&&requested;}
    }
    private record Sent(int turn,String peer,String payload) {}
    private static void eq(Object actual,Object expected){
        if(!Objects.equals(actual,expected))throw new AssertionError(actual+" != "+expected);
    }
    private static byte[] request(int... ids){
        var w=new PacketWriter().varInt(0x17).varInt(ids.length);
        for(int id:ids)w.varInt(id);
        return w.toByteArray();
    }
    private static void receive(Peer peer,int... ids)throws ProtocolException {
        peer.requested=PlayTickDebugPackets.requestsTickTime(request(ids));
    }
    private static void denied(byte[] frame)throws Exception {
        try{PlayTickDebugPackets.requestsTickTime(frame);throw new AssertionError("accepted malformed subscription");}
        catch(ProtocolException expected){}
    }
    private static void wire()throws Exception {
        eq(PlayTickDebugPackets.SUBSCRIPTION_REQUEST,0x17);
        eq(PlayTickDebugPackets.requestsTickTime(request(0,0,15)),true);
        eq(PlayTickDebugPackets.requestsTickTime(request(1,15)),false);
        eq(PlayTickDebugPackets.requestsTickTime(request()),false);
        denied(request(16));denied(request(-1));denied(request(new int[33]));
        denied(new byte[]{0x17,1});denied(new byte[]{0x17,0,0});
        eq(HexFormat.of().formatHex(PlayTickDebugPackets.writeSample(50*MS,0)),NATIVE_50MS_IDLE);
    }
    private static void ownerTrace()throws Exception {
        var op=new Peer("operator",true,true);
        var revoked=new Peer("revoked",true,true);
        var closed=new Peer("closed",true,true);
        var ordinary=new Peer("ordinary",true,false);
        var unopened=new Peer("unopened",false,true);
        var peers=List.of(op,revoked,closed,ordinary,unopened);
        var packets=new ArrayList<Sent>();
        var samples=new TickDebugSamples<Peer>();
        var owner=new TickLoop[1];
        long[] clock={0};
        int[] turn={0};
        owner[0]=new TickLoop(new TickRate(),now->{
            int n=++turn[0];
            try {
                if(n==2){
                    revoked.op=false;
                    closed.active=false;
                    ordinary.op=true;
                }
                samples.begin(now,owner[0].previousWorkNanos(),Peer::eligible,(peer,batch)->{
                    eq(batch.size(),1);
                    packets.add(new Sent(n,peer.name,HexFormat.of().formatHex(batch.getFirst())));
                });
                if(n==1)for(var peer:peers)receive(peer,0,0,15);
                if(n==2)receive(op);
                if(n==3){
                    unopened.active=true;
                    ordinary.op=false;
                }
                samples.finish(peers.stream().filter(Peer::eligible).toList());
                clock[0]+=4*MS;
                if(n==4)owner[0].requestStop();
                return true;
            }catch(ProtocolException e){throw new AssertionError(e);}
        },ignored->{},()->clock[0],duration->clock[0]+=duration);
        try(var loop=owner[0]){
            loop.start();
            loop.awaitStopped();
            eq(loop.failure().isEmpty(),true);
        }
        eq(packets,List.of(new Sent(2,"operator",WORK_4MS),new Sent(3,"ordinary",WORK_4MS),
                new Sent(4,"unopened",WORK_4MS)));
    }
    public static void main(String[] args)throws Exception {
        wire();ownerTrace();
        System.out.println("live tick debug: native sample fixture, owner timing, unsubscribe and revoked/closed filtering");
    }
}
