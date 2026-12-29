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
    /** Stock context providers evaluate fast-cooking blocks at twice the normal rate. */
    public static FuelResolver stockFuel(Kind kind) {
        boolean fast=kind==Kind.BLAST_FURNACE||kind==Kind.SMOKER;
        return fuel -> {
            int amount;
            if(fuel.amount() instanceof NbtCodec.IntTag n)amount=n.value();
            else if(fuel.amount() instanceof NbtCodec.StringTag s) amount=switch(s.value()) {
                case "minecraft:brewing/uses_default" -> 20;
                case "minecraft:cooking/time_bamboo","minecraft:cooking/time_dry_plants",
                     "minecraft:cooking/time_wood_items_extra_small","minecraft:cooking/time_wool" -> 100;
                case "minecraft:cooking/time_blaze_rod" -> 2400;
                case "minecraft:cooking/time_boats" -> 1200;
                case "minecraft:cooking/time_coal" -> 1600;
                case "minecraft:cooking/time_coal_block" -> 16000;
                case "minecraft:cooking/time_dried_kelp_block" -> 4001;
                case "minecraft:cooking/time_hanging_signs" -> 800;
                case "minecraft:cooking/time_lava_bucket" -> 20000;
                case "minecraft:cooking/time_roots","minecraft:cooking/time_wood_blocks",
                     "minecraft:cooking/time_wood_items_small" -> 300;
                case "minecraft:cooking/time_wood_items_large" -> 200;
                case "minecraft:cooking/time_wood_slabs" -> 150;
                case "minecraft:cooking/time_wool_carpets" -> 67;
                case "minecraft:cooking/time_wool_slabs" -> 50;
                default -> throw new IllegalStateException("unknown stock fuel provider "+s.value());
            };
            else throw new IllegalStateException("unknown stock fuel amount");
            if(fuel.kind()==StockItemWorldData.FuelKind.COOKING&&fast)amount/=2;
            float speed=fuel.speed() instanceof NbtCodec.FloatTag f?f.value():
                    fuel.kind()==StockItemWorldData.FuelKind.COOKING&&fast?2:1;
            return new Fuel(amount,speed);
        };
    }

    private final Kind kind;
    private final StockStationRecipes recipes;
    private final StockMapScaling maps;
    private final Stack[] slots;
    private final LinkedHashMap<String,Integer> used=new LinkedHashMap<>();
    private int selected, burn, burnTotal, progress, total=200, brewFuel, totalBrew=400, totalFuel=20;
    private float speed=1;
    private String brewingItem;
    private String resultRecipe;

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
    public void setSlot(int n,Stack stack) {
        if(n<0||n>=size())throw new IndexOutOfBoundsException(n);
        Stack old=slots[n];slots[n]=stack;
        if(kind.furnace()&&n==0&&!sameItem(old,stack)) {
            progress=0;
            var cook=recipes.cooking(kind.heat,stack);
            total=cook==null?200:cook.time();
        }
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
            var recipe=recipes.cooking(kind.heat,stack);
            total=recipe==null?200:savedSpeed>0?(int)Math.ceil((float)recipe.time()/savedSpeed):recipe.time();
            progress=0;
        }
        return touch;
    }
    private static boolean sameCommandInput(Stack a,Stack b)throws ProtocolException{
        if(a==null||a.item()!=b.item())return false;
        if(a.patch().isEmpty()&&b.patch().isEmpty())return true;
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
            slots[3]=r==null?null:r.assemble(slots[0],slots[1],slots[2]);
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
    private static Stack remainder(Stack s) {
        if(s==null)return null;
        return switch(StockItemData.name(s.item())) {
            case "minecraft:lava_bucket","minecraft:water_bucket","minecraft:milk_bucket" ->
                    new Stack(StockItemData.id("minecraft:bucket"),1,List.of());
            case "minecraft:honey_bottle" -> new Stack(StockItemData.id("minecraft:glass_bottle"),1,List.of());
            default -> null;
        };
    }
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
        var receipt=new Cooked(awarded,experience);used.clear();return receipt;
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
    private void furnaceTick(FuelResolver resolver,List<Stack> drops) {
        if(burn>0)burn--;
        var recipe=recipes.cooking(kind.heat,slots[0]);
        boolean fits=recipe!=null&&fitsOutput(recipe.result(),slots[2]);
        if(burn==0&&fits) {
            var f=fuel(slots[1],Component.COOKING_FUEL);
            if(f!=null) {
                var resolved=resolver.resolve(f);
                burn=burnTotal=Math.max(0,resolved.amount());
                speed=resolved.speed()>0?resolved.speed():1;
                if(burn>0) {
                    consume(1,drops);
                    if(total>0&&progress<total) {
                        float ratio=(float)progress/total;
                        total=Math.max(1,(int)Math.ceil(recipe.time()/speed));
                        progress=(int)Math.ceil(ratio*total);
                    }
                }
            }
        }
        if(burn>0) {
            if(fits) {
                if(++progress>=total) {
                    progress=0;total=Math.max(1,(int)Math.ceil(recipe.time()/speed));
                    Stack out=recipe.result(), old=slots[2];
                    slots[2]=old==null?out:new Stack(old.item(),old.count()+out.count(),old.patch());
                    slots[0]=shrink(slots[0],1);used.merge(recipe.id(),1,Integer::sum);
                }
            } else progress=0;
        } else if(progress>0)progress=Math.min(Math.max(0,progress-2),Math.max(0,total));
    }
    private boolean fitsOutput(Stack out,Stack old) {
        if(old==null)return true;
        return old.item()==out.item()&&old.patch().equals(out.patch())&&old.count()+out.count()<=maximum(2,old);
    }
    private void brewTick(FuelResolver resolver,List<Stack> drops) {
        if(brewFuel<=0) {
            var f=fuel(slots[4],Component.BREWING_FUEL);
            if(f!=null) {
                var resolved=resolver.resolve(f);
                brewFuel=totalFuel=Math.max(0,resolved.amount());speed=resolved.speed()>0?resolved.speed():1;
                consume(4,drops);
            }
        }
        // Native isBrewable only needs the first match; completion needs each match once.
        // The reagent and bottles are unmodified between the check and assembly.
        var r0=recipes.brewing(slots[0],slots[3]);
        var r1=(progress==1 || r0==null)?recipes.brewing(slots[1],slots[3]):null;
        var r2=(progress==1 || r0==null&&r1==null)?recipes.brewing(slots[2],slots[3]):null;
        boolean can=r0!=null||r1!=null||r2!=null;
        if(progress>0) {
            --progress;
            if(progress==0&&can) {
                if(r0!=null)slots[0]=r0.result();
                if(r1!=null)slots[1]=r1.result();
                if(r2!=null)slots[2]=r2.result();
                consume(3,drops);
            } else if(!can||!Objects.equals(brewingItem,slots[3]==null?null:StockItemData.name(slots[3].item())))progress=0;
        } else if(can&&brewFuel>0) {
            brewFuel--;progress=Math.max(1,(int)Math.ceil(400/speed));totalBrew=progress;
            brewingItem=StockItemData.name(slots[3].item());
        }
    }
    /** Vanilla data-slot order for a block-backed menu. */
    public int[] data() {
        if(kind.furnace())return new int[]{burn,burnTotal,progress,total};
        if(kind==Kind.BREWING_STAND)return new int[]{progress,brewFuel};
        return new int[0];
    }
    /** Restore saved data slots with the block's saved inventory before attaching viewers. */
    public void restoreData(int[] data,float speed,Map<String,Integer> recipesUsed) {
        if(kind.furnace()&&data.length==4) {
            burn=data[0];burnTotal=data[1];progress=data[2];total=data[3];
        } else if(kind==Kind.BREWING_STAND&&data.length==2) {
            progress=data[0];brewFuel=data[1];
            brewingItem=slots[3]==null?null:StockItemData.name(slots[3].item());
        } else if(data.length!=0)throw new IllegalArgumentException("invalid station data");
        this.speed=speed>0?speed:1;
        used.clear();used.putAll(recipesUsed);
    }
    public float speed() { return speed; }
    public int totalBrew() { return totalBrew; }
    public int totalFuel() { return totalFuel; }
    public void brewingTotals(int time,int fuel) { totalBrew=time;totalFuel=fuel; }
    public Map<String,Integer> recipesUsed() { return Collections.unmodifiableMap(new LinkedHashMap<>(used)); }
}
