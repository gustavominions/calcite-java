package calcite.runtime;

import calcite.game.MovementShapeCatalog;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** CAL-2872: the stock rule is not cached by the mob's turn or a prepared lethal hit. */
public final class LiveMobDropsRuleTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final UUID COW=new UUID(1,2),HUNTER=new UUID(4,5);
    private static final Vec3 FEET=new Vec3(8.5,65,8.5);
    private static final int SWORD=StockItemData.id("minecraft:iron_sword"),BEEF=StockItemData.id("minecraft:beef");
    private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    private static CompoundTag cow()throws Exception{
        return new CompoundTag(Map.of("id",new StringTag("minecraft:cow"),"UUID",LiveItemEntities.uuidTag(COW),
                "Pos",new ListTag(6,List.of(new DoubleTag(FEET.x()),new DoubleTag(FEET.y()),new DoubleTag(FEET.z()))),
                "Motion",new ListTag(6,List.of(new DoubleTag(0),new DoubleTag(0),new DoubleTag(0))),
                "NoAI",new ByteTag((byte)1),"PersistenceRequired",new ByteTag((byte)1),"Health",new FloatTag(1),
                "equipment",new CompoundTag(Map.of("mainhand",StockItemData.toSavedPlay(new Stack(SWORD,1,List.of())))),
                "drop_chances",new CompoundTag(Map.of("mainhand",new FloatTag(2)))));
    }
    private static LiveItemEntities owner(LiveItemPhysics physics,ItemEntityAnvil store)throws Exception{
        var live=new LiveItemEntities(physics,store,new AtomicInteger(100)::incrementAndGet,UUID::randomUUID);
        live.activate(COL);return live;
    }
    private static void round(Path dir,LiveItemPhysics physics,StockGameRules rules,int turns,boolean prepared,boolean committed,
                              boolean credited)throws Exception{
        String context="turns="+turns+" prepared="+prepared+" committed="+committed+" player="+credited;
        rules.set("mob_drops",prepared?0:1);
        var disk=new ItemEntityAnvil(dir);disk.initializeIfAbsent(COL,List.of(cow()),0,()->{});
        var live=owner(physics,disk);
        for(int i=0;i<turns;i++)live.tick(List.of(COL),i+1,2);
        int entity=live.mobViews().getFirst().entity();
        var target=live.mobTarget(entity).orElseThrow();
        rules.set("mob_drops",prepared?1:0);
        var strike=Objects.requireNonNull(live.prepareMobStrike(target,100,new Vec3(8.5,65,6.5),credited?HUNTER:null));
        check(live.views().isEmpty()&&live.orbViews().isEmpty()
                &&live.mobTarget(entity).orElseThrow().health()==1,"reservation does not commit "+context);
        rules.set("mob_drops",committed?1:0);
        strike.run();
        check(live.mobViews().getFirst().health()==0,"lethal hit committed "+context);
        check(live.views().stream().anyMatch(v->v.stack().item()==BEEF)==committed,"items by current rule "+context);
        check(live.views().stream().anyMatch(v->v.stack().item()==SWORD)==committed,"guaranteed gear by current rule "+context);
        check(!live.orbViews().isEmpty()==(committed&&credited),"XP by current rule and credit "+context);
        check(live.mobViews().getFirst().equipment().isEmpty()==committed,"current rule controls gear retirement "+context);
        live.flush(turns+1,()->{});
        var saved=new ItemEntityAnvil(dir).read(COL);
        var corpse=saved.entities().stream().filter(e->new StringTag("minecraft:cow").equals(e.children().get("id"))).findFirst().orElseThrow();
        check(corpse.children().get("Health").equals(new FloatTag(0)),"persisted dead cow "+context);
        boolean held=corpse.children().get("equipment") instanceof CompoundTag gear&&gear.children().containsKey("mainhand");
        check(held!=committed,"only emitted gear removed from persisted corpse "+context);
        var reopened=owner(physics,new ItemEntityAnvil(dir));
        check(reopened.views().size()==live.views().size()&&reopened.orbViews().size()==live.orbViews().size(),"item and XP reopen "+context);
    }
    public static void main(String[] args)throws Exception{
        var dir=Files.createTempDirectory("calcite-live-mob-drops");
        try(var level=ResidentWaterFallTest.level(0);var hold=level.holdSpawn(COL)){
            level.settleBetweenTicks();level.startWork(COL,true);level.startWork(COL,false);
            var rules=new StockGameRules(new CompoundTag(Map.of()),false);
            var physics=new LiveItemPhysics(level,MovementShapeCatalog.builtin(),-64,320,null,()->true,()->rules.flag("mob_drops"));
            int n=0;
            for(int turns:new int[]{0,3})for(boolean prepared:List.of(false,true))for(boolean commit:List.of(false,true))
                for(boolean player:List.of(false,true))round(dir.resolve("case"+n++),physics,rules,turns,prepared,commit,player);
            check(n==16,"16 exact rule transitions");
        }finally{try(var files=Files.walk(dir)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("CAL-2872: 16 actual lethal resident commits before first turn/after turns, gamerule changes before prepare and before apply; drops, gear, XP and Anvil reopen verified");
    }
}
