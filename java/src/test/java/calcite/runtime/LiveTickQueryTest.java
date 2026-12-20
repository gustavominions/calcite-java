package calcite.runtime;

import calcite.command.StockCommandTree;
import calcite.wire.CommandTreePacket;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayChatPresentation;

import java.util.List;
import java.util.Objects;

public final class LiveTickQueryTest {
    private static final int MS=1_000_000;
    private static void eq(Object actual,Object expected){
        if(!Objects.equals(actual,expected))throw new AssertionError(actual+" != "+expected);
    }
    private static List<byte[]> query(TickRate rate,int permission,boolean feedback)throws Exception {
        return StockPlayerCommands.tickControl("tick query",permission,feedback,rate,
                ignored->{throw new AssertionError("published step");},
                ignored->{throw new AssertionError("published state");},
                ignored->{throw new AssertionError("reported sprint");},ignored->{throw new AssertionError("changed autosave");}).orElse(null);
    }
    private static CompoundTag row(List<byte[]> packets,int index,String key)throws Exception {
        var message=(CompoundTag)PlayChatPresentation.decodeSystem(packets.get(index)).content();
        eq(message.children().get("translate"),new StringTag(key));
        return message;
    }
    private static List<Tag> args(CompoundTag message){
        return ((ListTag)message.children().get("with")).elements().stream()
                .map(tag->tag instanceof CompoundTag wrapped?wrapped.children().get(""):tag).toList();
    }
    private static void receipt()throws Exception {
        var rate=new TickRate();
        eq(query(rate,2,true),null);
        eq(query(rate,3,false),List.of());
        var zero=query(rate,3,true);
        eq(zero.size(),3);
        row(zero,0,"commands.tick.status.running");
        eq(args(row(zero,1,"commands.tick.query.rate.running")),
                List.of(new StringTag("20.0"),new StringTag("0.0"),new StringTag("50.0")));
        eq(args(row(zero,2,"commands.tick.query.percentiles")),
                List.of(new StringTag("0.0"),new StringTag("0.0"),new StringTag("0.0"),new IntTag(100)));
        rate.recordWork(80*MS);
        eq(rate.work().average(),80L*MS);eq(rate.work().p95(),0L);eq(rate.work().p99(),80L*MS);
        for(int i=1;i<=105;i++)rate.recordWork(i*MS);
        var recent=query(rate,4,true);
        row(recent,0,"commands.tick.status.lagging");
        eq(args(row(recent,1,"commands.tick.query.rate.running")),
                List.of(new StringTag("20.0"),new StringTag("55.5"),new StringTag("50.0")));
        eq(args(row(recent,2,"commands.tick.query.percentiles")),
                List.of(new StringTag("56.0"),new StringTag("101.0"),new StringTag("105.0"),new IntTag(100)));
        rate.setFrozen(true);
        row(query(rate,3,true),0,"commands.tick.status.frozen");
        rate.sprint(10);
        var sprint=query(rate,3,true);
        row(sprint,0,"commands.tick.status.sprinting");
        eq(args(row(sprint,1,"commands.tick.query.rate.sprinting")),List.of(new StringTag("20.0"),new StringTag("55.5")));
    }
    private static void ownedSampling()throws Exception {
        var rate=new TickRate();
        var owner=new TickLoop[1];
        long[] clock={0};
        int[] visits={0};
        owner[0]=new TickLoop(rate,new TickLoop.Phases(){
            public boolean packets(long now){
                if(++visits[0]!=1)return true;
                clock[0]+=40*MS;
                return false;
            }
            public void global(long now){}
            public void world(long now){clock[0]+=3*MS;}
            public void barrier(){}
            public void finish(long now){
                if(visits[0]==3)owner[0].requestStop();
            }
        },ignored->{},()->clock[0],duration->clock[0]+=duration);
        try(var loop=owner[0]){
            loop.start();
            loop.awaitStopped();
            eq(loop.failure().isEmpty(),true);eq(loop.completedTicks(),2L);
        }
        eq(rate.work().average(),3L*MS);eq(rate.work().p99(),3L*MS);
    }
    public static void main(String[] args)throws Exception {
        var tree=CommandTreePacket.read(CommandTreePacket.write(StockCommandTree.withTickControls(StockCommandTree.player(3),3)));
        var tick=tree.nodes().stream().filter(n->n.kind().equals(new CommandTreePacket.Literal("tick"))).findFirst().orElseThrow();
        eq(tick.children().stream().map(tree.nodes()::get).findFirst().orElseThrow().kind(),new CommandTreePacket.Literal("query"));
        receipt();
        ownedSampling();
        System.out.println("live tick query: rolling owner timings and pinned query values");
    }
}
