package calcite.runtime;

import calcite.game.Aabb;
import calcite.game.BodyKinematics;
import calcite.game.ExperienceOrb;
import calcite.game.PlayerInventory;
import calcite.game.Vec3;
import calcite.wire.PlayEntityPackets;
import calcite.wire.PlayContainerPackets;
import calcite.wire.PlayStatsPackets;
import calcite.wire.ScalarItemStacks;
import calcite.wire.PlayItemEntityPackets;
import calcite.wire.PlayItemEntityPackets.Take;
import calcite.wire.ProtocolException;
import calcite.wire.ScalarItemStacks.Change;
import calcite.wire.ScalarItemStacks.Component;
import calcite.wire.ScalarItemStacks.NumberValue;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.ChunkPos;
import calcite.world.ItemEntityAnvil;
import calcite.world.StockItemData;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

public final class LiveItemPickupPresentationTest {
    private static final Vec3 POSITION=new Vec3(.5,64,.5),ZERO=new Vec3(0,0,0);
    private static final Aabb CONTACT=new Aabb(-1,63,-1,2,66,2);
    private static final UUID PLAYER=new UUID(7,2);
    private static final int COLLECTOR=130;

    public static void main(String[] args)throws Exception{
        List<byte[]> original;
        try(var r=new BufferedReader(new InputStreamReader(Objects.requireNonNull(
                LiveItemPickupPresentationTest.class.getResourceAsStream("/wire/item-pickup-779.hex")),StandardCharsets.US_ASCII))){
            original=r.lines().map(HexFormat.of()::parseHex).toList();
        }
        var directory=Files.createTempDirectory("calcite-item-pickup-wire");
        try{
            var ids=new AtomicInteger(299);
            var world=new LiveItemEntities(new EmptyLevel(),new ItemEntityAnvil(directory),ids::incrementAndGet,
                    ()->new UUID(17,ids.get()));
            var viewer=new LiveItemTracker(1,64);
            var paired=new LiveItemTracker(1,64);
            var laterViewer=new LiveItemTracker(1,64);
            var inventory=new PlayerInventory<Stack>();
            var apple=new Stack(StockItemData.id("minecraft:apple"),3,List.of());
            var first=world.drop(null,apple,POSITION,ZERO,0).orElseThrow();
            equal(first.entity(),300);
            equal(viewer.refresh(world.views(),world.pickups(),POSITION,p->true).size(),2);
            equal(paired.refresh(world.views(),world.pickups(),POSITION,p->true).size(),2);
            equal(world.pickup(PLAYER,COLLECTOR,CONTACT,inventory,0),3);
            equal(inventory.slot(0,0),apple);
            checkPickup(viewer.refresh(world.views(),world.pickups(),POSITION,p->true),original.get(0),new Take(300,130,3));
            checkPickup(paired.refresh(world.views(),world.pickups(),POSITION,p->true),original.get(0),new Take(300,130,3));
            equal(laterViewer.refresh(world.views(),world.pickups(),POSITION,p->true).size(),0);
            equal(viewer.refresh(world.views(),world.pickups(),POSITION,p->true).size(),0);

            var next=world.drop(null,new Stack(apple.item(),2,List.of()),POSITION,ZERO,0).orElseThrow();
            equal(next.entity(),301);
            equal(viewer.refresh(world.views(),world.pickups(),POSITION,p->true).size(),2);
            equal(paired.refresh(world.views(),world.pickups(),POSITION,p->true).size(),2);
            fillWithRoomForOne(inventory,apple.item());
            equal(world.pickup(PLAYER,COLLECTOR,CONTACT,inventory,0),1);
            equal(inventory.slot(0,0).count(),64);
            equal(world.views().getFirst().stack().count(),1);
            equal(world.pickups().size(),1);
            equal(viewer.refresh(world.views(),world.pickups(),POSITION,p->true).size(),0);
            equal(paired.refresh(world.views(),world.pickups(),POSITION,p->true).size(),0);
            var late=laterViewer.refresh(world.views(),world.pickups(),POSITION,p->true);
            equal(late.size(),2);
            exact(late.getLast(),PlayItemEntityPackets.metadata(next.entity(),next.stack()));
            equal(laterViewer.refresh(world.views(),world.pickups(),POSITION,p->true).size(),0);
            inventory.setSlot(1,0,null);
            equal(world.pickup(PLAYER,COLLECTOR,CONTACT,inventory,0),1);
            for(var seen:List.of(viewer,paired,laterViewer))
                checkPickup(seen.refresh(world.views(),world.pickups(),POSITION,p->true),original.get(1),new Take(301,130,1));

            checkInsertionOrder(world,apple.item());
            checkCollectorMenu(world,apple.item());
            checkMergeAfterPartial(world,apple);

            exact(LiveOrbTracker.take(701,130),original.get(2));
            for(byte[] fixture:original){
                for(int n=0;n<fixture.length;n++)refused(Arrays.copyOf(fixture,n));
                refused(Arrays.copyOf(fixture,fixture.length+1));
            }
        }finally{Files.delete(directory);}
        System.out.println("Item pickup: 3 exact native bodies, paired watchers, partial transfer stays silent and final removal follows");
    }

