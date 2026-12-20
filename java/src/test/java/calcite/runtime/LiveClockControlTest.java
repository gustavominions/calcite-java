package calcite.runtime;

import calcite.wire.CommandTreePacket;
import calcite.wire.NbtCodec.*;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.PlayChatPresentation;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.command.StockCommandTree;
import calcite.world.LevelData;
import calcite.world.SavedWorldClocks;
import calcite.world.SavedWorldStart;
import calcite.world.WorldClockBanks;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public final class LiveClockControlTest {
    private static final String OVERWORLD="minecraft:overworld",NETHER="minecraft:the_nether",END="minecraft:the_end";
    private static final long AGE=5_000_000_019L;
    private static final class Owner implements PreparedCohortService.TicketedWorld,PreparedCohortService.CommandAccess {
        final TicketedStockWorld.Timeline timeline;
        final PinnedVanillaRegistrySnapshot registry;
        final List<String> trace=new ArrayList<>();
        final List<String> packets=new ArrayList<>();
        Owner(PinnedVanillaRegistrySnapshot registry)throws IOException {
            this.registry=registry;
            var metadata=LevelData.parse(new CompoundTag(Map.of("Time",new LongTag(AGE))));
            var global=SavedWorldClocks.load(Optional.of(new CompoundTag(Map.of("overworld",
                    new CompoundTag(Map.of("total_ticks",new LongTag(42),"partial_tick",new FloatTag(0.75f),
                            "rate",new FloatTag(0.5f)))))));
            var local=SavedWorldClocks.load(Optional.empty()).withTime(END,900,true);
            timeline=new TicketedStockWorld.Timeline(new SavedWorldStart.StockClockStart(metadata,
                    new WorldClockBanks(global,Map.of(END,local)),true));
        }
        @Override public TicketedStockLevel level(){throw new AssertionError("no live chunks needed");}
        @Override public void tick(){throw new AssertionError("tick timing is explicit in the owner trace");}
        @Override public void close(){}
        @Override public boolean give(List<java.util.UUID> peers,Stack item,int count){throw new AssertionError("not give");}
        @Override public boolean pauseClock(String name,boolean paused){return timeline.pause(name,paused);}
        @Override public boolean rateClock(String name,float rate){return timeline.rate(name,rate);}
        @Override public void publishClockChanges()throws IOException {
            var batch=timeline.drain(registry,List.of(OVERWORLD,NETHER,END));
            eq(batch.keySet(),java.util.Set.of(OVERWORLD,NETHER));
            var body=HexFormat.of().formatHex(batch.get(OVERWORLD));
            eq(HexFormat.of().formatHex(batch.get(NETHER)),body);
            packets.add(body);
            trace.add("clock");
        }
        SavedWorldClocks.Clock clock(){return timeline.clocks.global().clocks().getFirst();}
        void command(String text,boolean feedback,boolean defaultClock)throws IOException {
            var control=StockPlayerCommands.timeControl(text,2).orElseThrow();
            var clock=defaultClock?Optional.of(clock()):Optional.<SavedWorldClocks.Clock>empty();
            var response=StockPlayerCommands.applyTimeControl(control,clock,defaultClock?OVERWORLD:NETHER,
                    this,this,feedback);
            if(response.isEmpty())return;
            var root=(CompoundTag)PlayChatPresentation.decodeSystem(response.getFirst()).content();
            boolean failed=root.children().get("color")!=null;
            if(failed){
                eq(root.children().get("color"),new StringTag("red"));
                root=(CompoundTag)((ListTag)root.children().get("extra")).elements().getFirst();
            }
            trace.add(((StringTag)root.children().get("translate")).value());
        }
    }
    private static void eq(Object actual,Object expected){
        if(!Objects.equals(actual,expected))throw new AssertionError(actual+" != "+expected);
    }
    private static CommandTreePacket.Node child(CommandTreePacket.Tree tree,CommandTreePacket.Node node,String name) {
        return node.children().stream().map(tree.nodes()::get)
                .filter(n->n.kind().equals(new CommandTreePacket.Literal(name))).findFirst().orElseThrow();
    }
    private static void authority()throws IOException {
        eq(StockPlayerCommands.timeControl("time pause",1),Optional.empty());
        eq(StockPlayerCommands.timeControl("time resume",5),Optional.empty());
        eq(StockPlayerCommands.timeControl("time rate 2",0),Optional.empty());
        for(String invalid:List.of("0","0.000001","1000.1","NaN","1e2","2 3"))
            eq(StockPlayerCommands.timeControl("time rate "+invalid,2),Optional.empty());
        eq(StockPlayerCommands.timeControl("time rate 0.00001",2),Optional.of(new StockPlayerCommands.TimeRate(0.00001f)));
        eq(StockPlayerCommands.timeControl("time rate 1000",4),Optional.of(new StockPlayerCommands.TimeRate(1000f)));
        eq(StockPlayerCommands.timeControl("time of overworld pause",4),Optional.empty());
        var tree=CommandTreePacket.read(CommandTreePacket.write(StockCommandTree.player(2)));
        var time=child(tree,tree.nodes().get(tree.root()),"time");
        eq(child(tree,time,"pause").executable(),true);
        eq(child(tree,time,"resume").executable(),true);
        var rate=child(tree,time,"rate");
        var arg=(CommandTreePacket.Argument)tree.nodes().get(rate.children().getFirst()).kind();
        eq(arg.parser(),15);
        eq(HexFormat.of().formatHex(arg.properties()),"033727c5ac447a0000");
    }
    public static void main(String[] args)throws Exception {
        authority();
        var registry=PinnedVanillaRegistrySnapshot.load(Path.of(args[0]));
        var owner=new Owner(registry);
        owner.command("time pause",true,true);
        owner.command("time pause",false,true);
        eq(owner.clock(),new SavedWorldClocks.Clock(OVERWORLD,42,.75f,.5f,true));
        owner.timeline.advance(false,ignored->{throw new AssertionError("a frozen game must not tick");});
        eq(owner.timeline.gameTime,AGE);
        owner.timeline.advance(true,ignored->{});
        eq(owner.timeline.gameTime,AGE+1);
        eq(owner.clock(),new SavedWorldClocks.Clock(OVERWORLD,42,.75f,.5f,true));
        eq(owner.timeline.clocks.global().clocks().getLast().totalTicks(),1L);
        owner.command("time rate 1.5",false,true);
        eq(owner.clock(),new SavedWorldClocks.Clock(OVERWORLD,42,.75f,1.5f,true));
        owner.command("time rate 1.5",false,true);
        owner.command("time resume",true,true);
        owner.command("time resume",true,true);
        owner.command("time pause",true,false);
        owner.timeline.advance(true,ignored->{});
        eq(owner.timeline.gameTime,AGE+2);
        eq(owner.clock(),new SavedWorldClocks.Clock(OVERWORLD,44,.25f,1.5f,false));
        eq(owner.timeline.time(registry,END).clocks().getLast().totalTicks(),902L);
        eq(owner.trace,List.of("clock","commands.time.pause","commands.time.pause.already_paused","clock",
                "commands.time.rate.already_same","clock","commands.time.resume","commands.time.resume.already_running",
                "commands.time.no_default_clock"));
        eq(owner.packets,List.of("74000000012a05f21301002a3f40000000000000",
                "74000000012a05f21401002a3f40000000000000","74000000012a05f21401002a3f4000003fc00000"));
        System.out.println("live clock controls: native one-clock packets, permission, freeze, pause and resume");
    }
}
