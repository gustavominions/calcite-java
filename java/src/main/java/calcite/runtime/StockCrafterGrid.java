package calcite.runtime;

import calcite.game.BlockPos;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.StockItemData;
import java.util.*;

/** Canonical, physically owned stock crafter and ordinary destination slot images. */
final class StockCrafterGrid {
    private StockCrafterGrid(){}
    private static final Set<String> BARREL_FIELDS=Set.of("id","x","y","z","Items");
    static List<Stack> read(CompoundTag row,int size){
        var out=new ArrayList<Stack>(Collections.nCopies(size,null));
        Tag raw=row.children().get("Items");if(raw==null)return out;
        if(!(raw instanceof ListTag list)||list.elementType()!=10&&!(list.elementType()==0&&list.elements().isEmpty()))return null;
        int prior=-1;
        try{
            for(var tag:list.elements()){
                if(!(tag instanceof CompoundTag item)||!(item.children().get("Slot") instanceof ByteTag index))return null;
                int slot=index.value();if(slot<=prior||slot>=size)return null;prior=slot;
                var fields=new LinkedHashMap<>(item.children());fields.remove("Slot");
                // Only ordinary plain stock stacks enter this bounded system craft.
                if(!fields.keySet().equals(Set.of("id","count")))return null;
                var base=new CompoundTag(fields);var read=StockItemData.fromOwnedStockPlay(base);
                if(read.status()!=StockItemData.Read.DecodedStatus.OK||read.partial()||read.stack()==null
                        ||!read.stack().patch().isEmpty()||read.stack().count()>maximum(read.stack())||!base.equals(StockItemData.toSavedPlay(read.stack())))return null;
                out.set(slot,read.stack());
            }
        }catch(calcite.wire.ProtocolException invalid){return null;}
        return out;
    }
    static boolean canonicalBarrel(BlockPos pos,CompoundTag row){
        if(row==null)return false;
        var f=row.children();return BARREL_FIELDS.containsAll(f.keySet())&&new StringTag("minecraft:barrel").equals(f.get("id"))
                &&new IntTag(pos.x()).equals(f.get("x"))&&new IntTag(pos.y()).equals(f.get("y"))&&new IntTag(pos.z()).equals(f.get("z"))
                &&read(row,27)!=null;
    }
    private static Stack size(Stack s,int n){return n==0?null:new Stack(s.item(),n,s.patch());}
    private static int maximum(Stack stack){return ScalarItemStacks.builtin().item(stack.item()).maximumStack();}
    /** Native ordinary barrel whole-stack insert uses increasing reachable slot order. */
    private static boolean insert(List<Stack> slots,Stack stack){
        if(stack==null||!stack.patch().isEmpty()||stack.count()>maximum(stack))return false;
        int left=stack.count(),limit=maximum(stack);
        for(int at=0;at<slots.size()&&left>0;at++){
            var old=slots.get(at);if(old!=null&&old.item()!=stack.item())continue;
            int oldCount=old==null?0:old.count();int n=Math.min(left,limit-oldCount);
            if(n<=0)continue;
            slots.set(at,size(stack,oldCount+n));left-=n;
        }
        return left==0;
    }
    /** Native CrafterBlockEntity.canPlaceItem / smallerStackExist: each
     * unit is independently offered in increasing slot order. An earlier
     * occupied matching slot waits for any later enabled empty slot or
     * smaller matching stack; differently typed stacks are not compared. */
    private static boolean insertBalanced(List<Stack> slots,Stack stack,int disabled){
        if(stack==null||!stack.patch().isEmpty()||stack.count()>maximum(stack))return false;
        each:for(int unit=0;unit<stack.count();unit++){
            for(int i=0;i<9;i++){
                if((disabled&(1<<i))!=0)continue;
                var old=slots.get(i);
                if(old==null){slots.set(i,size(stack,1));continue each;}
                if(old.item()!=stack.item()||old.count()>=maximum(old))continue;
                boolean smaller=false;
                for(int j=i+1;j<9;j++){
                    if((disabled&(1<<j))!=0)continue;
                    var later=slots.get(j);
                    if(later==null||later.item()==old.item()&&later.count()<old.count()){smaller=true;break;}
                }
                if(!smaller){slots.set(i,size(old,old.count()+1));continue each;}
            }
            return false;
        }
        return true;
    }
    static boolean canonicalCrafter(BlockPos p,int state,CompoundTag row){
        return StockEmptyCrafter.canonical(p,state,row,true)&&!row.children().containsKey("LootTable")&&read(row,9)!=null;
    }
    static boolean canonicalDestination(BlockPos p,int state,CompoundTag row){
        if(StockEmptyCrafter.handles(state))return canonicalCrafter(p,state,row);
        return calcite.world.VanillaWorldRegistries.v26_4_1().commandText(state).startsWith("minecraft:barrel[")&&canonicalBarrel(p,row);
    }
    static int disabledMask(CompoundTag row){
        int mask=0;
        if(row.children().get("disabled_slots") instanceof IntArrayTag off)for(int slot:off.value())mask|=1<<slot;
        return mask;
    }
    static ListTag pack(List<Stack> slots)throws calcite.wire.ProtocolException{
        var rows=new ArrayList<Tag>();
        for(int at=0;at<slots.size();at++){
            var s=slots.get(at);if(s==null)continue;
            // Native slot-stack serialization inserts Slot into its Java hash
            // map, then traverses that map for the exact slotted NBT wire image.
            var fields=new HashMap<String,Tag>(16);
            fields.putAll(StockItemData.toSavedPlay(s).children());
            fields.put("Slot",new ByteTag((byte)at));rows.add(new CompoundTag(fields));
        }
        return new ListTag(rows.isEmpty()?0:10,rows);
    }
    private static boolean insertDestination(List<Stack> slots,Stack stack,int disabled){
        return slots.size()==9?insertBalanced(slots,stack,disabled):insert(slots,stack);
    }
    record Plan(ListTag source,ListTag target){}
    static Plan craft(StockCraftingRecipes recipes,List<Stack> grid,List<Stack> target,int disabled)throws calcite.wire.ProtocolException{
        var recipe=recipes.craftingPlan().firstOrdinaryTable(grid);
        if(recipe==null||!recipe.result().patch().isEmpty())return null;
        // No competing special or world-owned map result is inferred from a
        // plain recipe. The actual authenticated stock catalog stays authoritative.
        var stacks=StockPlayerRecipes.stacks(ignored->true,recipes);
        if(stacks.computed(grid,3,3)!=null)return null;
        var output=new ArrayList<>(target);
        if(!insertDestination(output,recipe.result(),disabled))return null;
        for(var in:grid)if(in!=null){var remainder=stacks.remainder(in);if(remainder!=null&&!insertDestination(output,remainder,disabled))return null;}
        var source=new ArrayList<Stack>(grid.size());
        for(var in:grid)source.add(in==null?null:size(in,in.count()-1));
        return new Plan(pack(source),pack(output));
    }
}
