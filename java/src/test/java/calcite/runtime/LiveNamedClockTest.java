package calcite.runtime;

import calcite.command.StockCommandTree;
import calcite.wire.CommandTreePacket;
import calcite.wire.NbtCodec.*;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.PlayChatPresentation;
import calcite.wire.ScalarItemStacks.Stack;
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

public final class LiveNamedClockTest {
    private static final String OVERWORLD="minecraft:overworld",NETHER="minecraft:the_nether",END="minecraft:the_end";
    private static final class Owner implements PreparedCohortService.TicketedWorld,PreparedCohortService.CommandAccess {
        final PinnedVanillaRegistrySnapshot registry;
        final TicketedStockWorld.Timeline timeline;
        final List<String> packets=new ArrayList<>();
        final List<String> trace=new ArrayList<>();
        boolean missingOwner;
        Owner(PinnedVanillaRegistrySnapshot registry)throws IOException {
            this.registry=registry;
            var metadata=LevelData.parse(new CompoundTag(Map.of("Time",new LongTag(5_000_000_019L))));
            var clocks=SavedWorldClocks.load(Optional.empty());
            this.timeline=new TicketedStockWorld.Timeline(new SavedWorldStart.StockClockStart(metadata,
                    new WorldClockBanks(clocks.withTime(END,100,true),Map.of(END,clocks.withTime(END,900,true))),true));
        }
        @Override public Optional<SavedWorldClocks.Clock> commandClock(String dimension,String name,boolean global){
            eq(dimension,END);
            if(global&&missingOwner)return Optional.empty();
            var bank=global?timeline.clocks.global():timeline.clocks.effective(dimension);
            return bank.clocks().stream().filter(c->c.name().equals(name)).findFirst();
        }
        @Override public TicketedStockLevel level(){throw new AssertionError("named clock owner does not need chunks");}
        @Override public void tick(){throw new AssertionError("same-turn commands");}
        @Override public void close(){}
        @Override public boolean give(List<java.util.UUID> peers,Stack stack,int count){throw new AssertionError("not give");}
        @Override public ClockChange changeClock(String name,boolean add,int amount){return timeline.change(name,add,amount);}
        @Override public boolean pauseClock(String name,boolean pause){return timeline.pause(name,pause);}
        @Override public void publishClockChanges()throws IOException {
            var delta=timeline.drain(registry,List.of(OVERWORLD,NETHER,END));
            eq(delta.keySet(),java.util.Set.of(OVERWORLD,NETHER));
            var hex=HexFormat.of().formatHex(delta.get(OVERWORLD));
            eq(HexFormat.of().formatHex(delta.get(NETHER)),hex);
            packets.add(hex);
            trace.add("clock");
        }
        Optional<CompoundTag> command(String input,int permission)throws IOException {
            var response=StockPlayerCommands.namedTime(input,permission,true,END,registry,this,this);
            if(response.isEmpty()||response.orElseThrow().isEmpty())return Optional.empty();
            var root=(CompoundTag)PlayChatPresentation.decodeSystem(response.orElseThrow().getFirst()).content();
            if(root.children().get("color")!=null){
                eq(root.children().get("color"),new StringTag("red"));
                root=(CompoundTag)((ListTag)root.children().get("extra")).elements().getFirst();
            }
            trace.add(((StringTag)root.children().get("translate")).value());
            return Optional.of(root);
        }
    }

    private static void eq(Object actual,Object expected) {
        if(!Objects.equals(actual,expected))throw new AssertionError(actual+" != "+expected);
    }
    private static Tag unwrap(Tag value){
        return value instanceof CompoundTag map&&map.children().containsKey("")?map.children().get(""):value;
    }
    private static List<Tag> args(CompoundTag node) {
        return ((ListTag)node.children().get("with")).elements().stream().map(LiveNamedClockTest::unwrap).toList();
    }
    private static void tree()throws IOException {
        eq(StockCommandTree.player(1).nodes().stream().anyMatch(n->n.kind() instanceof CommandTreePacket.Argument a&&a.name().equals("clock")),false);
        var tree=CommandTreePacket.read(CommandTreePacket.write(StockCommandTree.player(2)));
        var resource=tree.nodes().stream().filter(n->n.kind() instanceof CommandTreePacket.Argument a&&a.name().equals("clock"))
                .findFirst().orElseThrow();
        var argument=(CommandTreePacket.Argument)resource.kind();
        eq(argument.parser(),43);
        eq(HexFormat.of().formatHex(argument.properties()),"156d696e6563726166743a776f726c645f636c6f636b");
        eq(resource.children().stream().map(tree.nodes()::get).map(n->((CommandTreePacket.Literal)n.kind()).name()).toList(),
                List.of("set","add","pause","resume","rate","query"));
    }
    public static void main(String[] args)throws Exception {
        tree();
        var registry=PinnedVanillaRegistrySnapshot.load(Path.of(args[0]));
        eq(registry.verifiedExport(),true);
        eq(registry.networkId("minecraft:world_clock",END).orElseThrow(),1);
        var owner=new Owner(registry);
        eq(owner.command("time of the_end add 7",1),Optional.empty());
        eq(owner.command("time of Minecraft:the_end add 7",4),Optional.empty());
        eq(owner.command("time of minecraft:the_end query gametime",4),Optional.empty());
        eq(owner.command("time of minecraft:the_end set unknown-marker",4),Optional.empty());
        var unknown=owner.command("time of custom:the_end add 7",2).orElseThrow();
        eq(unknown.children().get("translate"),new StringTag("argument.resource.not_found"));
        eq(args(unknown),List.of(new StringTag("custom:the_end"),new StringTag("minecraft:world_clock")));
        owner.missingOwner=true;
        var missing=owner.command("time of the_end add 7",2).orElseThrow();
        eq(missing.children().get("translate"),new StringTag("commands.time.no_default_clock"));
        owner.missingOwner=false;
        eq(owner.packets.size(),0);
        owner.trace.clear();
        eq(args(owner.command("time of the_end query time",2).orElseThrow()),List.of(new StringTag(END),new LongTag(900)));
        eq(args(owner.command("time of minecraft:the_end add 7",2).orElseThrow()),List.of(new StringTag(END),new LongTag(107)));
        eq(args(owner.command("time of :the_end query time",2).orElseThrow()),List.of(new StringTag(END),new LongTag(900)));
        owner.command("time of :the_end pause",2);
        owner.command("time of the_end pause",2);
        eq(owner.trace,List.of("commands.time.query.absolute","clock","commands.time.set.absolute",
                "commands.time.query.absolute","clock","commands.time.pause","commands.time.pause.already_paused"));
        eq(owner.packets,List.of("74000000012a05f21301016b000000003f800000","74000000012a05f21301016b0000000000000000"));
        eq(owner.timeline.clocks.global().clocks().getLast(),new SavedWorldClocks.Clock(END,107,0,1,true));
        eq(owner.timeline.clocks.effective(END).clocks().getLast(),new SavedWorldClocks.Clock(END,900,0,1,false));
        System.out.println("live named clock: verified aliases, local reads, global writes and refusal without owner");
    }
}
