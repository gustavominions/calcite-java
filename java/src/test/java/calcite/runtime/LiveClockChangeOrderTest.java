package calcite.runtime;

import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.PlayChatPresentation;
import calcite.wire.PlayLevelInfoPackets;
import calcite.wire.NbtCodec.*;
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

public final class LiveClockChangeOrderTest {
    private static final String OVERWORLD="minecraft:overworld", NETHER="minecraft:the_nether", END="minecraft:the_end";
    private static final List<String> DIMS=List.of(OVERWORLD,NETHER,END);
    private static final long AGE=5_000_000_019L;

    private static final class Owner implements PreparedCohortService.TicketedWorld,PreparedCohortService.CommandAccess {
        final TicketedStockWorld.Timeline timeline;
        final PinnedVanillaRegistrySnapshot registry;
        final List<String> trace=new ArrayList<>();
        final List<byte[]> updates=new ArrayList<>();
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
        @Override public TicketedStockLevel level(){throw new AssertionError("no live chunk owner needed");}
        @Override public void tick(){throw new AssertionError("both edits are in one turn");}
        @Override public void close(){}
        @Override public boolean give(List<java.util.UUID> players,Stack stack,int count){throw new AssertionError("not a give");}
        @Override public ClockChange changeClock(String name,boolean add,int amount){
            return timeline.change(name,add,amount);
        }
        @Override public void publishClockChanges()throws IOException {
            var batch=timeline.drain(registry,DIMS);
            if(!batch.keySet().equals(java.util.Set.of(OVERWORLD,NETHER)))
                throw new AssertionError("incorrect clock audience "+batch.keySet());
            eq(HexFormat.of().formatHex(batch.get(OVERWORLD)),HexFormat.of().formatHex(batch.get(NETHER)));
            updates.add(batch.get(OVERWORLD));
            trace.add("clock");
        }
        void command(String command,boolean feedback)throws IOException {
            var edit=StockPlayerCommands.timeEdit(command,2).orElseThrow();
            var clock=timeline.clocks.global().clocks().stream().filter(c->c.name().equals(OVERWORLD)).findFirst();
            var reply=StockPlayerCommands.applyTimeEdit(edit,clock,OVERWORLD,this,this,feedback);
            if(!reply.isEmpty()){
                var message=(CompoundTag)PlayChatPresentation.decodeSystem(reply.getFirst()).content();
                trace.add(((StringTag)message.children().get("translate")).value());
            }
        }
    }

    private static void eq(Object actual,Object expected){
        if(!Objects.equals(actual,expected))throw new AssertionError(actual+" != "+expected);
    }
    public static void main(String[] args)throws Exception {
        var registry=PinnedVanillaRegistrySnapshot.load(Path.of(args[0]));
        eq(registry.networkId("minecraft:world_clock",OVERWORLD).orElseThrow(),0);
        var owner=new Owner(registry);
        eq(StockPlayerCommands.timeEdit("time add 5",1),Optional.empty());
        owner.command("time add 5",true);
        owner.command("time set 100",true);
        owner.command("time set 100",true);
        owner.command("time add 1",false);
        eq(owner.trace,List.of("clock","commands.time.set.absolute","clock","commands.time.set.absolute",
                "commands.time.set.already_at_time","clock"));
        eq(owner.updates.size(),3);
        eq(HexFormat.of().formatHex(owner.updates.get(0)),"74000000012a05f21301002f3f4000003f000000");
        eq(HexFormat.of().formatHex(owner.updates.get(1)),"74000000012a05f213010064000000003f000000");
        eq(PlayLevelInfoPackets.readTime(owner.updates.get(2)),
                new PlayLevelInfoPackets.Time(AGE,List.of(new PlayLevelInfoPackets.Clock(0,101,0,0.5f))));
        eq(owner.timeline.drain(registry,DIMS),Map.of());
        eq(owner.timeline.time(registry,OVERWORLD).clocks().size(),2);
        eq(owner.timeline.time(registry,END).clocks().getLast().totalTicks(),900L);
        System.out.println("live clock edits: separate pinned packets before feedback, no global frame in override");
    }
}
