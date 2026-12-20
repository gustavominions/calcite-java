package calcite.runtime;

import calcite.game.AuthoritativeMovement;
import calcite.game.AuthoritativeMovement.*;
import calcite.game.PlayerDigging;
import calcite.game.PlayerInventory;
import calcite.game.Vec3;
import calcite.wire.MinecraftProtocol;
import calcite.wire.PacketRegistry;
import calcite.wire.PacketWriter;
import calcite.wire.PlayBlockActionPackets;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.StockItemData;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

public final class StockHandSwapTest {
    public static void main(String[] args) throws Exception {
        var ready=new AtomicBoolean(true);
        var owner=new StockPlayInventoryOwner(null,3,ready::get);
        var inv=owner.inventory();
        var main=new Stack(StockItemData.id("minecraft:paper"),5,List.of());
        var off=new Stack(StockItemData.id("minecraft:stick"),2,List.of());
        int hand=39;
        inv.setMenuSlot(hand,main);
        inv.setMenuSlot(45,off);
        inv.pickBundleItem(hand,2);
        inv.pickBundleItem(45,4);
        long watched=inv.watchHand(3);
        owner.ingress().attach();
        var packets=new ArrayList<byte[]>();
        owner.broadcastCommandInventory(packets::add);
        packets.clear(); // client has the original stacks
        var called=new AtomicInteger();
        byte[] swap=action(PlayerDigging.Action.SWAP_ITEM_WITH_OFFHAND);
        ready.set(false);
        check(owner.receiveHandSwap(swap,pose(Mode.SURVIVAL,true,false),called::incrementAndGet),"unready swap consumed");
        ready.set(true);
        for(var refused:List.of(pose(Mode.SPECTATOR,true,false),pose(Mode.SURVIVAL,false,false),pose(Mode.SURVIVAL,true,true))) {
            check(owner.receiveHandSwap(swap,refused,called::incrementAndGet),"rejected swap consumed");
            check(owner.held()==main&&inv.worn(PlayerInventory.Equipment.OFFHAND)==off,"refused swap changed the stacks");
        }
        check(called.get()==0&&!owner.receiveHandSwap(action(PlayerDigging.Action.DROP_ITEM),
                pose(Mode.SURVIVAL,true,false),called::incrementAndGet),"other action intercepted");
        int stateBefore=owner.initialContent().state();
        check(owner.receiveHandSwap(swap,pose(Mode.SURVIVAL,true,false),()->{
            check(owner.held()==off&&inv.worn(PlayerInventory.Equipment.OFFHAND)==main,"used item ended before swapping");
            called.incrementAndGet();
        }),"swap was not processed");
        check(called.get()==1&&inv.bundlePick(hand)==4&&inv.bundlePick(45)==2&&inv.watchHand(3)!=watched,"stack picks, epoch, stop");
        owner.broadcastCommandInventory(packets::add);
        check(packets.size()==2,"expected just the two changes");
        for(int n=0;n<2;n++) {
            int slot=n==0?hand:45;
            var stack=n==0?off:main;
            int packet=PacketRegistry.id(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,"container_set_slot");
            var expected=new PacketWriter().varInt(packet).varInt(0).varInt((stateBefore+n+1)&0x7fff).i16((short)slot)
                    .varInt(stack.count()).varInt(stack.item()).varInt(0).varInt(0).toByteArray();
            check(Arrays.equals(expected,packets.get(n)),"incorrect slot packet order/body");
        }
        packets.clear();owner.broadcastCommandInventory(packets::add);
        check(packets.isEmpty(),"broadcast replayed equivalent inventory");
    }

    private static byte[] action(PlayerDigging.Action action) {
        return PlayBlockActionPackets.writeAction(new PlayBlockActionPackets.PlayerAction(action.ordinal(),0,0,0));
    }

    private static Snapshot pose(Mode mode,boolean loaded,boolean teleport) {
        var origin=new Vec3(0,64,0);
        var zero=new Vec3(0,0,0);
        var physics=new Physics(origin,zero,true,false,false,false,null,false);
        return new Snapshot(physics,new Angles(0,0),new Profile(mode,Abilities.SURVIVAL,Posture.ON_FOOT,Body.PLAYER),
                origin,origin,zero,0,0,0,false,0,loaded,teleport);
    }

    private static void check(boolean pass,String reason) {
        if(!pass)throw new AssertionError(reason);
    }
}
