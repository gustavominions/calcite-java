package calcite.world;

import calcite.runtime.*;
import calcite.wire.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;

public final class LiveAdvanceTimeRuleOwnerTest {
    private static final String HOME="minecraft:overworld",DEEP="fixture:deep",END="minecraft:the_end";
    private static void eq(Object actual,Object expected){if(!Objects.equals(actual,expected))throw new AssertionError(actual+" != "+expected);}
    private static void check(boolean value,String why){if(!value)throw new AssertionError(why);}
    private static final class Access implements PreparedCohortService.CommandAccess {
        final TicketedStockWorld.MultiDimension world;
        final PinnedVanillaRegistrySnapshot registry;
        final List<String> order=new ArrayList<>();
        Map<String,List<byte[]>> packets=Map.of();
        Access(TicketedStockWorld.MultiDimension world,PinnedVanillaRegistrySnapshot registry){this.world=world;this.registry=registry;}
        public boolean give(List<UUID> peers,ScalarItemStacks.Stack stack,int count){throw new AssertionError("not a give");}
        @Override public void publishClockChanges()throws IOException{
            order.add("clock");
            // Same two ordered owner drains that PreparedCohortService uses.
            var combined=new LinkedHashMap<String,List<byte[]>>();
            for(var row:world.drainClockUpdates(registry).entrySet())combined.put(row.getKey(),new ArrayList<>(List.of(row.getValue())));
            for(var row:world.drainPluginClocks(registry).entrySet())combined.computeIfAbsent(row.getKey(),k->new ArrayList<>()).addAll(row.getValue());
            packets=Map.copyOf(combined);
        }
        @Override public void notifyAdmins(UUID id,byte[] packet){order.add("admin");}
        List<PlayLevelInfoPackets.Time> times(String dimension)throws Exception{
            var times=new ArrayList<PlayLevelInfoPackets.Time>();
            for(byte[] packet:packets.getOrDefault(dimension,List.of()))times.add(PlayLevelInfoPackets.readTime(packet));
            return times;
        }
    }
    private static List<byte[]> command(TicketedStockWorld.MultiDimension world,Access access,String cmd,int permission,boolean feedback)throws Exception{
        var player=new PreparedCohortService.Player(new UUID(3,4),"fixture",1,DEEP,null,0,20,5,0,20);
        return StockGameRuleCommands.execute(cmd,permission,feedback,player,world,access,world.stockGameRules()).orElse(null);
    }
    public static void main(String[] args)throws Exception{
        String exported=System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
        var registry=exported==null?ClockRuleSnapshotFixture.make():PinnedVanillaRegistrySnapshot.load(Path.of(exported));
        var dir=Files.createTempDirectory("advance-time-owner");
        try{
            SavedWorldStartTest.setUp(dir);
            try(var save=SavedWorldStart.open(dir);var owner=StockClockAliasSaveTest.openRealms(dir,save)){
                var rules=save.stockGameRules();rules.set("advance_time",1);owner.bindRules(rules);
                owner.changeClock(HOME,false,1234);
                owner.changeClock(END,false,77);
                owner.pauseClock(HOME,false);
                owner.pauseClock(END,true);
                owner.rateClock(HOME,.5f);
                owner.drainClockUpdates(registry);
                // Real existing per-world clock owner queues its single update first.
                owner.pluginClock(HOME).orElseThrow().set(500);
                long age=owner.gameTime();
                var access=new Access(owner,registry);
                eq(command(owner,access,"gamerule advance_time false",1,true),null);
                check(rules.flag("advance_time"),"unauthorized command edited rule");
                eq(access.order,List.of());
                var reply=command(owner,access,"gamerule advance_time false",2,true);
                check(reply!=null&&reply.size()==1,"missing command feedback");
                eq(access.order,List.of("clock","admin"));
                check(!rules.flag("advance_time"),"rule wasn't held by world owner");
                int homeId=registry.networkId("minecraft:world_clock",HOME).orElseThrow();
                int endId=registry.networkId("minecraft:world_clock",END).orElseThrow();
                var home=access.times(HOME);var deep=access.times(DEEP);
                eq(home.size(),2);eq(deep.size(),1);
                eq(home.getFirst(),new PlayLevelInfoPackets.Time(age,List.of(new PlayLevelInfoPackets.Clock(homeId,500,0,.5f))));
                eq(home.getLast(),new PlayLevelInfoPackets.Time(age,List.of(
                        new PlayLevelInfoPackets.Clock(homeId,500,0,0),new PlayLevelInfoPackets.Clock(endId,77,0,0))));
                eq(deep.getFirst(),new PlayLevelInfoPackets.Time(age,List.of(
                        new PlayLevelInfoPackets.Clock(homeId,1234,0,0),new PlayLevelInfoPackets.Clock(endId,77,0,0))));
                eq(owner.time(registry,HOME,home.getLast()),home.getLast());
                eq(owner.time(registry,DEEP,deep.getFirst()),deep.getFirst());
                eq(owner.drainPluginClocks(registry),Map.of());eq(owner.drainClockUpdates(registry),Map.of());

                access.order.clear();
                eq(command(owner,access,"gamerule advance_time true",2,false),List.of());
                eq(access.order,List.of("clock"));
                check(rules.flag("advance_time"),"rule wasn't resumed");
                eq(access.times(HOME),List.of(new PlayLevelInfoPackets.Time(age,List.of(
                        new PlayLevelInfoPackets.Clock(homeId,500,0,.5f),new PlayLevelInfoPackets.Clock(endId,77,0,0)))));
                eq(access.times(DEEP),List.of(new PlayLevelInfoPackets.Time(age,List.of(
                        new PlayLevelInfoPackets.Clock(homeId,1234,0,.5f),new PlayLevelInfoPackets.Clock(endId,77,0,0)))));
                // Same value, query and unrelated rule must not create a clock notice.
                access.order.clear();
                command(owner,access,"gamerule advance_time true",2,true);
                command(owner,access,"gamerule advance_time",2,true);
                command(owner,access,"gamerule random_tick_speed 7",2,true);
                eq(access.order,List.of("admin"));
                eq(owner.drainPluginClocks(registry),Map.of());eq(owner.drainClockUpdates(registry),Map.of());
                eq(owner.gameTime(),age); // neither a rule set nor a packet publication advances time.
            }
        }finally{try(var files=Files.walk(dir)){for(var path:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(path);}}
        System.out.println("actual shared/override advance_time rule owner: ordered prior plugin update + two full banks before feedback, pause/rate preservation, no-op/permission gates");
    }
}
