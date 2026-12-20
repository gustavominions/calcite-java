package calcite.runtime;

import calcite.command.StockCommandTree;
import calcite.wire.CommandTreePacket;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayChatPresentation;
import calcite.wire.PlayLevelInfoPackets;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

public final class LiveTickStepTest {
    private static void eq(Object got,Object want) {
        if(!Objects.equals(got,want))throw new AssertionError(got+" != "+want);
    }
    private static final class Step {
        final TickRate rate=new TickRate();
        final List<byte[]> packets=new ArrayList<>();
        final List<byte[]> states=new ArrayList<>();
        List<byte[]> run(String command,int level,boolean feedback)throws Exception {
            return StockPlayerCommands.tickControl(command,level,feedback,rate,steps->
                    packets.add(PlayLevelInfoPackets.writeTickingStep(steps)),state->states.add(
                            PlayLevelInfoPackets.writeTickingState(new PlayLevelInfoPackets.TickingState(state.rate(),state.frozen()))),
                    ignored->{throw new AssertionError("reported sprint");},ignored->{}).orElse(null);
        }
        void packet(int ticks)throws Exception {
            eq(packets.size(),1);
            eq(PlayLevelInfoPackets.readTickingStep(packets.removeFirst()),ticks);
        }
    }
    private static CompoundTag reply(List<byte[]> packets)throws Exception {
        eq(packets.size(),1);
        var message=PlayChatPresentation.decodeSystem(packets.getFirst());
        eq(message.overlay(),false);
        return (CompoundTag)message.content();
    }
    private static void failure(List<byte[]> packets,String key)throws Exception {
        var root=reply(packets);
        eq(root.children().get("color"),new StringTag("red"));
        var only=(CompoundTag)((ListTag)root.children().get("extra")).elements().getFirst();
        eq(only.children().get("translate"),new StringTag(key));
    }
    private static CommandTreePacket.Node child(CommandTreePacket.Tree t,CommandTreePacket.Node parent,String literal) {
        return parent.children().stream().map(t.nodes()::get).filter(n->n.kind().equals(new CommandTreePacket.Literal(literal)))
                .findFirst().orElseThrow();
    }
    private static void tree()throws Exception {
        var base=StockCommandTree.player(2);
        eq(StockCommandTree.withTickControls(base,2),base);
        var tree=CommandTreePacket.read(CommandTreePacket.write(StockCommandTree.withTickControls(base,3)));
        var tick=child(tree,tree.nodes().get(tree.root()),"tick");
        var step=child(tree,tick,"step");
        eq(step.executable(),true);
        eq(child(tree,step,"stop").executable(),true);
        var argument=(CommandTreePacket.Argument)tree.nodes().get(step.children().getLast()).kind();
        eq(argument.name(),"time");eq(argument.parser(),58);eq(Arrays.toString(argument.properties()),"[1, 0, 0, 0, 1]");
        var rate=child(tree,tick,"rate");
        var speed=(CommandTreePacket.Argument)tree.nodes().get(rate.children().getFirst()).kind();
        eq(speed.name(),"rate");eq(speed.parser(),15);
        eq(java.util.HexFormat.of().formatHex(speed.properties()),"033f800000461c4000");
    }
    private static void rate()throws Exception {
        var owner=new Step();
        for(var invalid:List.of("0.99","10000.1","1e1","1f","2 3","NaN","Infinity")){
            eq(owner.run("tick rate "+invalid,3,true),null);
        }
        eq(owner.run("tick rate 1",2,true),null);eq(owner.states.size(),0);eq(owner.rate.rate(),20f);
        var ok=reply(owner.run("tick rate 12.25",3,true));
        eq(ok.children().get("translate"),new StringTag("commands.tick.rate.success"));
        eq(((ListTag)ok.children().get("with")).elements(),List.of(new StringTag("12.3")));
        eq(owner.rate.nanos(),81_632_653L);
        eq(PlayLevelInfoPackets.readTickingState(owner.states.removeFirst()),
                new PlayLevelInfoPackets.TickingState(12.25f,false));
        owner.run("tick freeze",3,false);
        eq(PlayLevelInfoPackets.readTickingState(owner.states.removeFirst()),
                new PlayLevelInfoPackets.TickingState(12.25f,true));
        eq(owner.run("tick rate 10000",4,false),List.of());
        eq(owner.rate.nanos(),100_000L);
        eq(PlayLevelInfoPackets.readTickingState(owner.states.removeFirst()),
                new PlayLevelInfoPackets.TickingState(10000f,true));
        eq(owner.packets.size(),0);eq(owner.states.size(),0);
    }
    public static void main(String[] args)throws Exception {
        tree();
        rate();
        var s=new Step();
        eq(s.run("tick step",2,true),null);
        failure(s.run("tick step",3,false),"commands.tick.step.fail");
        eq(s.packets.size(),0);
        eq(s.run("tick freeze",3,false),List.of());
        eq(s.run("tick step 0",3,true),null);
        eq(s.run("tick step 2147483648",3,true),null);
        eq(s.run("tick step 0.15s now",3,true),null);
        var success=reply(s.run("tick step 0.15s",3,true));
        eq(success.children().get("translate"),new StringTag("commands.tick.step.success"));
        eq(((ListTag)success.children().get("with")).elements(),List.of(new IntTag(3)));
        s.packet(3);
        for(int i=3;i>0;i--){
            s.rate.tick();eq(s.rate.runs(),true);eq(s.rate.snapshot().stepsRemaining(),i-1);
        }
        s.rate.tick();eq(s.rate.runs(),false);
        failure(s.run("tick step stop",3,false),"commands.tick.step.stop.fail");
        eq(s.run("tick step",4,false),List.of());s.packet(1);
        eq(s.run("tick step stop",4,false),List.of());s.packet(0);
        s.rate.tick();eq(s.rate.runs(),false);
        eq(s.run("tick step 2t",3,false),List.of());s.packet(2);
        eq(s.run("tick freeze",3,false),List.of());s.packet(0);
        s.rate.tick();eq(s.rate.runs(),false);
        eq(s.run("tick unfreeze",3,false),List.of());
        s.rate.tick();eq(s.rate.runs(),true);
        eq(s.packets.size(),0);
        System.out.println("live tick step: operator controls, units, packets and exact frozen step count");
    }
}
