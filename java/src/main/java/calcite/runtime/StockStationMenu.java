package calcite.runtime;

import calcite.wire.NbtCodec;
import calcite.wire.PlayContainerPackets;
import calcite.wire.ProtocolException;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.Component;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.wire.StockItemWorldData;
import calcite.wire.StockRecipeUpdate.Heat;
import calcite.world.StockItemData;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.Map;
import java.util.Objects;
import java.util.random.RandomGenerator;

/** Slot rules and processing for stock crafting stations and cooking stands.
 * A block-backed instance belongs to the world and can be shared by several menu viewers.
 * A stonecutter, smithing or cartography instance belongs to one open screen.
 */
public final class StockStationMenu {
    public enum Kind {
        BLAST_FURNACE(11,3,Heat.BLASTING,"blast_furnace"), BREWING_STAND(12,5,null,"brewing"),
        FURNACE(15,3,Heat.SMELTING,"furnace"), SMITHING(22,4,null,"upgrade"),
        SMOKER(23,3,Heat.SMOKING,"smoker"), CARTOGRAPHY(24,3,null,"cartography_table"), STONECUTTER(25,2,null,"stonecutter");
        private final int menu,slots;
        private final Heat heat;
        private final String title;
        Kind(int menu,int slots,Heat heat,String title) {
            this.menu=menu;this.slots=slots;this.heat=heat;this.title=title;
        }
        public int slots() { return slots; }
        public int menuId() { return menu; }
        public boolean virtual() { return this==SMITHING || this==STONECUTTER || this==CARTOGRAPHY; }
        public boolean furnace() { return heat!=null; }
        public String title() { return "container."+title; }
        public byte[] open(int id) throws ProtocolException {
            if (id<1||id>100) throw new ProtocolException("invalid station container id");
            return PlayContainerPackets.writeOpenScreen(new PlayContainerPackets.OpenScreen(id,menu,
                    new PlayContainerPackets.TranslatedTitle(title())));
        }
    }
    public record Receipt(String recipe,List<Stack> inputs,boolean cut,boolean smith) {
        public Receipt { inputs=Collections.unmodifiableList(new ArrayList<>(inputs)); }
    }
    public record Cooked(Map<String,Integer> recipes,List<Integer> experience) {
        public Cooked {
            recipes=Collections.unmodifiableMap(new LinkedHashMap<>(recipes));
            experience=List.copyOf(experience);
        }
    }
    public record Fuel(int amount,float speed) {}
    /** Resolves the stock number providers in fuel components in the block's loot context. */
    @FunctionalInterface public interface FuelResolver {
        Fuel resolve(StockItemWorldData.Fuel fuel);
    }
    public static final FuelResolver CONSTANT_FUEL = fuel -> {
        int amount=fuel.amount() instanceof NbtCodec.IntTag n?n.value():0;
        float speed=fuel.speed() instanceof NbtCodec.FloatTag n?n.value():1;
        return new Fuel(amount,speed);
    };
    /** Only the original stock fuel references, evaluated from the
     * verified native context provider table. Literal amounts are constants,
     * not quotients; only authored cooking-time providers have a divisor. */
    public static FuelResolver stockFuel(Kind kind) {
        boolean fast=kind==Kind.BLAST_FURNACE||kind==Kind.SMOKER;
        return fuel -> {
            int amount;
            if(fuel.amount() instanceof NbtCodec.IntTag n)amount=n.value();
            else if(fuel.amount() instanceof NbtCodec.StringTag s)amount=StockContextProviders.fuelAmount(s.value(),fast);
            else throw new IllegalStateException("unknown stock fuel amount");
            float speed=fuel.speed() instanceof NbtCodec.FloatTag f?f.value():
                    fuel.speed() instanceof NbtCodec.StringTag s?StockContextProviders.fuelSpeed(s.value(),fast):1f;
            return new Fuel(amount,speed);
        };
    }