    private static void fillWithRoomForOne(PlayerInventory<Stack> inventory,int apple) {
        var stone=new Stack(StockItemData.id("minecraft:stone"),64,List.of());
        for(int slot=0;slot<PlayerInventory.SLOTS;slot++)inventory.setSlot(slot,0,stone);
        inventory.setSlot(0,0,new Stack(apple,63,List.of()));
    }

    private static void checkCollectorMenu(LiveItemEntities world,int apple)throws Exception {
        var owner=new StockPlayInventoryOwner(null,0,()->true);
        owner.ingress().attach();
        var stats=new PlayerStatistics(false);
        owner.bindStatistics(stats);
        var collector=new LiveItemTracker(1,64);
        var watcher=new LiveItemTracker(1,64);
        var one=new Stack(apple,1,List.of());
        var first=world.drop(null,one,POSITION,ZERO,0).orElseThrow();
        equal(collector.refresh(world.views(),world.pickups(),POSITION,p->true).size(),2);
        equal(watcher.refresh(world.views(),world.pickups(),POSITION,p->true).size(),2);
        var unseen=world.drop(null,one,POSITION,ZERO,0).orElseThrow();
        var changes=PreparedWorldPlay.collectItems(world,PLAYER,COLLECTOR,CONTACT,owner);
        equal(changes.size(),2);
        var appleStat=StatisticRegistry.VANILLA_26_4_1.find("minecraft:picked_up","minecraft:apple").orElseThrow();
        equal(stats.takeAward().stats(),List.of(new PlayStatsPackets.Stat(PlayStatsPackets.Kind.PICKED_UP,appleStat.value(),2)));
        var packets=collector.refresh(world.views(),world.pickups(),POSITION,p->true,changes);
        equal(packets.size(),4);
        equal(PlayItemEntityPackets.readTake(packets.get(0)),new Take(first.entity(),COLLECTOR,1));
        var codec=ScalarItemStacks.builtin().stockMapCodec();
        equal(PlayContainerPackets.readSlot(packets.get(1),codec),new PlayContainerPackets.SlotUpdate<>(0,2,(short)36,one));
        equal(PlayEntityPackets.read(packets.get(2)),new PlayEntityPackets.Remove(List.of(first.entity())));
        equal(PlayContainerPackets.readSlot(packets.get(3),codec),
                new PlayContainerPackets.SlotUpdate<>(0,3,(short)36,new Stack(apple,2,List.of())));
        equal(world.pickups().getLast().entity(),unseen.entity());
        checkPickup(watcher.refresh(world.views(),world.pickups(),POSITION,p->true),packets.getFirst(),
                new Take(first.entity(),COLLECTOR,1));
        equal(collector.refresh(world.views(),world.pickups(),POSITION,p->true,changes).size(),0);

        fillWithRoomForOne(owner.inventory(),apple);
        owner.broadcastCommandInventory(packet->{});
        world.drop(null,new Stack(apple,2,List.of()),POSITION,ZERO,0).orElseThrow();
        equal(collector.refresh(world.views(),world.pickups(),POSITION,p->true).size(),2);
        changes=PreparedWorldPlay.collectItems(world,PLAYER,COLLECTOR,CONTACT,owner);
        equal(changes.size(),0);
        equal(collector.refresh(world.views(),world.pickups(),POSITION,p->true,changes).size(),0);
        equal(owner.inventory().slot(0,0).count(),64);
        equal(world.views().getFirst().stack().count(),1);
        equal(stats.takeAward().stats().size(),0);
        equal(PreparedWorldPlay.collectItems(world,PLAYER,COLLECTOR,CONTACT,owner).size(),0);
        equal(stats.takeAward().stats().size(),0);
        owner.inventory().setSlot(1,0,null);
        changes=PreparedWorldPlay.collectItems(world,PLAYER,COLLECTOR,CONTACT,owner);
        equal(changes.size(),1);
        equal(collector.refresh(world.views(),world.pickups(),POSITION,p->true,changes).size(),4);
        equal(stats.takeAward().stats(),List.of(new PlayStatsPackets.Stat(PlayStatsPackets.Kind.PICKED_UP,appleStat.value(),3)));
        equal(PreparedWorldPlay.collectItems(world,PLAYER,COLLECTOR,CONTACT,owner).size(),0);
        equal(stats.takeAward().stats().size(),0);
    }

