package calcite.runtime;

import java.util.*;
import static calcite.runtime.RegionCounters.*;

public final class LendingAndGateTest {
    static void check(boolean ok){if(!ok)throw new AssertionError();}
    static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    static void counters(){
        var ids=new EntityIds(1);
        var blocks=new ArrayList<>(List.of(IdBlock.alone(1),new IdBlock(),new IdBlock()));
        eq(blocks.getFirst().take(),2);
        ids.rehand(blocks,List.of(),-1);eq(ids.last(),770);
        var seen=new HashSet<Integer>();seen.add(2);
        for(int a=0;a<3;a++){
            for(int i=0;i<400;i++)check(seen.add(blocks.get(a).take()));
            eq(blocks.get(a).onHand(),0);
            eq(blocks.get(a).lastOnStride().getAsInt(),771+a+3*143);
        }
        var retired=blocks.removeLast();ids.rehand(blocks,List.of(retired),1);
        check(seen.add(blocks.get(1).take()));eq(blocks.get(1).last().getAsInt(),1203);
        try{blocks.getFirst().take();throw new AssertionError();}catch(IllegalStateException expected){}
        var sequence=new Counter(-1);var d=new ArrayList<>(List.of(new Drawn(),new Drawn()));
        var gone=new Drawn();d.getFirst().take(11);d.getLast().take(22);gone.take(77);
        sequence.rehand(d,List.of(0L,3L),List.of(new Retired(2,1,gone)),-1,true);
        eq(d.getFirst().answers(),List.of(new Answer(11,0)));
        eq(d.getLast().answers(),List.of(new Answer(77,1),new Answer(22,2)));
        d.getFirst().take(42);sequence.rehand(d,List.of(0L,3L),List.of(),0,false);
        eq(d.getFirst().answers(),List.of(new Answer(11,0),new Answer(42,3)));eq(d.getFirst().take(111),OptionalInt.of(4));
        try{d.getLast().take(999);throw new AssertionError();}catch(IllegalStateException expected){}
        d.getFirst().read(100);eq(d.getFirst().take(0),OptionalInt.of(101));
        var seed=new Seeds(44L,0);eq(seed.take(100,44),seed.fork(3).take(100,99));
        var a=new Seeds(null,0);var b=new Seeds(null,0);eq(a.take(99,543),b.take(88,543));
        check(a.fork(2).take(10,9)!=b.fork(3).take(10,9));
    }
    static void gate(){
        for(long n:new long[]{0,1,7,20,1234567,999_999_999_999_999_999L}){
            String c=RigGate.ackChannel(n);eq(RigGate.ack("calcite",c.substring(8)),OptionalLong.of(n));
        }
        for(String bad:List.of("ack/","ack/-1","ack/1a","acks/1","ack/9999999999999999999"))
            check(RigGate.ack("calcite",bad).isEmpty());
        eq(RigGate.ack("calcite","ack/007").getAsLong(),7L);
        eq(RigGate.expectChannel("Alice_9"),"calcite:expect/alice_9");
        eq(RigGate.expect("calcite","expect/alice_9"),Optional.of("alice_9"));
        check(RigGate.expect("calcite","expect/ABC").isEmpty()&&RigGate.expect("other","expect/abc").isEmpty());
        check(RigGate.gated(RigGate.tickMarker())&&RigGate.isMarker(RigGate.syncMarker()));
        check(!RigGate.isMarker(Arrays.copyOf(RigGate.tickMarker(),RigGate.tickMarker().length+1)));
        check(!RigGate.packetIs(new byte[]{(byte)128},0));
        var g=new RigGate.WorkGate();check(!g.held(false,100).held());check(g.held(true,1000).held());
        check(g.held(true,1000+RigGate.WORK_CAP_NS-1).held());g.ticked();check(g.held(true,30).held());
        var cap=g.held(true,30+RigGate.WORK_CAP_NS);check(!cap.held()&&cap.warning()!=null);
        g.ticked();check(g.held(true,50).held());check(!g.held(true,50+RigGate.WORK_CAPPED_NS).held());
    }
    public static void main(String[] args){
        counters();gate();System.out.println("Lending/replay: 1,200 unique entity IDs, retirement overflow, ordered map requests, forked seeds and replay gates passed");
    }
}
