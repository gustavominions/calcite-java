package calcite.runtime;

import calcite.command.StockCommandTree;
import calcite.wire.CommandTreePacket;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayChatPresentation;
import calcite.wire.PlayLevelInfoPackets;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public final class LiveTickSprintTest {
    private static final long MS=1_000_000L;
    private static void eq(Object actual,Object expected){
        if(!Objects.equals(actual,expected))throw new AssertionError(actual+" != "+expected);
    }
    private static final class Owner {
        final TickRate rate=new TickRate();
        final List<Object> updates=new ArrayList<>();
        final List<Integer> intervals=new ArrayList<>();
        List<byte[]> run(String command,int level,boolean feedback)throws Exception {
            return StockPlayerCommands.tickControl(command,level,feedback,rate,updates::add,updates::add,
                    updates::add,intervals::add).orElse(null);
        }
    }
    private static CompoundTag text(byte[] packet)throws Exception {
        return (CompoundTag)PlayChatPresentation.decodeSystem(packet).content();
    }
    private static void key(byte[] message,String expected)throws Exception {
        eq(text(message).children().get("translate"),new StringTag(expected));
    }
    private static Tag unwrap(Tag value){
        return value instanceof CompoundTag wrapped&&wrapped.children().containsKey("")?wrapped.children().get(""):value;
    }
    private static void sprintReport(TickRate.Report report)throws Exception {
        var header=text(StockPlayerCommands.sprintAdminReport(report));
        eq(header.children().get("translate"),new StringTag("chat.type.admin"));
        eq(header.children().get("color"),new StringTag("gray"));
        eq(header.children().get("italic"),new ByteTag((byte)1));
        var items=((ListTag)header.children().get("with")).elements();
        eq(unwrap(items.getFirst()),new StringTag("Server"));
        var inner=(CompoundTag)unwrap(items.getLast());
        eq(inner.children().get("translate"),new StringTag("commands.tick.sprint.report"));
        eq(((ListTag)inner.children().get("with")).elements().stream().map(LiveTickSprintTest::unwrap).toList(),
                List.of(new IntTag(report.ticksPerSecond()),new StringTag(report.millisecondsPerTick())));
    }
    private static void commands()throws Exception {
        var owner=new Owner();
        var r=owner.rate;
        eq(owner.run("tick sprint 2",2,true),null);
        eq(owner.run("tick sprint",3,true),null);
        eq(owner.run("tick sprint 0",3,true),null);
        eq(owner.run("tick sprint 2147483648",3,true),null);
        eq(owner.updates.size(),0);
        var failed=text(owner.run("tick sprint stop",4,false).getFirst());
        var marked=(CompoundTag)((ListTag)failed.children().get("extra")).elements().getFirst();
        eq(marked.children().get("translate"),new StringTag("commands.tick.sprint.stop.fail"));

        r.setFrozen(true);r.tick();
        key(owner.run("tick sprint 0.2s",3,true).getFirst(),"commands.tick.status.sprinting");
        eq(owner.updates,List.of(new TickRate.Snapshot(20,false,0)));
        eq(owner.intervals,List.of());
        eq(r.sprintTick(0),TickRate.Sprinting.WAITS);
        r.tick();
        eq(r.sprintTick(10*MS),TickRate.Sprinting.NOW);
        r.endTickWork(14*MS);
        key(owner.run("tick sprint stop",3,true).getFirst(),"commands.tick.sprint.stop.success");
        eq(owner.updates,List.of(new TickRate.Snapshot(20,false,0),new TickRate.Report(250,"4.00"),
                new TickRate.Snapshot(20,true,0)));
        eq(owner.intervals,List.of(6000));
        r.tick();
        eq(r.runs(),false);

        owner.updates.clear();
        eq(owner.run("tick sprint 2t",3,false),List.of());
        var replaced=owner.run("tick sprint 1t",4,true);
        eq(replaced.size(),2);
        key(replaced.getFirst(),"commands.tick.sprint.stop.success");
        key(replaced.getLast(),"commands.tick.status.sprinting");
        eq(owner.updates,List.of(new TickRate.Snapshot(20,false,0),new TickRate.Snapshot(20,false,0)));
        r.tick();
        eq(r.sprintTick(0),TickRate.Sprinting.NOW);
        var exhausted=text(owner.run("tick sprint stop",4,false).getFirst());
        eq(((ListTag)exhausted.children().get("extra")).elements(),((ListTag)failed.children().get("extra")).elements());
        r.endTickWork(2*MS);

        owner.updates.clear();
        owner.intervals.clear();
        r.recordWork(500*MS);
        eq(owner.run("tick rate 20",4,false),List.of());
        eq(owner.intervals,List.of(600));
        owner.updates.clear();
        r.finishSprint();r.setFrozen(true);
        eq(owner.run("tick sprint 4t",4,false),List.of());
        r.tick();
        eq(r.sprintTick(7*MS),TickRate.Sprinting.NOW);r.endTickWork(12*MS);
        eq(owner.run("tick freeze",4,false),List.of());
        eq(owner.updates,List.of(new TickRate.Snapshot(20,false,0),new TickRate.Report(200,"5.00"),
                new TickRate.Snapshot(20,true,0),new TickRate.Snapshot(20,true,0)));
        eq(owner.intervals,List.of(600,6000));
    }
    private static void autosaveIntervals(){
        var r=new TickRate();
        eq(r.autosaveInterval(false),6000);
        r.setRate(1.25f);
        eq(r.autosaveInterval(true),375);
        r.sprint(20);
        eq(r.autosaveInterval(false),Integer.MAX_VALUE);
        r.recordWork(4*MS);
        eq(r.autosaveInterval(false),74_999);
        eq(r.autosaveInterval(true),149_999);
        for(int i=0;i<100;i++)r.recordWork(10_000*MS);
        eq(r.autosaveInterval(false),100);
        eq(r.autosaveInterval(true),100);
        r.finishSprint();
        eq(r.autosaveInterval(false),375);
    }
    private static void actualLoop()throws Exception {
        var rate=new TickRate();
        rate.setFrozen(true);rate.tick();rate.sprint(2);
        long[] clock={0};
        var receipts=new ArrayList<TickRate.Report>();
        var phases=new ArrayList<Boolean>();
        var owner=new TickLoop[1];
        owner[0]=new TickLoop(rate,now->{
            var report=rate.takeCompletedSprint();
            if(report!=null)receipts.add(report);
            phases.add(rate.runs());
            clock[0]+=4*MS;
            if(phases.size()==5)owner[0].requestStop();
            return true;
        },ignored->{},()->clock[0],duration->clock[0]+=duration);
        try(var loop=owner[0]){
            loop.start();loop.awaitStopped();
            eq(loop.failure().isEmpty(),true);
        }
        eq(phases,List.of(true,true,true,false,false));
        eq(receipts,List.of(new TickRate.Report(250,"4.00")));
        eq(rate.takeCompletedSprint(),null);
        eq(PlayLevelInfoPackets.readTickingState(PlayLevelInfoPackets.writeTickingState(
                new PlayLevelInfoPackets.TickingState(rate.rate(),rate.frozen()))),
                new PlayLevelInfoPackets.TickingState(20,true));
        sprintReport(receipts.getFirst());
    }
    private static void tree()throws Exception {
        var stock=StockCommandTree.player(2);
        eq(StockCommandTree.withTickControls(stock,2),stock);
        var tree=CommandTreePacket.read(CommandTreePacket.write(StockCommandTree.withTickControls(StockCommandTree.player(3),3)));
        var sprint=tree.nodes().stream().filter(n->n.kind().equals(new CommandTreePacket.Literal("sprint"))).findFirst().orElseThrow();
        eq(sprint.executable(),false);eq(sprint.children().size(),2);
        eq(tree.nodes().get(sprint.children().getFirst()).kind(),new CommandTreePacket.Literal("stop"));
        eq(((CommandTreePacket.Argument)tree.nodes().get(sprint.children().getLast()).kind()).name(),"time");
    }
    public static void main(String[] args)throws Exception {
        tree();commands();autosaveIntervals();actualLoop();
        System.out.println("live tick sprint: permissions, pacing, elapsed report, state and styled operator packet");
    }
}
