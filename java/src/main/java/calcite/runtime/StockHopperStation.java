package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.FlowingFluid.Direction;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.wire.ScalarItemStacks.Component;
import calcite.wire.StockRecipeUpdate.Heat;
import calcite.world.ManagedBrewStation;
import calcite.world.StockItemData;
import calcite.world.VanillaWorldRegistries;
import java.io.IOException;
import java.util.*;

/** Native ordinary sided heat/brew container transfers, within existing held row ownership. */
final class StockHopperStation {
    private StockHopperStation(){}
    private static final Set<String> PLAIN=Set.of("id","x","y","z","Items");
    private static final int[] PLAIN_SLOTS=java.util.stream.IntStream.range(0,27).toArray();
    private static final Set<String> HOPPER=Set.of("id","x","y","z","Items","TransferCooldown");
    private static final Set<String> HEAT=Set.of("id","x","y","z","Items","lit_time_remaining","lit_total_time","cooking_time_spent","cooking_total_time","speed_multiplier","RecipesUsed");
    private static final Set<String> BREW=Set.of("id","x","y","z","Items","BrewTime","Fuel","total_brew_time","total_fuel","speed_multiplier");
    private static final int[] ALL={0,1,2,3,4},TOP={0},SIDE={1},OUT={2,1},REAGENT={3},BOTTLES_FUEL={0,1,2,4},BOTTLES_REAGENT={0,1,2,3};
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    static boolean heater(String kind){return heat(kind)!=null;}
    static boolean station(String kind){return heat(kind)!=null||kind.equals("brewing_stand");}
    private static Heat heat(String kind){return switch(kind){case "furnace"->Heat.SMELTING;case "blast_furnace"->Heat.BLASTING;case "smoker"->Heat.SMOKING;default->null;};}
    static boolean plainHolder(String kind){return kind.equals("barrel")||kind.equals("chest")||kind.equals("trapped_chest");}
    private static boolean kind(String kind){return kind.equals("hopper")||station(kind)||plainHolder(kind);}
    private static int size(String kind){return plainHolder(kind)?27:heat(kind)!=null?3:5;}
    private static String item(Stack stack){return stack==null?"":StockItemData.name(stack.item());}
    private static boolean fuel(Stack s,Component c){return ScalarItemStacks.builtin().effective(s,c)!=null;}
    private static int maximum(Stack s){return ScalarItemStacks.builtin().effective(s,Component.MAX_STACK_SIZE) instanceof ScalarItemStacks.NumberValue n?n.value():0;}
    private static Stack count(Stack s,int n){return n==0?null:new Stack(s.item(),n,s.patch());}
    private static boolean same(Stack a,Stack b){return a!=null&&b!=null&&a.item()==b.item()&&a.patch().equals(b.patch());}
    private static boolean intFields(Map<String,Tag> fields,String... names){
        for(var name:names)if(!(fields.get(name) instanceof IntTag n)||n.value()<0)return false;
        return true;
    }
    private static List<Stack> read(BlockPos pos,String kind,CompoundTag row){
        if(row==null||!kind(kind))return null;
        var f=row.children();boolean hopper=kind.equals("hopper"),brew=kind.equals("brewing_stand");
        if(!f.keySet().equals(hopper?HOPPER:brew?BREW:plainHolder(kind)?PLAIN:HEAT)||!new StringTag("minecraft:"+kind).equals(f.get("id"))||
                !new IntTag(pos.x()).equals(f.get("x"))||!new IntTag(pos.y()).equals(f.get("y"))||!new IntTag(pos.z()).equals(f.get("z")))return null;
        if(hopper){if(!(f.get("TransferCooldown") instanceof IntTag n)||n.value()<-1)return null;}
        else if(!plainHolder(kind)){
            if(!(f.get("speed_multiplier") instanceof FloatTag speed)||!Float.isFinite(speed.value()))return null;
            if(brew){if(!intFields(f,"BrewTime","Fuel","total_brew_time","total_fuel"))return null;}
            else if(!intFields(f,"lit_time_remaining","lit_total_time","cooking_time_spent","cooking_total_time")||!(f.get("RecipesUsed") instanceof CompoundTag))return null;
        }
        if(!(f.get("Items") instanceof ListTag list)||list.elementType()!=(list.elements().isEmpty()?0:10))return null;
        var out=new ArrayList<Stack>(Collections.nCopies(size(kind),null));int last=-1;
        for(var raw:list.elements()){
            if(!(raw instanceof CompoundTag slotted)||!(slotted.children().get("Slot") instanceof ByteTag i)||i.value()<=last||i.value()>=out.size())return null;
            last=i.value();var fields=new LinkedHashMap<>(slotted.children());fields.remove("Slot");var saved=new CompoundTag(fields);
            var decoded=StockItemData.fromOwnedStockPlay(saved);var stack=decoded.stack();
            if(decoded.status()!=StockItemData.Read.DecodedStatus.OK||decoded.partial()||stack==null||stack.count()>maximum(stack)||
                    (!stack.patch().isEmpty()&&(!(hopper||plainHolder(kind)||brew&&last<3)||!ManagedBrewStation.plainPotion(stack))))return null;
            try{if(!saved.equals(StockItemData.toSavedPlay(stack)))return null;}
            catch(calcite.wire.ProtocolException invalid){return null;}
            out.set(last,stack);
        }
        return out;
    }
    static boolean canonicalHopper(BlockPos pos,CompoundTag row){return read(pos,"hopper",row)!=null;}
    static boolean matches(BlockPos p,int state,CompoundTag before,CompoundTag after){
        if(state<0)return false;
        String name=R.commandText(state);
        if((name.startsWith("minecraft:chest[")||name.startsWith("minecraft:trapped_chest["))&&!name.contains("type=single"))return false;
        if(name.indexOf('[')>=0)name=name.substring(0,name.indexOf('['));
        if(!name.startsWith("minecraft:"))return false;String kind=name.substring(10);
        return read(p,kind,before)!=null&&read(p,kind,after)!=null;
    }
    private static int[] slots(String kind,Direction side){
        if(heat(kind)!=null)return side==Direction.DOWN?OUT:side==Direction.UP?TOP:SIDE;
        if(kind.equals("brewing_stand"))return side==Direction.DOWN?BOTTLES_REAGENT:side==Direction.UP?REAGENT:BOTTLES_FUEL;
        return plainHolder(kind)?PLAIN_SLOTS:ALL;
    }
    private static boolean take(StockStationRecipes recipes,String kind,int slot,Stack s){
        if(heat(kind)!=null&&slot==1)return recipes.furnaceBottomTakeable(s);
        return !kind.equals("brewing_stand")||slot!=3||item(s).equals("minecraft:glass_bottle");
    }
    private static boolean place(StockStationRecipes recipes,String kind,int slot,Stack s,Stack old){
        if(heat(kind)!=null)return slot==0||slot==1&&(fuel(s,Component.COOKING_FUEL)||item(s).equals("minecraft:bucket")&&!item(old).equals("minecraft:bucket"));
        if(kind.equals("brewing_stand"))return slot==4?fuel(s,Component.BREWING_FUEL):slot==3?recipes.acceptsReagent(s):old==null&&recipes.acceptsBottle(s);
        return true;
    }
    private static CompoundTag updated(CompoundTag row,List<Stack> slots,StockStationRecipes.Cook recipe,boolean reset)throws IOException{
        var fields=new LinkedHashMap<>(row.children());fields.put("Items",StockCrafterGrid.pack(slots));
        if(reset){var speed=((FloatTag)fields.get("speed_multiplier")).value();
            fields.put("cooking_time_spent",new IntTag(0));fields.put("cooking_total_time",new IntTag(recipe==null?200:StockStationMenu.totalCookTime(recipe.time(),speed)));}
        return new CompoundTag(fields);
    }
    record Plan(CompoundTag source,CompoundTag target,StockStationRecipes.Cook inputHint){}
    static Plan plan(StockStationRecipes recipes,BlockPos from,String fk,CompoundTag a,Direction fromSide,BlockPos into,String ik,CompoundTag b,Direction intoSide,StockStationMenu targetHeater)throws IOException{
        // A real hopper transfer, not a general capability to edit stations.
        if(!(fk.equals("hopper")&&station(ik)||ik.equals("hopper")&&station(fk)))return null;
        return planPair(recipes,from,fk,a,fromSide,into,ik,b,intoSide,-1,targetHeater);
    }
    static Plan planPlain(StockStationRecipes recipes,BlockPos from,String fk,CompoundTag a,Direction fromSide,BlockPos into,String ik,CompoundTag b,Direction intoSide,int receiveCooldown)throws IOException{
        if(!(fk.equals("hopper")&&(ik.equals("hopper")||plainHolder(ik))||ik.equals("hopper")&&plainHolder(fk)))return null;
        return planPair(recipes,from,fk,a,fromSide,into,ik,b,intoSide,receiveCooldown,null);
    }
    private static Plan planPair(StockStationRecipes recipes,BlockPos from,String fk,CompoundTag a,Direction fromSide,BlockPos into,String ik,CompoundTag b,Direction intoSide,int receiveCooldown,StockStationMenu targetHeater)throws IOException{
        if(!from.chunk().equals(into.chunk()))return null;
        var source=read(from,fk,a);var target=read(into,ik,b);if(source==null||target==null)return null;
        for(int i:slots(fk,fromSide)){
            var stack=source.get(i);if(stack==null||!take(recipes,fk,i,stack))continue;
            for(int j:slots(ik,intoSide)){
                var prior=target.get(j);if(!place(recipes,ik,j,stack,prior)||prior!=null&&(!same(prior,stack)||prior.count()>=maximum(stack)))continue;
                source.set(i,count(stack,stack.count()-1));target.set(j,count(stack,prior==null?1:prior.count()+1));
                boolean reset=heat(ik)!=null&&j==0&&prior==null;
                var hint=reset?(targetHeater==null?recipes.cooking(heat(ik),target.getFirst()):targetHeater.cookingCandidate(target.getFirst())):null;
                var dest=updated(b,target,hint,reset);
                if(receiveCooldown>=0&&ik.equals("hopper")){
                    var fields=new LinkedHashMap<>(dest.children());fields.put("TransferCooldown",new IntTag(receiveCooldown));dest=new CompoundTag(fields);
                }
                return new Plan(updated(a,source,null,false),dest,hint);
            }
        }
        return null;
    }
}
