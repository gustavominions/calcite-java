package calcite.world;

import calcite.runtime.*;
import calcite.wire.*;
import java.nio.file.*;
import java.util.*;

public final class LiveClientRuleOwnerTest {
    private static void eq(Object actual,Object expected){
        if(!Objects.equals(actual,expected))throw new AssertionError(actual+" != "+expected);
    }
    private static final class Access implements PreparedCohortService.CommandAccess {
        final TicketedStockWorld.MultiDimension world;
        final List<String> order=new ArrayList<>();
        final List<StockGameRuleCommands.ClientChange> changes=new ArrayList<>();
        Access(TicketedStockWorld.MultiDimension world){this.world=world;}
        public boolean give(List<UUID> peers,ScalarItemStacks.Stack stack,int count){throw new AssertionError("not a give");}
        @Override public void publishGameRuleChanges(){
            order.add("game rules");changes.addAll(world.drainClientRuleUpdates());
        }
        @Override public void notifyAdmins(UUID id,byte[] packet){order.add("admin");}
    }
    private static List<byte[]> command(TicketedStockWorld.MultiDimension world,Access access,
            String cmd,int permission,boolean feedback)throws Exception {
        var player=new PreparedCohortService.Player(new UUID(3,4),"fixture",71,"minecraft:overworld",null,0,20,5,0,20);
        return StockGameRuleCommands.execute(cmd,permission,feedback,player,world,access,world.stockGameRules()).orElse(null);
    }
    public static void main(String[] args)throws Exception {
        var dir=Files.createTempDirectory("client-rule-owner");
        try{
            SavedWorldStartTest.setUp(dir);
            try(var save=SavedWorldStart.open(dir);var owner=StockClockAliasSaveTest.openRealms(dir,save)){
                var rules=save.stockGameRules();
                rules.set("reduced_debug_info",0);
                rules.set("immediate_respawn",0);
                rules.set("limited_crafting",0);
                owner.bindRules(rules);
                var access=new Access(owner);
                eq(command(owner,access,"gamerule reduced_debug_info true",1,true),null);
                eq(rules.value("reduced_debug_info"),0);
                eq(owner.drainClientRuleUpdates(),List.of());
                // A console/function owner edit queues the same packet as the live player command.
                eq(owner.setGameRule("reduced_debug_info",1),true);
                eq(owner.setGameRule("reduced_debug_info",1),false);
                eq(command(owner,access,"gamerule immediate_respawn true",2,true).size(),1);
                eq(access.order,List.of("game rules","admin"));
                eq(command(owner,access,"gamerule minecraft:limited_crafting true",2,false),List.of());
                eq(access.order,List.of("game rules","admin","game rules"));
                eq(owner.drainClientRuleUpdates(),List.of());
                eq(rules.value("reduced_debug_info"),1);
                eq(rules.value("immediate_respawn"),1);
                eq(rules.value("limited_crafting"),1);
                eq(access.changes.size(),3);
                // These are own-player debug events (22), then dimension-independent game
                // events 11 and 12. IDs and floats are decoded from the actual packet bytes.
                for(int entity:new int[]{71,1098}){
                    eq(PlayJoinBootstrap.readEntityEvent(access.changes.get(0).packetFor(entity)),
                            new PlayJoinBootstrap.EntityEvent(entity,(byte)22));
                    eq(PlayLevelInfoPackets.readGameEvent(access.changes.get(1).packetFor(entity)),
                            new PlayLevelInfoPackets.GameEvent(11,1));
                    eq(PlayLevelInfoPackets.readGameEvent(access.changes.get(2).packetFor(entity)),
                            new PlayLevelInfoPackets.GameEvent(12,1));
                }
                access.order.clear();access.changes.clear();
                command(owner,access,"gamerule immediate_respawn",2,true);
                command(owner,access,"gamerule immediate_respawn true",2,true);
                eq(owner.drainClientRuleUpdates(),List.of());eq(access.order,List.of());
                eq(command(owner,access,"gamerule immediate_respawn incorrect",2,true),null);
                eq(owner.setGameRule("reduced_debug_info",0),true);
                eq(owner.setGameRule("random_tick_speed",7),true);
                eq(owner.setGameRule("immediate_respawn",0),true);
                eq(owner.setGameRule("limited_crafting",0),true);
                // Do not coalesce transitions; receiving clients observe the complete order.
                eq(owner.setGameRule("reduced_debug_info",1),true);
                var pending=owner.drainClientRuleUpdates();eq(pending.size(),4);
                for(int entity:new int[]{71,1098}){
                    eq(PlayJoinBootstrap.readEntityEvent(pending.get(0).packetFor(entity)),
                            new PlayJoinBootstrap.EntityEvent(entity,(byte)23));
                    eq(PlayLevelInfoPackets.readGameEvent(pending.get(1).packetFor(entity)),
                            new PlayLevelInfoPackets.GameEvent(11,0));
                    eq(PlayLevelInfoPackets.readGameEvent(pending.get(2).packetFor(entity)),
                            new PlayLevelInfoPackets.GameEvent(12,0));
                    eq(PlayJoinBootstrap.readEntityEvent(pending.get(3).packetFor(entity)),
                            new PlayJoinBootstrap.EntityEvent(entity,(byte)22));
                }
                eq(owner.drainClientRuleUpdates(),List.of());
                eq(rules.value("reduced_debug_info"),1);
                eq(rules.value("immediate_respawn"),0);
                eq(rules.value("limited_crafting"),0);
            }
        }finally{
            try(var files=Files.walk(dir)){
                for(var path:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(path);
            }
        }
        System.out.println("actual live world client rule owner: 7 ordered changes, own debug event for 2 recipients, exact game events, query/no-op/permission gates");
    }
}