    private final Kind kind;
    private final StockStationRecipes recipes;
    private final StockMapScaling maps;
    private final Stack[] slots;
    // RecipesUsed is the native JavaHashMap, not recipe completion order.
    // Its traversal orders the saved keys and eventual XP/recipe receipts.
    private java.util.HashMap<String,Integer> used=new java.util.HashMap<>(16);
    private int selected, burn, burnTotal, progress, total=200, brewFuel, totalBrew=400, totalFuel=20;
    private float speed=1;
    private StockStationRecipes.Cook cookingHint;
    record HeatTurn(boolean clocks,boolean stacks,boolean used,boolean litEdge,boolean lit){
        boolean touched(){return stacks||litEdge;}
    }
    private static final HeatTurn[] HEAT_TURNS=heatTurns();
    private static HeatTurn[] heatTurns(){
        var out=new HeatTurn[32];for(int i=0;i<out.length;i++)out[i]=new HeatTurn((i&1)!=0,(i&2)!=0,(i&4)!=0,(i&8)!=0,(i&16)!=0);return out;
    }
    private HeatTurn heatTurn=HEAT_TURNS[0];
    record HeatRuntime(StockStationRecipes.Cook hint,HeatTurn turn){}
    HeatRuntime heatRuntime(){return new HeatRuntime(cookingHint,heatTurn);}
    void restoreHeatRuntime(HeatRuntime kept){cookingHint=kept.hint();heatTurn=kept.turn();}
    HeatTurn heatTurn(){return heatTurn;}
    String cookingHintId(){return cookingHint==null?null:cookingHint.id();}
    StockStationRecipes.Cook cookingCandidate(Stack stack){
        if(!kind.furnace()||stack==null||stack.count()<=0)return null;
        var first=recipes.cooking(kind.heat,stack);
        if(cookingHint==first||cookingHint==null)return first;
        if(cookingHint.heat()==kind.heat&&cookingHint.input().matches(stack))return cookingHint;
        return first;
    }
    void rememberCookingHint(StockStationRecipes.Cook recipe){
        if(recipe==null)return;
        if(!kind.furnace()||recipe.heat()!=kind.heat)throw new IllegalArgumentException("foreign heater hint");
        cookingHint=recipe;
    }
    private StockStationRecipes.Cook cachedCooking(Stack stack){var result=cookingCandidate(stack);rememberCookingHint(result);return result;}
    private String brewingItem;
    private StockStationRecipes.Brew brewingHint;
    record BrewTurn(boolean changed,boolean completed){}
    private static final BrewTurn NO_BREW=new BrewTurn(false,false),ACTIVE_BREW=new BrewTurn(true,false),COMPLETE_BREW=new BrewTurn(true,true);
    private BrewTurn brewTurn=NO_BREW;
    record BrewRuntime(String ingredient,StockStationRecipes.Brew hint,BrewTurn turn){}
    BrewRuntime brewingRuntime(){return new BrewRuntime(brewingItem,brewingHint,brewTurn);}
    void restoreBrewingRuntime(BrewRuntime kept){brewingItem=kept.ingredient();brewingHint=kept.hint();brewTurn=kept.turn();}
    BrewTurn brewingTurn(){return brewTurn;}
    private String resultRecipe;
    private boolean verifiedStockTrim;
    void enableVerifiedStockTrim(){
        if(kind!=Kind.SMITHING)throw new IllegalStateException("stock trim requires smithing");
        verifiedStockTrim=true;
    }

