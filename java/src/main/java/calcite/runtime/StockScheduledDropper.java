package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.FlowingFluid.Direction;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.ChunkPos;
import calcite.world.VanillaWorldRegistries;
import calcite.world.WorldgenRandom;
import java.io.IOException;
import java.util.*;

/** Native already-scheduled stock dropper into one resolved, same-FULL
 * ordinary chest/barrel. No rising-edge admission or falling-through ejection. */
final class StockScheduledDropper {
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final int DROPPER=REG.blockTypeId("minecraft:dropper");
    private static final Set<String> FIELDS=Set.of("id","x","y","z","Items");
    private static final Direction[] SIDES={Direction.NORTH,Direction.EAST,Direction.SOUTH,Direction.WEST};
    private StockScheduledDropper(){}
    static boolean handles(int state){return state>=0&&REG.blockType(state)==DROPPER;}

    /** Immutable actual before-images and the current published holder. */
    record Pair(BlockPos source,int sourceState,CompoundTag before,BlockPos target,int targetState,CompoundTag destination,long publication){}
    record Plan(int chosen,CompoundTag source,CompoundTag target,boolean moved){}

    static boolean canonical(BlockPos pos,int state,CompoundTag row,boolean source){
        if(state<0||row==null)return false;
        String block=REG.blockName(REG.blockType(state)),text=REG.commandText(state);
        if(source?!handles(state):!(block.equals("minecraft:chest")&&text.contains("type=single")&&text.contains("waterlogged=false")
                ||block.equals("minecraft:barrel")&&text.contains("open=false")))return false;
        var f=row.children();
        return f.keySet().equals(FIELDS)&&new StringTag(block).equals(f.get("id"))
                &&new IntTag(pos.x()).equals(f.get("x"))&&new IntTag(pos.y()).equals(f.get("y"))&&new IntTag(pos.z()).equals(f.get("z"))
                &&f.get("Items") instanceof ListTag list&&list.elementType()==(list.elements().isEmpty()?0:10)
                &&StockCrafterGrid.read(row,source?9:27)!=null;
    }

    static Pair prepare(LivePlayWorld world,LiveBlockUpdates blocks,BlockPos source,int state){
        var level=world.stockLevel();
        var column=new ChunkPos(source.x()>>4,source.z()>>4);
        if(!handles(state)||!world.hasStockCrafterRecipes()||!world.stablePassiveSupport()||!level.stockDropperTickReady(column))return null;
        var facing=blocks.facing(state);if(facing==null)return null;
        var target=facing.move(source);
        if(!source.chunk().equals(target.chunk())||!world.idleStockHopperPair(source,target))return null;
        var a=world.blockEntity(source).orElse(null);var b=world.blockEntity(target).orElse(null);
        int bs=world.state(target).orElse(-1);
        if(world.state(source).orElse(-1)!=state||!canonical(source,state,a,true)||!canonical(target,bs,b,false)
                ||!world.uniqueBlockEntity(source,a)||!world.uniqueBlockEntity(target,b))return null;
        // Native output notification can find a comparator through a conductor
        // up to two horizontal blocks away. Require the actual same-column
        // complete observation, not a missing neighbor assumed harmless.
        for(var center:List.of(source,target))for(var side:SIDES){
            var near=side.move(center);var far=side.move(near);
            if(!source.chunk().equals(far.chunk())||world.state(near).isEmpty()||world.state(far).isEmpty())return null;
        }
        if(blocks.hasStockOutputComparator(source)||blocks.hasStockOutputComparator(target))return null;
        var slots=StockCrafterGrid.read(a,9);if(slots.stream().allMatch(Objects::isNull))return null; // empty owner unchanged
        return new Pair(source,state,a,target,bs,b,level.fullResidencyOrder(column));
    }

    static int choose(List<Stack> slots,java.util.random.RandomGenerator random){
        int chosen=-1,odds=1;
        for(int at=0;at<9;at++)if(slots.get(at)!=null){
            if(random.nextInt(odds)==0)chosen=at;odds++;
        }
        return chosen;
    }
    private static CompoundTag withItems(CompoundTag row,List<Stack> slots)throws IOException{
        var fields=new LinkedHashMap<>(row.children());
        fields.put("Items",StockCrafterGrid.pack(slots));return new CompoundTag(fields);
    }
    static Plan project(Pair pair,int chosen)throws IOException{
        var from=StockCrafterGrid.read(pair.before(),9);var into=StockCrafterGrid.read(pair.destination(),27);
        if(from==null||into==null||chosen<0||chosen>=from.size()||from.get(chosen)==null)return null;
        var stack=from.get(chosen);
        int maximum=ScalarItemStacks.builtin().item(stack.item()).maximumStack();
        for(int slot=0;slot<into.size();slot++){
            var old=into.get(slot);
            if(old!=null&&(old.item()!=stack.item()||old.count()>=maximum))continue;
            into.set(slot,new Stack(stack.item(),old==null?1:old.count()+1,stack.patch()));
            from.set(chosen,stack.count()==1?null:new Stack(stack.item(),stack.count()-1,stack.patch()));
            return new Plan(chosen,withItems(pair.before(),from),withItems(pair.destination(),into),true);
        }
        // Native insert_into_container StoppingFailure: it is present but full.
        // Source's current slots are retained; no animation, sound or ejection.
        return new Plan(chosen,withItems(pair.before(),from),pair.destination(),false);
    }

    static boolean tick(LivePlayWorld world,LiveBlockUpdates blocks,BlockPos source,int state,
                        java.util.random.RandomGenerator random)throws IOException{
        if(!(random instanceof StockLevelRandom stock))return false;
        var pair=prepare(world,blocks,source,state);if(pair==null)return false;
        var before=stock.snapshot();var trial=WorldgenRandom.Legacy.fromState(before);
        var plan=project(pair,choose(StockCrafterGrid.read(pair.before(),9),trial));
        if(plan==null||!pair.equals(prepare(world,blocks,source,state)))return false;
        if(!world.completeStockDropper(pair,plan))return false;
        stock.commitDropperState(before,trial.snapshot());
        if(plan.moved())blocks.analogChanged(pair.target());
        blocks.analogChanged(pair.source());
        return true;
    }
}