    private static void checkMergeAfterPartial(LiveItemEntities world,Stack apple)throws Exception {
        var viewer=new LiveItemTracker(1,64);
        var target=world.drop(null,apple,POSITION,ZERO,0).orElseThrow();
        equal(viewer.refresh(world.views(),POSITION,p->true).size(),2);
        var inv=new PlayerInventory<Stack>();
        fillWithRoomForOne(inv,apple.item());
        equal(world.pickup(PLAYER,CONTACT,inv,0),1);
        equal(world.views().getFirst().stack().count(),2);
        equal(viewer.refresh(world.views(),POSITION,p->true).size(),0);
        var donor=world.drop(null,new Stack(apple.item(),1,List.of()),POSITION,ZERO,10).orElseThrow();
        equal(viewer.refresh(world.views(),POSITION,p->true).size(),2);
        for(int tick=1;tick<=40;tick++)world.tick(List.of(new ChunkPos(0,0)),tick,2);
        equal(world.views().size(),1);
        equal(world.views().getFirst().entity(),target.entity());
        equal(world.views().getFirst().stack(),apple);
        var packets=viewer.refresh(world.views(),POSITION,p->true);
        var metadata=PlayItemEntityPackets.metadata(target.entity(),apple);
        equal(packets.stream().filter(b->Arrays.equals(b,metadata)).count(),1L);
        equal(PlayEntityPackets.read(packets.getLast()),new PlayEntityPackets.Remove(List.of(donor.entity())));
        equal(viewer.refresh(world.views(),POSITION,p->true).size(),0);
    }

    private static void checkInsertionOrder(LiveItemEntities world,int apple)throws Exception {
        var inv=new PlayerInventory<Stack>();
        var repair=new Change(Component.REPAIR_COST,new NumberValue(3));
        var damage=new Change(Component.DAMAGE,new NumberValue(1));
        var incoming=List.of(repair,damage);
        var resident=List.of(damage,repair);
        inv.setSlot(0,7,new Stack(apple,60,resident));
        inv.setSlot(7,7,new Stack(apple,63,resident));
        inv.setSlot(99,7,new Stack(apple,63,resident));
        world.drop(null,new Stack(apple,3,incoming),POSITION,ZERO,0).orElseThrow();
        equal(world.pickup(PLAYER,CONTACT,inv,7),3);
        equal(inv.slot(7,7),new Stack(apple,64,resident));
        equal(inv.slot(99,7),new Stack(apple,64,resident));
        equal(inv.slot(0,7),new Stack(apple,61,resident));

        inv.setSlot(99,7,null);
        world.drop(null,new Stack(apple,2,List.of()),POSITION,ZERO,0).orElseThrow();
        equal(world.pickup(PLAYER,CONTACT,inv,7),2);
        equal(inv.slot(1,7),new Stack(apple,2,List.of()));
        if(inv.slot(99,7)!=null)throw new AssertionError("inserted into empty offhand");
        equal(inv.slot(0,7).count(),61);
    }

    private static void checkPickup(List<byte[]> packets,byte[] original,Take take)throws Exception{
        equal(packets.size(),2);
        exact(packets.getFirst(),original);
        equal(PlayItemEntityPackets.readTake(packets.getFirst()),take);
        equal(PlayEntityPackets.read(packets.getLast()),new PlayEntityPackets.Remove(List.of(take.item())));
    }
    private static void refused(byte[] body)throws Exception{
        try{PlayItemEntityPackets.readTake(body);throw new AssertionError("accepted malformed pickup");}
        catch(ProtocolException expected){}
    }
    private static void exact(byte[] a,byte[] b){equal(HexFormat.of().formatHex(a),HexFormat.of().formatHex(b));}
    private static void equal(Object a,Object b){if(!a.equals(b))throw new AssertionError(a+" != "+b);}

    private static final class EmptyLevel implements LiveItemEntities.World, ExperienceOrb.World {
        @Override public boolean available(ChunkPos pos){return pos.equals(new ChunkPos(0,0));}
        @Override public LiveItemEntities.Move move(Vec3 at,Vec3 velocity){return new LiveItemEntities.Move(at,velocity,false);}
        @Override public LiveItemEntities.Fluid fluid(Vec3 at){return LiveItemEntities.Fluid.NONE;}
        @Override public double groundFriction(Vec3 at){return .6;}
        @Override public int minY(){return -64;}
        @Override public List<BodyKinematics.Contact> blocks(Aabb area){return List.of();}
    }
}