    public StockStationMenu(Kind kind,StockStationRecipes recipes){this(kind,recipes,null);}
    StockStationMenu(Kind kind,StockStationRecipes recipes,StockMapScaling maps) {
        this.kind=Objects.requireNonNull(kind);this.recipes=Objects.requireNonNull(recipes);this.maps=maps;
        if(kind==Kind.CARTOGRAPHY&&maps==null)throw new IllegalArgumentException("cartography requires its saved map owner");
        slots=new Stack[kind.slots()];
    }
    public Kind kind() { return kind; }
    public int size() { return slots.length; }
    public Stack slot(int n) { return slots[n]; }
    public int resultSlot() {
        return switch(kind) {
            case STONECUTTER -> 1;
            case SMITHING -> 3;
            case FURNACE,BLAST_FURNACE,SMOKER,CARTOGRAPHY -> 2;
            default -> -1;
        };
    }
    public boolean mayPlace(int n,Stack s) {
        if (n<0||n>=size()||s==null||n==resultSlot()) return false;
        if(kind==Kind.CARTOGRAPHY)return n==0?mapId(s)!=null:n==1&&Set.of("minecraft:map","minecraft:paper","minecraft:glass_pane").contains(StockItemData.name(s.item()));
        if (kind==Kind.SMITHING) {
            for (var r:recipes.smiths()) {
                var ingredient=switch(n) { case 0->r.template();case 1->r.base();case 2->r.addition();default->null; };
                if (ingredient!=null&&ingredient.matches(s)) return true;
            }
            return false;
        }
        if (kind==Kind.BREWING_STAND) {
            if(n<3)return recipes.acceptsBottle(s);
            if(n==3)return recipes.acceptsReagent(s);
            return fuel(s,Component.BREWING_FUEL)!=null;
        }
        if (kind.furnace()&&n==1)
            return fuel(s,Component.COOKING_FUEL)!=null||StockItemData.name(s.item()).equals("minecraft:bucket");
        return true;
    }
    public int maximum(int n,Stack s) {
        if(kind==Kind.BREWING_STAND&&n<3)return 1;
        if(kind.furnace()&&n==1&&StockItemData.name(s.item()).equals("minecraft:bucket"))return 1;
        var max=ScalarItemStacks.builtin().effective(s,Component.MAX_STACK_SIZE);
        return max instanceof ScalarItemStacks.NumberValue v?v.value():1;
    }
    /** Ordered destinations for a shift-click from the player's inventory. */
    public List<Integer> quickTargets(Stack stack) {
        if(stack==null)return List.of();
        if(kind.furnace()) {
            if(recipes.cooking(kind.heat,stack)!=null)return List.of(0);
            if(fuel(stack,Component.COOKING_FUEL)!=null)return List.of(1);
            return List.of();
        }
        if(kind==Kind.BREWING_STAND) {
            if(fuel(stack,Component.BREWING_FUEL)!=null)return List.of(4,3);
            if(recipes.acceptsReagent(stack))return List.of(3);
            if(recipes.acceptsBottle(stack))return List.of(0,1,2);
            return List.of();
        }
        if(kind==Kind.CARTOGRAPHY)return mayPlace(0,stack)?List.of(0):mayPlace(1,stack)?List.of(1):List.of();
        if(kind==Kind.STONECUTTER)return recipes.cutsFor(stack).isEmpty()?List.of():List.of(0);
        var targets=new ArrayList<Integer>();
        for(int i=0;i<3;i++)if(mayPlace(i,stack))targets.add(i);
        return List.copyOf(targets);
    }
    /** Mutations of inputs refresh virtual results. Result removal is completed by onTake. */
    /** Hydration is not input_set: only an actual slot mutation owns that retained hint. */
    void restoreHeldSlot(int n,Stack stack){if(kind.virtual())throw new IllegalStateException("not a held station");slots[n]=stack;}
    public void setSlot(int n,Stack stack) {
        if(n<0||n>=size())throw new IndexOutOfBoundsException(n);
        Stack old=slots[n];
        // Native input_set reads the prior effective component patch and
        // current saved speed, not merely the item ID or nominal recipe time.
        if(kind.furnace()&&n==0&&(stack==null||!sameSavedComponents(old,stack))) {
            var cook=cachedCooking(stack);
            total=cook==null?200:totalCookTime(cook.time(),speed);
            progress=0;
        }
        slots[n]=stack;
        if(kind==Kind.STONECUTTER&&n==0&&!sameItem(old,stack))selected=-1;
        if(n!=resultSlot())refresh();
    }
    private static boolean sameItem(Stack a,Stack b) { return a==null?b==null:b!=null&&a.item()==b.item(); }
    /** The currently admitted command owners. Brewing admits ordinary stock ingredients, bottles and fuel. */
    boolean commandAccepts(int n,Stack stack){
        if(n<0||n>=size())return false;
        if(kind.furnace())return true;
        return kind==Kind.BREWING_STAND&&(stack==null||mayPlace(n,stack)&&stack.count()<=maximum(n,stack));
    }
    /** Native station setItem; brewing keeps its live reagent identity and clocks until its next tick. */
    boolean commandSetSlot(int n,Stack stack,float savedSpeed)throws ProtocolException {
        if(!commandAccepts(n,stack))throw new IllegalArgumentException("station command slot");
        if(kind==Kind.BREWING_STAND){
            slots[n]=stack;
            return true; // Brewing's native set_item_changed always touches the container.
        }
        boolean touch=n==0&&(stack==null||!sameCommandInput(slots[n],stack));
        slots[n]=stack;
        if(touch){
            var recipe=cachedCooking(stack);
            total=recipe==null?200:totalCookTime(recipe.time(),savedSpeed);
            progress=0;
        }
        return touch;
    }
    private static boolean sameCommandInput(Stack a,Stack b)throws ProtocolException{
        if(a==null||a.item()!=b.item())return false;
        if(a.patch().equals(b.patch()))return true;
        // Native same_components compares the saved component patch by key, not
        // count or the transport's component order. Respect nested text and raw NBT.
        var x=StockItemData.toSavedPlay(a).children().get("components");
        var y=StockItemData.toSavedPlay(b).children().get("components");
        var first=x instanceof NbtCodec.CompoundTag c?c.children():Map.<String,NbtCodec.Tag>of();
        var second=y instanceof NbtCodec.CompoundTag c?c.children():Map.<String,NbtCodec.Tag>of();
        if(first.size()!=second.size())return false;
        for(var entry:first.entrySet())if(!calcite.wire.StockComponentEquality.component(entry.getKey(),entry.getValue(),second.get(entry.getKey())))return false;
        return true;
    }
    private static boolean sameSavedComponents(Stack a,Stack b){
        try{return sameCommandInput(a,b);}
        catch(ProtocolException malformed){throw new IllegalStateException("invalid held stock furnace stack",malformed);}
    }
    static int totalCookTime(int time,float speed){
        return speed>0?(int)Math.ceil((float)time/speed):time;
    }
    private static Integer mapId(Stack stack){
        if(stack==null||!ScalarItemStacks.stockFilledMap(StockItemData.name(stack.item())))return null;
        var id=ScalarItemStacks.builtin().effective(stack,Component.MAP_ID);
        return id instanceof ScalarItemStacks.NumberValue n&&n.value()>=0?n.value():null;
    }
    private void refreshCartography(){
        slots[2]=null;
        var id=mapId(slots[0]);
        if(id==null||slots[1]==null||!mayPlace(1,slots[1]))return;
        try{
            var source=maps.snapshot(id);
            if(source==null)return;
            String extra=StockItemData.name(slots[1].item());
            if(extra.equals("minecraft:map")){
                if(maximum(0,slots[0])>=2)slots[2]=new Stack(slots[0].item(),2,slots[0].patch());
                return;
            }
            // Native map_post_processed only changes the classic filled_map.
            // A variant clone is an ordinary same-item stack; do not open
            // the transient preview codec to variant glass/paper results.
            if(!StockItemData.name(slots[0].item()).equals("minecraft:filled_map")
                    ||source.locked()||maximum(0,slots[0])<1)return;
            calcite.wire.StockItemTransient.MapStep step;
            if(extra.equals("minecraft:paper")&&source.scale()<4)step=calcite.wire.StockItemTransient.MapStep.SCALE;
            else if(extra.equals("minecraft:glass_pane")&&maps.savedOnlyLockSource(id,source))
                step=calcite.wire.StockItemTransient.MapStep.LOCK;
            else return;
            var patch=new ArrayList<>(slots[0].patch());
            patch.add(new ScalarItemStacks.Change(Component.MAP_POST_PROCESSING,step));
            var preview=new Stack(slots[0].item(),1,patch);
            ScalarItemStacks.builtin().ordinaryCartographyResult(preview);
            slots[2]=preview;
        }catch(java.io.UncheckedIOException | ProtocolException unavailable){/* unsupported saved map */}
    }
    void consumeCartographyResult(){
        if(kind!=Kind.CARTOGRAPHY||slots[0]==null||slots[1]==null)
            throw new IllegalStateException("cartography result without inputs");
        slots[0]=shrink(slots[0],1);slots[1]=shrink(slots[1],1);refreshCartography();
    }
    private void refresh() {
        if(kind==Kind.CARTOGRAPHY)refreshCartography();
        else if(kind==Kind.STONECUTTER) {
            var cuts=recipes.cutsFor(slots[0]);
            if(selected>=cuts.size())selected=-1;
            slots[1]=selected<0?null:cuts.get(selected).result();
            resultRecipe=selected<0?null:cuts.get(selected).id();
        } else if(kind==Kind.SMITHING) {
            var r=recipes.smithing(slots[0],slots[1],slots[2]);
            slots[3]=r==null||r.pattern()!=null&&!verifiedStockTrim?null:r.assemble(slots[0],slots[1],slots[2]);
            if(slots[3]!=null&&r.pattern()!=null){
                // Validate the exact produced stack before a result may be published.
                // The existing stock/guest/creative input codecs remain unchanged.
                var trim=ScalarItemStacks.builtin().effective(slots[3],Component.TRIM);
                if(!ScalarItemStacks.liveStockTrim(StockItemData.name(slots[3].item()),slots[3].count(),trim))
                    slots[3]=null;
            }
            resultRecipe=slots[3]==null?null:r.id();
        }
    }
    /** The index is relative to the current input's cuts. An invalid pick is accepted without
     * changing the result, while an unchanged pick is ignored.
     */
    public boolean select(int index) {
        if(kind!=Kind.STONECUTTER||index==selected)return false;
        if(index>=0&&index<recipes.cutsFor(slots[0]).size()) {
            selected=index;
            refresh();
        }
        return true;
    }
    public int selected() { return selected; }
    /** Call after a successful result transfer and after removing the transferred output. */
    public Receipt onTake(int n) {
        if(n!=resultSlot())return null;
        if(kind.furnace())return null;
        if(resultRecipe==null)return null;
        var inputs=new ArrayList<Stack>();
        int count=kind==Kind.STONECUTTER?1:3;
        for(int i=0;i<count;i++) { inputs.add(slots[i]);slots[i]=shrink(slots[i],1); }
        var receipt=new Receipt(resultRecipe,inputs,kind==Kind.STONECUTTER,kind==Kind.SMITHING);
        refresh();return receipt;
    }
    private static Stack shrink(Stack s,int count) {
        return s==null||s.count()<=count?null:new Stack(s.item(),s.count()-count,s.patch());
    }
    private static StockItemWorldData.Fuel fuel(Stack s,Component type) {
        return s!=null&&ScalarItemStacks.builtin().effective(s,type) instanceof StockItemWorldData.Fuel f?f:null;
    }
    private static Stack remainder(Stack s){return StockPlayerRecipes.ordinaryRemainder(s);}
    /** A successful result transfer can claim accumulated furnace recipes and their experience. */
    public Cooked claimCooked(RandomGenerator random) {
        var awarded=new LinkedHashMap<String,Integer>();
        var experience=new ArrayList<Integer>();
        // CAL-3028: every registered recipe is awarded, including non-cooking ones.
        // Only a cooking recipe contributes XP, with a draw for a nonzero fraction.
        for(var e:used.entrySet()) {
            if(!recipes.registered(e.getKey()))continue;
            awarded.put(e.getKey(),e.getValue());
            Float value=recipes.cookingExperience(e.getKey());
            if(value==null)continue;
            float exact=(float)e.getValue()*value;
            int amount=(int)Math.floor(exact);
            float fraction=exact-(float)amount;
            if(fraction!=0&&random.nextFloat()<fraction)amount++;
            if(amount>0)experience.add(amount);
        }
        var receipt=new Cooked(awarded,experience);used=new java.util.HashMap<>(16);return receipt;
    }
    /** One server tick. Returned stacks are crafting remainders that must be dropped by the world. */
    public List<Stack> tick(FuelResolver resolver) {
        var drops=new ArrayList<Stack>();
        if(kind.furnace()) furnaceTick(resolver,drops);
        else if(kind==Kind.BREWING_STAND)brewTick(resolver,drops);
        return List.copyOf(drops);
    }
    private void consume(int slot,List<Stack> drops) {
        Stack original=slots[slot], rest=remainder(original), left=shrink(original,1);
        if(left==null)slots[slot]=rest;
        else { slots[slot]=left;if(rest!=null)drops.add(rest); }
    }
    private static final int WET_SPONGE=StockItemData.id("minecraft:wet_sponge"),
            BUCKET=StockItemData.id("minecraft:bucket"),WATER_BUCKET=StockItemData.id("minecraft:water_bucket");
    private void furnaceTick(FuelResolver resolver,List<Stack> drops) {
        int oldBurn=burn,oldBurnTotal=burnTotal,oldProgress=progress,oldTotal=total,oldSpeed=Float.floatToRawIntBits(speed);
        boolean wasLit=burn>0,stacksChanged=false,usedChanged=false;
        if(wasLit)burn--;
        boolean lit=burn>0;
        // Native quickCheck retains its last successful recipe even on a
        // subsequent miss; blocked results still update the recipe hint.
        if(lit||slots[0]!=null&&slots[1]!=null) {
            if(slots[0]==null)progress=0;
            else{
                var recipe=cachedCooking(slots[0]);
                if(recipe!=null){
                    if(!fitsOutput(recipe.result(),slots[2]))progress=0;
                    else{
                        if(!lit){
                            var f=fuel(slots[1],Component.COOKING_FUEL);
                            var resolved=f==null?new Fuel(0,1):resolver.resolve(f);
                            burn=burnTotal=resolved.amount();speed=resolved.speed();
                            if(total>0&&progress<total){
                                float ratio=(float)progress/total;
                                total=totalCookTime(recipe.time(),speed);
                                progress=(int)Math.ceil(ratio*(float)total);
                            }
                            if(burn>0){consume(1,drops);lit=true;stacksChanged=true;}
                        }
                        if(!lit)progress=0;
                        else if(++progress>=total){
                            progress=0;total=totalCookTime(recipe.time(),speed);
                            Stack out=recipe.result(),old=slots[2];
                            slots[2]=old==null?out:new Stack(old.item(),old.count()+out.count(),old.patch());
                            // Native burn fills a bucket before consuming the sponge.
                            if(slots[0].item()==WET_SPONGE&&slots[1]!=null&&slots[1].item()==BUCKET)
                                slots[1]=new Stack(WATER_BUCKET,1,List.of());
                            slots[0]=shrink(slots[0],1);used.merge(recipe.id(),1,Integer::sum);stacksChanged=true;usedChanged=true;
                        }
                    }
                }
            }
        }else if(progress>0)progress=Math.min(Math.max(0,progress-2),Math.max(0,total));
        boolean clocks=oldBurn!=burn||oldBurnTotal!=burnTotal||oldProgress!=progress||oldTotal!=total||oldSpeed!=Float.floatToRawIntBits(speed);
        heatTurn=HEAT_TURNS[(clocks?1:0)|(stacksChanged?2:0)|(usedChanged?4:0)|(wasLit!=lit?8:0)|(lit?16:0)];
    }
    private boolean fitsOutput(Stack out,Stack old) {
        if(old==null)return true;
        return sameSavedComponents(old,out)&&old.count()+out.count()<=Math.min(99,maximum(2,out));
    }
    private StockStationRecipes.Brew cachedBrew(Stack bottle,Stack reagent){
        if(bottle==null||reagent==null||bottle.count()<=0||reagent.count()<=0)return null;
        var match=brewingHint!=null&&brewingHint.matches(bottle,reagent)?brewingHint:recipes.brewing(bottle,reagent);
        if(match!=null)brewingHint=match;return match;
    }
    private boolean brewable(){
        if(!recipes.acceptsReagent(slots[3]))return false;
        for(int i=0;i<3;i++)if(cachedBrew(slots[i],slots[3])!=null)return true;
        return false;
    }
    private void brewTick(FuelResolver resolver,List<Stack> drops) {
        boolean changed=false,completed=false;
        if(brewFuel<=0) {
            var f=fuel(slots[4],Component.BREWING_FUEL);
            if(f!=null) {
                var resolved=resolver.resolve(f);
                // Native keeps the resolved raw speed. Only duration
                // calculation uses 1 when the value is not positive.
                brewFuel=totalFuel=resolved.amount();speed=resolved.speed();
                consume(4,drops);changed=true;
            }
        }
        boolean can=brewable();
        if(progress>0) {
            --progress;changed=true;
            // Native completion tests brewability before reagent identity.
            // A different valid reagent on the last turn still completes.
            if(progress==0&&can) {
                for(int i=0;i<3;i++){var recipe=cachedBrew(slots[i],slots[3]);if(recipe!=null)slots[i]=recipe.result();}
                consume(3,drops);completed=true;
            } else if(!can||!Objects.equals(brewingItem,slots[3]==null?null:StockItemData.name(slots[3].item())))progress=0;
        } else if(can&&brewFuel>0) {
            brewFuel--;float effective=speed>0?speed:1;
            progress=(int)Math.ceil((double)(400f/effective));totalBrew=progress;
            brewingItem=StockItemData.name(slots[3].item());changed=true;
        }
        brewTurn=completed?COMPLETE_BREW:changed?ACTIVE_BREW:NO_BREW;
    }
    /** Vanilla data-slot order for a block-backed menu. */
    public int[] data() {
        if(kind.furnace())return new int[]{burn,burnTotal,progress,total};
        if(kind==Kind.BREWING_STAND)return new int[]{progress,brewFuel};
        return new int[0];
    }
    /** Restore saved data slots with the block's saved inventory before attaching viewers. */
    public void restoreData(int[] data,float speed,Map<String,Integer> recipesUsed) {restoreData(data,speed,recipesUsed,true);}
    void restoreData(int[] data,float speed,Map<String,Integer> recipesUsed,boolean first) {
        if(kind.furnace()&&data.length==4) {
            burn=data[0];burnTotal=data[1];progress=data[2];total=data[3];
            if(first){cookingHint=null;heatTurn=HEAT_TURNS[burn>0?16:0];}
        } else if(kind==Kind.BREWING_STAND&&data.length==2) {
            progress=data[0];brewFuel=data[1];
            if(first){brewingItem=progress>0&&slots[3]!=null?StockItemData.name(slots[3].item()):null;brewingHint=null;brewTurn=NO_BREW;}
        } else if(data.length!=0)throw new IllegalArgumentException("invalid station data");
        this.speed=speed;
        if(first||!used.equals(recipesUsed)){used=new java.util.HashMap<>(16);used.putAll(recipesUsed);}
    }
    public float speed() { return speed; }
    public int totalBrew() { return totalBrew; }
    public int totalFuel() { return totalFuel; }
    public void brewingTotals(int time,int fuel) { totalBrew=time;totalFuel=fuel; }
    public Map<String,Integer> recipesUsed() { return Collections.unmodifiableMap(new LinkedHashMap<>(used)); }
}
