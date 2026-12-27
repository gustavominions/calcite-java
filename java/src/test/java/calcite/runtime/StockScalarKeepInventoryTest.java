package calcite.runtime;

import calcite.game.PlayerInventory;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.*;
import calcite.world.StockItemData;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Scalar proof never discards an unsupported/nested or transient inventory. */
public final class StockScalarKeepInventoryTest {
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static Stack item(String name,int count){return new Stack(StockItemData.id("minecraft:"+name),count,List.of());}
    public static void main(String[] args)throws Exception{
        var owner=new StockPlayInventoryOwner(null,2,()->true);
        owner.inventory().setMenuSlot(38,item("stone",2));owner.inventory().setWorn(PlayerInventory.Equipment.FEET,item("iron_boots",1));
        eq(owner.scalarClosedInventory(),true);
        var bundle=new Stack(StockItemData.id("minecraft:bundle"),1,List.of(new Change(Component.BUNDLE_CONTENTS,new BundleValue(List.of(item("dirt",1))))));
        owner.inventory().setMenuSlot(39,bundle);
        var before=owner.inventory().snapshot(owner.selected());
        eq(owner.scalarClosedInventory(),false);eq(owner.discardProvenScalarRespawnInventory(),false);
        eq(owner.inventory().snapshot(owner.selected()),before);eq(owner.selected(),2);
        owner.inventory().setMenuSlot(39,null);
        owner.inventory().setMenuSlot(1,item("oak_planks",1));
        eq(owner.scalarClosedInventory(),false);eq(owner.discardProvenScalarRespawnInventory(),false);
        eq(owner.held(),item("stone",2));eq(owner.inventory().menuSlot(1),item("oak_planks",1));
        owner.inventory().setMenuSlot(1,null);
        var deadBefore=owner.inventory().snapshot(owner.selected());
        var unowned=new BoundedPlayTranscript(ignored->{throw new AssertionError("no admitted player");},
                16,16,java.time.Duration.ofSeconds(5));
        unowned.tick(0);
        eq(unowned.respawnTicketed(null,null,"minecraft:overworld",null,null,new java.util.ArrayList<>(),
                packets->{throw new AssertionError("refused respawn ran its discard callback");}),false);
        eq(owner.inventory().snapshot(owner.selected()),deadBefore);
        eq(owner.discardProvenScalarRespawnInventory(),true);eq(owner.held(),null);
        eq(owner.inventory().worn(PlayerInventory.Equipment.FEET),null);eq(owner.selected(),0);
        var data=new CompoundTag(Map.of("Health",new FloatTag(0),"XpLevel",new IntTag(3),"XpTotal",new IntTag(27),
                "XpP",new FloatTag(.25F),"XpSeed",new IntTag(77),"Score",new IntTag(7)));
        var keep=new StockPlayVitals(data);keep.reviveStockScalar(true);
        eq(keep.status().xpSeed(),77);eq(keep.status().experience().level(),3);eq(keep.status().score(),7);
        var lose=new StockPlayVitals(data);lose.reviveStockScalar(false);
        eq(lose.status().xpSeed(),77);eq(lose.status().experience().level(),0);eq(lose.status().score(),0);
        var dropped=new StockPlayVitals(data);eq(dropped.deathExperience(false),21);
        dropped.died("minecraft:overworld",new calcite.game.Vec3(0,64,0),false);
        dropped.reviveStockScalar(true);
        eq(dropped.status().experience().level(),0);eq(dropped.status().experience().total(),0);eq(dropped.status().xpSeed(),77);
        System.out.println("scalar stock keep-inventory: nested and transient rest refused unchanged, ordinary items/equipment clear and selection reset, XP seed/score retention and no re-credit of dropped XP");
    }
}
