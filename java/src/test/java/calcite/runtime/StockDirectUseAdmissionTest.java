package calcite.runtime;

import calcite.game.*;
import calcite.game.PlayerBlockUse.Hand;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.StockItemData;
import java.util.*;
import java.util.function.Consumer;

/** Actual stock inventory/cooldown/player body owner and the direct wire ingress. */
public final class StockDirectUseAdmissionTest {
    private static final String GROUP="minecraft:apple", OFF="minecraft:carrot";
    private static final Stack MAIN=stack(GROUP,3), SECOND=stack(OFF,2);
    private static Stack stack(String group,int count){return new Stack(StockItemData.id(group),count,List.of());}
    private static PreparedCohortService.DirectUseDecision decision(boolean cancel,boolean handled,int ticks){
        return new PreparedCohortService.DirectUseDecision(cancel,handled,ticks);}
    private static void eq(Object actual,Object expected){if(!Objects.equals(actual,expected))throw new AssertionError(actual+" != "+expected);}
    private static final class Owner {
        final StockPlayInventoryOwner inv;
        final StockPlayVitals vitals;
        final List<byte[]> sent=new ArrayList<>(),tracked=new ArrayList<>();
        final LiveStockItemUseWorld world;final PlayItemUseIngress use;final PlayMotionBinding motion;
        LiveStockItemUseWorld.UsePlayer player=new LiveStockItemUseWorld.UsePlayer("minecraft:overworld",1,AuthoritativeMovement.Mode.SURVIVAL,true);
        PreparedCohortService.DirectUseDecision reply=decision(false,false,0);
        Runnable mutation=()->{};boolean listens=true,seenSneaking;int calls;
        Owner()throws Exception{
            var saved=new CompoundTag(Map.of("foodLevel",new IntTag(8)));
            inv=new StockPlayInventoryOwner(saved,0,()->true);inv.ingress().attach();vitals=new StockPlayVitals(saved);
            inv.inventory().setMenuSlot(36,MAIN);inv.inventory().setMenuSlot(45,SECOND);
            world=new LiveStockItemUseWorld(inv,vitals,17,sent::add,null,()->inv.ingress().repair(sent::add),
                    ()->player.mode(),tracked::add);
            world.bindDirectUse(()->listens,()->player,(hand,stack,sneaking)->{
                calls++;seenSneaking=sneaking;mutation.run();return reply;
            });
            var geometry=new MovementCollisionWorld.Geometry(){
                public List<BodyKinematics.Contact> blocks(AuthoritativeMovement.Snapshot s,Aabb a,MovementCollisionWorld.Query q){return List.of();}
                public boolean isAir(AuthoritativeMovement.Snapshot s,BlockPos p){return true;}
            };
            var movement=new AuthoritativeMovement(new MovementCollisionWorld(geometry),new Vec3(.5,64,.5),new AuthoritativeMovement.Angles(0,0));
            movement.markLoaded();motion=new PlayMotionBinding(movement,()->AuthoritativeMovement.Rules.DEFAULT,()->true,true);
            use=new PlayItemUseIngress(world,motion,null);
            use.attach();
        }
        void send(Hand hand)throws Exception{use.receive(PlayItemUsePackets.write(new PlayItemUsePackets.Use(hand==Hand.MAIN?0:1,1,0,0)),null,sent::add,c->true);}
        void advance(int ticks){for(int i=0;i<ticks;i++)use.tick();}
        List<PlayItemUsePackets.Cooldown> cooldowns()throws Exception{
            var result=new ArrayList<PlayItemUsePackets.Cooldown>();
            for(byte[] body:sent)if(name(body).equals("cooldown"))result.add(PlayItemUsePackets.readCooldown(body));
            return result;
        }
        void assertRepair(String group,int ticks)throws Exception{
            int i=0;
            if(ticks>0){eq(cooldowns(),List.of(new PlayItemUsePackets.Cooldown(group,ticks)));eq(name(sent.get(i++)),"cooldown");}
            else eq(cooldowns(),List.of());
            eq(name(sent.get(i)),"set_entity_data");eq(name(sent.get(i+1)),"container_set_content");
            byte[] expected=new PacketWriter().varInt(PacketRegistry.id(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,"set_entity_data"))
                    .varInt(17).u8(8).varInt(0).u8(0).u8(255).toByteArray();
            if(!Arrays.equals(sent.get(i),expected))throw new AssertionError("native caller hand flags differ");
            eq(tracked.size(),0);
        }
    }
    private static String name(byte[] p)throws Exception{return PacketRegistry.name(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,new PacketReader(p).varInt());}
    public static void main(String[] args)throws Exception{
        {
            var o=new Owner();o.reply=decision(true,true,72000);
            o.motion.receiveOnFootInput(PlayHeldInputPackets.write(new PlayHeldInputPackets.Input(PlayerHeldInput.SHIFT)));
            o.send(Hand.MAIN);eq(o.seenSneaking,true);o.assertRepair(GROUP,0);
            o.advance(35);eq(o.inv.held(),MAIN);eq(o.calls,1);eq(o.vitals.status().food(),8);
        }
        {
            var o=new Owner();o.reply=decision(false,true,72000);o.send(Hand.OFF);o.assertRepair(OFF,72000);
            o.send(Hand.OFF);eq(o.calls,1);o.advance(35);eq(o.inv.inventory().menuSlot(45),SECOND);eq(o.vitals.status().food(),8);
        }
        {
            var o=new Owner();o.reply=decision(false,false,2);o.send(Hand.MAIN);
            eq(o.cooldowns(),List.of(new PlayItemUsePackets.Cooldown(GROUP,2)));
            o.advance(o.world.consumable(MAIN).ticks());eq(o.inv.held().count(),2);eq(o.vitals.status().food(),12);
            eq(o.cooldowns(),List.of(new PlayItemUsePackets.Cooldown(GROUP,2),new PlayItemUsePackets.Cooldown(GROUP,0)));
            // A later use without a plugin-supplied group must be allowed to apply its native group.
            o.reply=decision(false,false,72001);o.send(Hand.MAIN);o.advance(o.world.consumable(MAIN).ticks());
            eq(o.inv.held().count(),1);eq(o.vitals.status().food(),16);
            eq(o.cooldowns().size(),2);
        }
        for(int stale=0;stale<5;stale++){
            var o=new Owner();int n=stale;o.reply=decision(false,false,7);
            o.mutation=()->{switch(n){
                case 0->o.inv.inventory().setMenuSlot(36,MAIN); // equal-valued physical replacement advances watched hand epoch
                case 1->o.inv.inventory().setMenuSlot(36,SECOND);
                case 2->o.player=new LiveStockItemUseWorld.UsePlayer("minecraft:the_nether",1,o.player.mode(),true);
                case 3->o.player=new LiveStockItemUseWorld.UsePlayer(o.player.dimension(),2,o.player.mode(),true);
                case 4->o.player=new LiveStockItemUseWorld.UsePlayer(o.player.dimension(),1,AuthoritativeMovement.Mode.CREATIVE,true);
            }};
            o.send(Hand.MAIN);o.assertRepair(GROUP,0);o.advance(36);
            eq(o.vitals.status().food(),8);eq(o.calls,1);
        }
        {
            // Native accepts a cooldown if the hand is unchanged but refuses normal use if the menu identity changed.
            var o=new Owner();o.reply=decision(false,false,7);
            o.mutation=()->{try{eq(o.inv.openTable(()->true,p->{}),true);}catch(Exception failure){throw new AssertionError(failure);}};
            o.send(Hand.OFF);eq(o.cooldowns(),List.of(new PlayItemUsePackets.Cooldown(OFF,7)));
            eq(name(o.sent.get(1)),"set_entity_data");eq(name(o.sent.get(2)),"container_set_content");
            var menu=PlayContainerPackets.readContent(o.sent.get(2),ScalarItemStacks.builtin().stockMapCodec());
            eq(menu.container(),1);eq(name(o.sent.get(3)),"set_player_inventory");
            o.advance(40);eq(o.inv.inventory().menuSlot(45),SECOND);eq(o.vitals.status().food(),8);
        }
        {
            var o=new Owner();o.reply=decision(false,false,7);o.mutation=()->o.player=new LiveStockItemUseWorld.UsePlayer(o.player.dimension(),1,o.player.mode(),false);
            o.send(Hand.MAIN);eq(o.sent.size(),0);eq(o.tracked.size(),0);
        }
        {
            var o=new Owner();o.reply=decision(false,false,2);o.send(Hand.MAIN);o.advance(3);o.reply=decision(false,false,7);
            o.send(Hand.OFF);o.advance(o.world.consumable(MAIN).ticks());eq(o.inv.held().count(),2);eq(o.inv.inventory().menuSlot(45),SECOND);
            eq(o.cooldowns(),List.of(new PlayItemUsePackets.Cooldown(GROUP,2),new PlayItemUsePackets.Cooldown(GROUP,0),
                    new PlayItemUsePackets.Cooldown(OFF,7),new PlayItemUsePackets.Cooldown(OFF,0)));
        }
        {
            var o=new Owner();o.listens=false;o.send(Hand.MAIN);o.advance(o.world.consumable(MAIN).ticks());
            eq(o.calls,0);eq(o.inv.held().count(),2);eq(o.cooldowns(),List.of());
        }
        {
            var o=new Owner();o.reply=decision(false,false,5);o.player=new LiveStockItemUseWorld.UsePlayer(o.player.dimension(),1,AuthoritativeMovement.Mode.SPECTATOR,true);
            o.send(Hand.MAIN);eq(o.calls,0);eq(o.sent.size(),0);
            o.player=new LiveStockItemUseWorld.UsePlayer(o.player.dimension(),1,AuthoritativeMovement.Mode.SURVIVAL,true);
            o.inv.inventory().setMenuSlot(36,null);o.send(Hand.MAIN);eq(o.calls,0);
            o.inv.inventory().setMenuSlot(36,new Stack(StockItemData.id("minecraft:paper"),1,List.of()));o.send(Hand.MAIN);eq(o.calls,0);
        }
        // The generic lifecycle can own a native same-item cooldown component, although
        // the live projection currently refuses such patches and unsupported chorus teleport.
        var saved=new CompoundTag(Map.of("foodLevel",new IntTag(8)));
        var physical=new PlayerInventory<Stack>();var vitals=new StockPlayVitals(saved);
        var patched=new Stack(MAIN.item(),3,List.of(new Change(Component.USE_COOLDOWN,new StockItemUseData.Cooldown(5F,GROUP))));
        physical.setMenuSlot(36,patched);var clock=new ItemCooldowns();var notifications=new ArrayList<Integer>();var charge=new int[]{2};
        var generic=new StockItemUseWorld(physical,()->0){
            public PlayerStatus status(){return vitals.status();}
            public PlayerEffects<Stack> effects(){return vitals.effects().chain();}
            public PlayerEffects.State effectState(){return vitals.effects();}
            public ItemCooldowns cooldowns(){return clock;}
            public java.util.random.RandomGenerator random(){return new Random(1);}
            public boolean spectator(){return false;}public boolean infiniteMaterials(){return false;}
            public boolean invulnerable(){return false;}
            public boolean listensForDirectUse(){return true;}
            public PlayerItemUse.UseAdmission beforeDirectUse(Hand hand,Stack stack,boolean sneak){
                if(charge[0]>0){clock.add(GROUP,charge[0]);cooldownStarted(GROUP,charge[0]);return new PlayerItemUse.UseAdmission(true,GROUP);}
                return PlayerItemUse.UseAdmission.ALLOW;
            }
            public void cooldownStarted(String group,int ticks){eq(group,GROUP);notifications.add(ticks);}
        };
        var genericUse=new PlayerItemUse<>(generic);genericUse.start(Hand.MAIN);
        for(int i=0;i<generic.consumable(patched).ticks();i++){clock.tick();genericUse.tick();}
        eq(notifications,List.of(2));eq(physical.menuSlot(36).count(),2);eq(clock.isOnCooldown(GROUP),false);
        charge[0]=0;genericUse.start(Hand.MAIN);
        for(int i=0;i<generic.consumable(patched).ticks();i++){clock.tick();genericUse.tick();}
        eq(notifications,List.of(2,100));eq(physical.menuSlot(36).count(),1);
        System.out.println("stock direct item use: exact native cancel/handled caller repair, zero/2/7/72000/72001 ticks; expiry consumed once; stale hand/epoch/dimension/teleport/mode/menu/departure refused; active use retains own charge; spectator/empty/no listener controls; generic same-group suppression after expiry and later native cooldown");
    }
}
