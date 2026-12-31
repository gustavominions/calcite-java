package calcite.runtime;

import calcite.game.BlockPos;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.wire.StockRecipeUpdate.Heat;
import calcite.world.StockItemData;
import calcite.world.VanillaWorldRegistries;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.Arrays;

/** The live owner of furnace and brewing-stand inventories and their saved block entities. */
public final class LiveStockStations {
    @FunctionalInterface interface Drops {
        /** Reserve drops before committing a processing tick. Null means no room to publish. */
        Runnable reserve(BlockPos pos,List<Stack> stacks) throws IOException;
    }
    private static final class Entry {
        final StockStationMenu menu;
        CompoundTag saved;
        int shownBottles=-1;
        Entry(StockStationMenu menu,CompoundTag saved) { this.menu=menu;this.saved=saved; }
    }
    private final LivePlayWorld world;
    private final TicketedStockLevel level;
    private final LiveBlockUpdates blocks;
    private final StockStationRecipes recipes;
    private final Map<BlockPos,Entry> active=new HashMap<>();
    private final Map<BlockPos,StockStationRecipes.Cook> campfireHints=new HashMap<>();
    private Drops drops=(pos,stacks)->null;
    private Drops brewingDrops=(pos,stacks)->drops.reserve(pos,stacks);
    private Drops nativeCampfireDrops;

    LiveStockStations(LivePlayWorld world,TicketedStockLevel level,LiveBlockUpdates blocks,StockStationRecipes recipes) {
        this.world=world;this.level=level;this.blocks=blocks;this.recipes=recipes;
        if(blocks!=null)blocks.stationLifecycle(this,pos->{active.remove(pos);campfireHints.remove(pos);},chunk->{
            active.keySet().removeIf(pos->pos.chunk().equals(chunk));
            campfireHints.keySet().removeIf(pos->pos.chunk().equals(chunk));
        });
    }
    void bindNativeBrewingSpills(LiveItemEntities items){
        if(blocks!=null&&blocks.stationLevelRandom() instanceof StockLevelRandom random){
            brewingDrops=(pos,stacks)->items.prepareOrdinaryBrewRemainder(pos,stacks,random).map(drop->(Runnable)drop::commit).orElse(null);
        }
    }
    void bindNativeCampfireSpills(LiveItemEntities items){
        if(blocks!=null&&blocks.stationLevelRandom() instanceof StockLevelRandom random&&items.nativeCampfireSpillSource()){
            nativeCampfireDrops=(pos,stacks)->items.prepareOrdinaryCampfireSpills(pos,stacks,random)
                    .map(drop->(Runnable)drop::commit).orElse(null);
        }
    }
    void drops(Drops sink) { drops=java.util.Objects.requireNonNull(sink); }
    /** Create the per-view state of a station without a block entity. */
    StockStationMenu virtual(StockStationMenu.Kind kind){return virtual(kind,null);}
    StockStationMenu virtual(StockStationMenu.Kind kind,StockMapScaling maps) {
        if(!kind.virtual())throw new IllegalArgumentException("station requires a block entity");
        return new StockStationMenu(kind,recipes,maps);
    }
    long gameTime(){return world.gameTime();}
    void cartographySound(BlockPos pos){blocks.cartographySound(pos);}
    private static boolean campfire(CompoundTag tag) {
        return new StringTag("minecraft:campfire").equals(tag.children().get("id"));
    }
    private boolean campfireState(BlockPos pos) {
        var state=world.state(pos);
        if(state.isEmpty())return false;
        String name=VanillaWorldRegistries.v26_4_1().commandText(state.getAsInt());
        return name.startsWith("minecraft:campfire[")||name.startsWith("minecraft:soul_campfire[");
    }
    private static CompoundTag slotted(Stack stack,int slot)throws IOException {
        var item=StockItemData.toSavedPlay(stack);
        var fields=new HashMap<String,Tag>(16);
        fields.put("Slot",new ByteTag((byte)slot));fields.putAll(item.children());
        return new CompoundTag(fields);
    }
    private static Stack[] campfireItems(CompoundTag entity) {
        var out=new Stack[4];
        if(entity.children().get("Items") instanceof ListTag list) for(var tag:list.elements()) {
            if(!(tag instanceof CompoundTag item))continue;
            int slot=number(item.children().get("Slot"),-1)&255;
            if(slot>=4)continue;
            var read=StockItemData.fromOwnedStockPlay(item);
            if(read.status()!=StockItemData.Read.DecodedStatus.OK||read.stack()==null)return null;
            out[slot]=read.stack();
        }
        return out;
    }
    private static int[] four(CompoundTag entity,String key) {
        return entity.children().get(key) instanceof IntArrayTag a?Arrays.copyOf(a.value(),4):new int[4];
    }
    private static ListTag campfireItems(Stack[] items)throws IOException {
        var list=new ArrayList<Tag>();
        for(int n=0;n<items.length;n++)if(items[n]!=null)list.add(slotted(items[n],n));
        return new ListTag(list.isEmpty()?0:10,list);
    }
    /** Place one item on a campfire. Returns 1 for placement, 0 for full, and -1 for a nonrecipe. */
    public int campfireUse(BlockPos pos,Stack held)throws IOException {
        if(held==null||!campfireState(pos))return -1;
        var saved=world.blockEntity(pos);
        var recipe=recipes.cooking(Heat.CAMPFIRE,held);
        if(saved.isEmpty()||!campfire(saved.orElseThrow())||recipe==null)return -1;
        var entity=saved.orElseThrow();
        var items=campfireItems(entity);
        if(items==null)return -1;
        for(int n=0;n<4;n++)if(items[n]==null) {
            var times=four(entity,"CookingTimes");
            var totals=four(entity,"CookingTotalTimes");
            times[n]=0;totals[n]=recipe.time();
            items[n]=new Stack(held.item(),1,held.patch());
            world.blockEntityFields(pos,Map.of("Items",campfireItems(items),"CookingTimes",new IntArrayTag(times),
                    "CookingTotalTimes",new IntArrayTag(totals)));
            blocks.analogChanged(pos);
            publishCampfire(pos);
            return 1;
        }
        return 0;
    }
    private void publishCampfire(BlockPos pos) throws IOException {
        // The campfire's update tag contains its four visible stacks.
        var tag=world.blockEntity(pos).orElseThrow(()->new IOException("campfire lost its block entity"));
        var projection=calcite.world.FreshStockLighting.project(new calcite.world.ChunkPos(pos.x()>>4,pos.z()>>4),tag);
        if(projection.isPresent()) {
            // Publication is supplied by the dimension owner.
            campfireUpdates.accept(new calcite.wire.PlayBlockEntityDataPacket(
                    new calcite.world.BlockPos(pos.x(),pos.y(),pos.z()),projection.orElseThrow().kind(),
                    new CompoundTag(Map.of("Items",tag.children().getOrDefault("Items",new ListTag(0,List.of()))))));
        }
    }
    private java.util.function.Consumer<calcite.wire.PlayBlockEntityDataPacket> campfireUpdates=packet->{};
    void campfireUpdates(java.util.function.Consumer<calcite.wire.PlayBlockEntityDataPacket> sink) {
        campfireUpdates=java.util.Objects.requireNonNull(sink);
    }
    @FunctionalInterface interface CookedCampfireUpdate{
        void publish(BlockPos pos,int state,calcite.wire.PlayBlockEntityDataPacket data);
    }
    private CookedCampfireUpdate cookedCampfireUpdate;
    void cookedCampfireUpdate(CookedCampfireUpdate output){cookedCampfireUpdate=java.util.Objects.requireNonNull(output);}
    static boolean litStockCampfire(int state){
        var r=VanillaWorldRegistries.v26_4_1();
        if(state<0||state>=r.blockStates().size())return false;
        String name=r.commandText(state);
        return (name.startsWith("minecraft:campfire[")||name.startsWith("minecraft:soul_campfire["))&&
                name.contains(",lit=true,")&&name.contains(",waterlogged=false");
    }
    static int ordinaryCompletedSlot(CompoundTag entity){
        if(!campfire(entity)||!(entity.children().get("Items") instanceof ListTag list)||list.elementType()!=10||list.elements().size()!=1||
                !(list.elements().getFirst() instanceof CompoundTag item)||!(item.children().get("Slot") instanceof ByteTag index)||
                !(entity.children().get("CookingTimes") instanceof IntArrayTag times)||times.value().length!=4||
                !(entity.children().get("CookingTotalTimes") instanceof IntArrayTag totals)||totals.value().length!=4)return -1;
        int slot=index.value();if(slot<0||slot>=4||totals.value()[slot]<=0||times.value()[slot]!=totals.value()[slot]-1)return -1;
        var decoded=StockItemData.fromOwnedStockPlay(item);
        if(decoded.status()!=StockItemData.Read.DecodedStatus.OK||decoded.stack()==null||decoded.stack().count()!=1)return -1;
        return slot;
    }
    /** The actual one-stack ordinary stock recipe completion, no new admission/drop policy. */
    private boolean completeOrdinaryCampfire(BlockPos pos,int state,CompoundTag entity,LiveSavedVibrations vibrations)throws IOException{
        if(cookedCampfireUpdate==null||vibrations==null||!litStockCampfire(state))return false;
        int slot=ordinaryCompletedSlot(entity);if(slot<0)return false;
        var items=campfireItems(entity);if(items==null)return false;
        var recipe=recipes.cooking(Heat.CAMPFIRE,items[slot]);
        if(recipe==null||recipe.result()==null||recipe.time()!=four(entity,"CookingTotalTimes")[slot])return false;
        // Restrict this new receipt to a single canonical held source row.
        if(!world.uniqueBlockEntity(pos,entity))return false;
        Runnable commit=drops.reserve(pos,List.of(recipe.result()));
        if(commit==null)return true; // preserve the existing no-reservation refusal
        var candidate=vibrations.campfireCookedCandidate(pos,state,entity);
        if(!world.completeSavedCampfire(pos,state,entity,slot,candidate))
            throw new IOException("stock cooked campfire lost the checked source row");
        commit.run();
        var row=world.blockEntity(pos).orElseThrow(()->new IOException("cooked campfire lost its row"));
        var at=new calcite.world.BlockPos(pos.x(),pos.y(),pos.z());
        var data=calcite.world.FreshStockLighting.project(at.chunk(),row).orElseThrow();
        cookedCampfireUpdate.publish(pos,state,new calcite.wire.PlayBlockEntityDataPacket(at,data.kind(),
                (CompoundTag)data.data()));
        blocks.analogChanged(pos);
        return true;
    }
    /** Shared native ordinary four-slot campfire timer/recipe result plan.
     * Keep the existing special checked vibration completion path separate. */
    record CampfirePlan(CompoundTag before,CompoundTag after,int state,List<Stack> outputs){}
    private CampfirePlan campfirePlan(BlockPos pos,int state,CompoundTag entity)throws IOException{
        boolean lit=VanillaWorldRegistries.v26_4_1().commandText(state).contains("lit=true");
        var times=four(entity,"CookingTimes");
        var totals=four(entity,"CookingTotalTimes");
        var items=campfireItems(entity);
        if(items==null)return null;
        var output=new ArrayList<Stack>();
        boolean changed=false;
        for(int n=0;n<4;n++) {
            if(lit&&items[n]!=null) {
                times[n]++;changed=true;
                if(times[n]>=totals[n]) {
                    var recipe=recipes.cooking(Heat.CAMPFIRE,items[n]);
                    output.add(recipe==null?items[n]:recipe.result());
                    items[n]=null;
                }
            } else if(!lit&&times[n]>0) {
                times[n]=Math.min(Math.max(0,times[n]-2),Math.max(0,totals[n]));changed=true;
            }
        }
        var fields=new LinkedHashMap<>(entity.children());
        if(changed){if(!output.isEmpty())fields.put("Items",campfireItems(items));fields.put("CookingTimes",new IntArrayTag(times));}
        return new CampfirePlan(entity,new CompoundTag(fields),state,List.copyOf(output));
    }
    private void commitCampfirePlan(BlockPos pos,CampfirePlan plan,Runnable commit)throws IOException{
        if(plan.before().equals(plan.after()))return;
        world.blockEntityFields(pos,Map.of("Items",plan.after().children().get("Items"),"CookingTimes",plan.after().children().get("CookingTimes")));
        commit.run();
        if(!plan.outputs().isEmpty()){blocks.analogChanged(pos);publishCampfire(pos);}
    }
    CampfirePlan planManagedCampfire(BlockPos pos,CompoundTag row)throws IOException{
        if(!campfireState(pos)||!world.uniqueBlockEntity(pos,row)||!calcite.world.ManagedCampfireRow.canonical(row))
            throw new IOException("managed campfire row is not the actual stock owner");
        int state=world.state(pos).orElseThrow();var slots=campfireItems(row);var totals=four(row,"CookingTotalTimes");
        if(slots==null||!"false".equals(blocks.prop(state,"waterlogged")))throw new IOException("managed campfire requires dry stock geometry");
        for(int i=0;i<4;i++)if(slots[i]!=null){
            var recipe=recipes.cooking(Heat.CAMPFIRE,slots[i]);
            if(recipe==null||recipe.result()==null||recipe.result().count()!=1||!recipe.result().patch().isEmpty()||recipe.time()!=totals[i])
                throw new IOException("managed campfire recipe requires exact known plain result");
        }
        return java.util.Objects.requireNonNull(campfirePlan(pos,state,row));
    }
    void commitManagedCampfire(BlockPos pos,CampfirePlan plan,Runnable commit)throws IOException{
        if(world.state(pos).orElse(-1)!=plan.state()||!world.uniqueBlockEntity(pos,plan.before()))
            throw new IOException("managed campfire row changed after recipe plan");
        commitCampfirePlan(pos,plan,commit);
        if(!world.blockEntity(pos).filter(plan.after()::equals).isPresent())throw new IOException("managed campfire actual plan not published");
    }
    /** Native ticker reads only these saved fields; legacy keepPacked and
     * unrelated opaque saved values remain byte-preserved in the actual row. */
    static boolean ordinaryNativeCampfireRow(CompoundTag row){
        var fields=row.children();
        if(fields.size()==7)return calcite.world.ManagedCampfireRow.canonical(row);
        var source=new LinkedHashMap<String,Tag>();
        for(String key:List.of("id","x","y","z","Items","CookingTimes","CookingTotalTimes")){
            var value=fields.get(key);if(value==null)return false;source.put(key,value);
        }
        return calcite.world.ManagedCampfireRow.canonical(new CompoundTag(source));
    }
    // Native CampfireBlockEntity's separate recipeCache is owned by the
    // held row, not a view or a durable component. Cold/unload retires it.
    void campfireSignalChanged(BlockPos pos){campfireHints.remove(pos);}
    String campfireHint(BlockPos pos){var hint=campfireHints.get(pos);return hint==null?null:hint.id();}
    private boolean tickNativeCampfire(BlockPos pos,int state,CompoundTag entity,LiveSavedVibrations vibrations)throws IOException{
        if(nativeCampfireDrops==null||cookedCampfireUpdate==null||
                !ordinaryNativeCampfireRow(entity)||!world.uniqueBlockEntity(pos,entity))return false;
        boolean lit=litStockCampfire(state);
        if(!lit&&!"false".equals(blocks.prop(state,"lit")))return false;
        var items=campfireItems(entity);if(items==null)return false;
        var times=four(entity,"CookingTimes");var totals=four(entity,"CookingTotalTimes");
        var outputs=new ArrayList<Stack>(4);var hint=campfireHints.get(pos);
        boolean changed=false;
        for(int i=0;i<4;i++){
            if(lit&&items[i]!=null){
                times[i]++;changed=true;
                if(times[i]<totals[i])continue;
                var first=recipes.cooking(Heat.CAMPFIRE,items[i]);
                var recipe=hint!=null&&hint!=first&&hint.input().matches(items[i])?hint:first;
                var result=items[i];
                if(recipe!=null){hint=recipe;result=recipe.result();}
                // Stock bundle's ordinary campfire results are one plain item.
                // Do not extend this exact physical spill path to other templates.
                if(result==null||result.count()!=1||!result.patch().isEmpty())return false;
                outputs.add(result);items[i]=null;
            }else if(!lit&&times[i]>0){times[i]=Math.min(Math.max(0,times[i]-2),Math.max(0,totals[i]));changed=true;}
        }
        if(!changed)return true;
        var fields=new LinkedHashMap<>(entity.children());fields.put("CookingTimes",new IntArrayTag(times));
        if(!outputs.isEmpty())fields.put("Items",campfireItems(items));
        var next=new CompoundTag(fields);
        if(outputs.isEmpty()){
            if(!world.blockEntityField(pos,"CookingTimes",fields.get("CookingTimes")))
                throw new IOException("stock campfire lost its held timer");
        }else{
            // Reserve all original ordered native spills before the source
            // mutation. Same block/state/position posts in this turn can
            // select at most the same earliest same-column receiver.
            var commit=nativeCampfireDrops.reserve(pos,outputs);if(commit==null)return true;
            var candidate=vibrations==null?null:vibrations.nativeCampfireCookedCandidate(pos,state,entity);
            if(!world.completeNativeCampfire(pos,state,entity,next,candidate))
                throw new IOException("stock campfire lost its checked native turn");
            if(hint!=null)campfireHints.put(pos,hint);
            commit.run();
            // Native sendBlockUpdated records each completion, but its
            // ChunkHolder broadcasts only this coordinate's final update tag.
            var at=new calcite.world.BlockPos(pos.x(),pos.y(),pos.z());
            var data=calcite.world.FreshStockLighting.project(at.chunk(),next).orElseThrow();
            cookedCampfireUpdate.publish(pos,state,new calcite.wire.PlayBlockEntityDataPacket(at,data.kind(),(CompoundTag)data.data()));
        }
        // Native setChanged and comparator notification even on clock-only turns.
        blocks.analogChanged(pos);
        return true;
    }
    private void campfireTick(BlockPos pos,CompoundTag entity,LiveSavedVibrations vibrations)throws IOException {
        if(!campfireState(pos))return;
        var state=world.state(pos);if(state.isEmpty())return;
        boolean lit=VanillaWorldRegistries.v26_4_1().commandText(state.getAsInt()).contains("lit=true");
        if(tickNativeCampfire(pos,state.getAsInt(),entity,vibrations))return;
        if(lit&&completeOrdinaryCampfire(pos,state.getAsInt(),entity,vibrations))return;
        var plan=campfirePlan(pos,state.getAsInt(),entity);if(plan==null||plan.before().equals(plan.after()))return;
        Runnable commit=plan.outputs().isEmpty()?()->{}:drops.reserve(pos,plan.outputs());
        if(commit!=null)commitCampfirePlan(pos,plan,commit);
    }
    private static StockStationMenu.Kind kind(CompoundTag tag) {
        if(!(tag.children().get("id") instanceof StringTag id))return null;
        return switch(id.value()) {
            case "minecraft:furnace" -> StockStationMenu.Kind.FURNACE;
            case "minecraft:blast_furnace" -> StockStationMenu.Kind.BLAST_FURNACE;
            case "minecraft:smoker" -> StockStationMenu.Kind.SMOKER;
            case "minecraft:brewing_stand" -> StockStationMenu.Kind.BREWING_STAND;
            default -> null;
        };
    }
    private static String block(StockStationMenu.Kind kind) {
        return switch(kind) {
            case FURNACE -> "minecraft:furnace";
            case BLAST_FURNACE -> "minecraft:blast_furnace";
            case SMOKER -> "minecraft:smoker";
            case BREWING_STAND -> "minecraft:brewing_stand";
            default -> throw new IllegalArgumentException("virtual station");
        };
    }
    private static int number(Tag value,int fallback) {
        if(value==null)return fallback;
        return switch(value) {
            case IntTag n -> n.value();
            case ShortTag n -> n.value();
            case ByteTag n -> n.value();
            default -> fallback;
        };
    }
    private boolean valid(BlockPos pos,StockStationMenu.Kind kind) {
        var state=world.state(pos);
        if(state.isEmpty())return false;
        String text=VanillaWorldRegistries.v26_4_1().commandText(state.getAsInt());
        int bracket=text.indexOf('[');
        return (bracket<0?text:text.substring(0,bracket)).equals(block(kind));
    }
    private static float savedSpeed(Tag speed){
        return switch(speed){
            case FloatTag f->f.value();case DoubleTag d->(float)d.value();case IntTag i->i.value();
            case LongTag l->l.value();case ShortTag s->s.value();case ByteTag b->b.value();
            case null,default->1;
        };
    }
    private boolean restore(Entry entry,CompoundTag tag) {
        var fields=tag.children();
        var stacks=new Stack[entry.menu.size()];
        if(fields.get("Items") instanceof ListTag list) for(var value:list.elements()) {
            if(!(value instanceof CompoundTag item))return false;
            int slot=number(item.children().get("Slot"),-1)&255;
            if(slot>=stacks.length||stacks[slot]!=null)continue;
            var read=StockItemData.fromOwnedStockPlay(item);
            if(read.status()!=StockItemData.Read.DecodedStatus.OK||read.stack()==null)return false;
            stacks[slot]=read.stack();
        }
        for(int i=0;i<stacks.length;i++)entry.menu.restoreHeldSlot(i,stacks[i]);
        float speed=savedSpeed(fields.get("speed_multiplier"));
        var used=new LinkedHashMap<String,Integer>();
        if(fields.get("RecipesUsed") instanceof CompoundTag c)
            c.children().forEach((key,value)->used.put(key,number(value,0)));
        int[] data=entry.menu.kind().furnace()
                ?new int[]{number(fields.get("lit_time_remaining"),0),number(fields.get("lit_total_time"),0),
                    number(fields.get("cooking_time_spent"),0),number(fields.get("cooking_total_time"),200)}
                :new int[]{number(fields.get("BrewTime"),0),number(fields.get("Fuel"),0)};
        entry.menu.restoreData(data,speed,used,entry.saved==null);
        if(!entry.menu.kind().furnace())
            entry.menu.brewingTotals(number(fields.get("total_brew_time"),400),number(fields.get("total_fuel"),20));
        entry.saved=tag;
        return true;
    }
    /** The same live state is returned to every viewer of a block. */
    public Optional<StockStationMenu> menu(BlockPos pos) {
        var saved=world.blockEntity(pos);
        if(saved.isEmpty()) { active.remove(pos);return Optional.empty(); }
        var tag=saved.orElseThrow();
        var kind=kind(tag);
        if(kind==null||!valid(pos,kind)) { active.remove(pos);return Optional.empty(); }
        var entry=active.get(pos);
        if(entry==null||entry.menu.kind()!=kind)entry=new Entry(new StockStationMenu(kind,recipes),null);
        if(!tag.equals(entry.saved)&&!restore(entry,tag)) { active.remove(pos);return Optional.empty(); }
        active.put(pos,entry);
        return Optional.of(entry.menu);
    }
    /** Existing warm heater quickCheck shared with an accepted hopper input_set. */
    StockStationMenu hopperHeater(BlockPos pos){return menu(pos).filter(m->m.kind().furnace()).orElse(null);}
    void acceptHopperCookingHint(BlockPos pos,StockStationMenu owner,StockStationRecipes.Cook hint)throws IOException{
        var entry=active.get(pos);
        if(entry==null||entry.menu!=owner||!valid(pos,owner.kind()))throw new IOException("hopper heater hint lost its current station");
        owner.rememberCookingHint(hint);
    }
    /** Use the same resolved cached station object as the open menus and ticking owner. */
    Optional<StockStationMenu> commandMenu(BlockPos pos,StockStationMenu.Kind kind){
        var saved=world.blockEntity(pos);
        if(saved.isEmpty()||saved.get().children().containsKey("LootTable"))return Optional.empty();
        return menu(pos).filter(m->m.kind()==kind&&(kind.furnace()||kind==StockStationMenu.Kind.BREWING_STAND));
    }

    /** Native save then the kind's set_item_changed; brewing touches without changing its clocks. */
    boolean commandSet(BlockPos pos,StockStationMenu expected,int slot,Stack stack)throws IOException{
        return commandSet(pos,expected,slot,stack,true);
    }
    /** Native loot insert merge saves the slot, with the one final
     * Container.setChanged performed by the caller. Existing clocks stay. */
    boolean commandMerge(BlockPos pos,StockStationMenu expected,int slot,Stack stack)throws IOException{
        if(slot<0||slot>=expected.size()||stack==null)return false;
        var old=expected.slot(slot);
        if(old==null||old.item()!=stack.item()||old.count()>stack.count()||
                !StockLootRecipeCommands.sameLootComponents(old,stack))return false;
        return commandSet(pos,expected,slot,stack,false);
    }
    private boolean commandSet(BlockPos pos,StockStationMenu expected,int slot,Stack stack,boolean notify)throws IOException{
        var entry=active.get(pos);
        if(entry==null||entry.menu!=expected||!expected.commandAccepts(slot,stack)||!valid(pos,expected.kind()))return false;
        var current=world.blockEntity(pos);
        if(current.isEmpty()||!current.get().equals(entry.saved)||current.get().children().containsKey("LootTable"))return false;
        var before=entry.saved;
        float savedSpeed=savedSpeed(before.children().get("speed_multiplier"));
        var heater=expected.kind().furnace()?expected.heatRuntime():null;
        boolean touch=expected.commandSetSlot(slot,stack,savedSpeed);
        try {
            var slots=new ArrayList<Stack>(expected.size());
            for(int n=0;n<expected.size();n++)slots.add(expected.slot(n));
            var changes=new LinkedHashMap<String,Tag>();
            changes.put("Items",StockCrafterGrid.pack(slots));
            if(touch&&expected.kind().furnace()){
                var data=expected.data();
                changes.put("cooking_time_spent",new IntTag(data[2]));
                changes.put("cooking_total_time",new IntTag(data[3]));
            }
            world.blockEntityFields(pos,changes);
        } catch(IOException failure){
            restore(entry,before);if(heater!=null)expected.restoreHeatRuntime(heater);throw failure;
        }
        entry.saved=world.blockEntity(pos).orElseThrow(()->new IOException("station lost its block entity"));
        if(touch&&notify)blocks.analogChanged(pos);
        return true;
    }

    /** Commit menu edits to the block entity and notify nearby comparators. */
    public boolean save(BlockPos pos) throws IOException {return save(pos,true);}
    private boolean save(BlockPos pos,boolean notifyInventory)throws IOException {
        var entry=active.get(pos);
        if(entry==null||!valid(pos,entry.menu.kind()))return false;
        var current=world.blockEntity(pos);
        if(current.isEmpty()||!current.orElseThrow().equals(entry.saved))return false;
        var slots=new ArrayList<Stack>(entry.menu.size());
        for(int i=0;i<entry.menu.size();i++)slots.add(entry.menu.slot(i));
        var changes=new LinkedHashMap<String,Tag>();
        changes.put("Items",StockCrafterGrid.pack(slots));
        var data=entry.menu.data();
        if(entry.menu.kind().furnace()) {
            changes.put("lit_time_remaining",new IntTag(data[0]));
            changes.put("lit_total_time",new IntTag(data[1]));
            changes.put("cooking_time_spent",new IntTag(data[2]));
            changes.put("cooking_total_time",new IntTag(data[3]));
            var used=new LinkedHashMap<String,Tag>();
            entry.menu.recipesUsed().forEach((key,value)->used.put(key,new IntTag(value)));
            changes.put("RecipesUsed",new CompoundTag(used));
        } else {
            changes.put("BrewTime",new IntTag(data[0]));changes.put("Fuel",new IntTag(data[1]));
            changes.put("total_brew_time",new IntTag(entry.menu.totalBrew()));
            changes.put("total_fuel",new IntTag(entry.menu.totalFuel()));
        }
        changes.put("speed_multiplier",new FloatTag(entry.menu.speed()));
        boolean inventoryChanged=!changes.get("Items").equals(entry.saved.children().get("Items"));
        boolean changed=world.blockEntityFields(pos,changes);
        entry.saved=world.blockEntity(pos).orElseThrow(()->new IOException("station lost its block entity"));
        if(notifyInventory&&inventoryChanged&&changed)blocks.analogChanged(pos);
        return true;
    }
    /** Native furnace_tick keeps clocks, inventory and recipe-use writes
     * independent. A steady burn row does not re-encode its item stacks. */
    private boolean saveFurnaceTurn(BlockPos pos,Entry entry,StockStationMenu.HeatTurn turn)throws IOException{
        if(active.get(pos)!=entry||!valid(pos,entry.menu.kind())||!world.uniqueBlockEntity(pos,entry.saved))return false;
        if(!turn.clocks()&&!turn.stacks()&&!turn.used())return true;
        var changes=new LinkedHashMap<String,Tag>();var menu=entry.menu;
        if(turn.clocks()){
            var data=menu.data();changes.put("cooking_time_spent",new IntTag(data[2]));changes.put("cooking_total_time",new IntTag(data[3]));
            changes.put("lit_time_remaining",new IntTag(data[0]));changes.put("lit_total_time",new IntTag(data[1]));changes.put("speed_multiplier",new FloatTag(menu.speed()));
        }
        if(turn.stacks()){
            var stacks=new ArrayList<Stack>(3);for(int i=0;i<3;i++)stacks.add(menu.slot(i));changes.put("Items",StockCrafterGrid.pack(stacks));
        }
        if(turn.used()){
            var used=new LinkedHashMap<String,Tag>();menu.recipesUsed().forEach((key,value)->used.put(key,new IntTag(value)));changes.put("RecipesUsed",new CompoundTag(used));
        }
        world.blockEntityFields(pos,changes);entry.saved=world.blockEntity(pos).orElseThrow(()->new IOException("heater lost its actual row"));return true;
    }
    private void visual(BlockPos pos,Entry entry) throws IOException {
        var menu=entry.menu;int bottleMask=-1;
        if(menu.kind().furnace()&&!menu.heatTurn().litEdge())return;
        if(menu.kind()==StockStationMenu.Kind.BREWING_STAND){
            bottleMask=0;for(int i=0;i<3;i++)if(menu.slot(i)!=null)bottleMask|=1<<i;
            if(bottleMask==entry.shownBottles)return;
        }
        var state=world.state(pos);
        if(state.isEmpty())return;
        var registry=VanillaWorldRegistries.v26_4_1();
        String text=registry.commandText(state.getAsInt());
        int bracket=text.indexOf('[');
        if(bracket<0)return;
        var props=new LinkedHashMap<String,Tag>();
        for(String part:text.substring(bracket+1,text.length()-1).split(",")) {
            int eq=part.indexOf('=');
            if(eq>0)props.put(part.substring(0,eq),new StringTag(part.substring(eq+1)));
        }
        boolean changed=false;
        if(menu.kind().furnace()&&props.containsKey("lit")) {
            var value=new StringTag(Boolean.toString(menu.heatTurn().lit()));
            changed=!value.equals(props.put("lit",value));
        } else if(menu.kind()==StockStationMenu.Kind.BREWING_STAND) {
            for(int i=0;i<3;i++) {
                String key="has_bottle_"+i;
                var value=new StringTag(Boolean.toString(menu.slot(i)!=null));
                if(props.containsKey(key))changed|=!value.equals(props.put(key,value));
            }
        }
        if(changed) {
            var next=registry.blockStates().decode(new CompoundTag(Map.of("id",new StringTag(text.substring(0,bracket)),
                    "properties",new CompoundTag(props))));
            if(world.replace(pos,next,menu.kind().furnace()?3:2).isEmpty())return;
        }
        if(bottleMask>=0)entry.shownBottles=bottleMask;
    }
    /** Existing actual ordinary station row evaluation, shared by the
     * bounded private managed station owner; its preflight proves no drop path. */
    private void tickStation(BlockPos pos,boolean strict)throws IOException{
        var live=menu(pos);
        if(live.isEmpty()){if(strict)throw new IOException("managed stock station owner disappeared");return;}
        var entry=active.get(pos);var menu=live.orElseThrow();var before=entry.saved;
        boolean brew=menu.kind()==StockStationMenu.Kind.BREWING_STAND;
        var kept=brew?menu.brewingRuntime():null;var heatKept=brew?null:menu.heatRuntime();
        var remainders=menu.tick(StockStationMenu.stockFuel(menu.kind()));
        var turn=menu.brewingTurn();var heat=menu.heatTurn();
        Runnable commit;
        try{commit=remainders.isEmpty()?()->{}:strict?null:(brew?brewingDrops:drops).reserve(pos,remainders);}
        catch(IOException failure){restoreFailedTick(entry,before,kept,heatKept);throw failure;}
        if(commit==null){restoreFailedTick(entry,before,kept,heatKept);if(strict)throw new IOException("private station cannot publish drops");return;}
        try{
            // A brewing completion's spill and event precede its comparator
            // notification and bottle state. Never publish before the actual
            // checked station row has accepted the result.
            if(!(brew?save(pos,strict):saveFurnaceTurn(pos,entry,heat))){
                if(strict)throw new IOException("managed station row lost saved source");restoreFailedTick(entry,before,kept,heatKept);return;
            }
        }catch(IOException failure){restoreFailedTick(entry,before,kept,heatKept);throw failure;}
        commit.run();
        if(brew&&!strict){if(turn.completed())blocks.brewingFinished(pos);if(turn.changed())blocks.analogChanged(pos);}
        visual(pos,entry);
        if(!brew&&heat.touched())blocks.analogChanged(pos);
    }
    private void restoreFailedTick(Entry entry,CompoundTag before,StockStationMenu.BrewRuntime kept,StockStationMenu.HeatRuntime heat){
        restore(entry,before);if(kept!=null)entry.menu.restoreBrewingRuntime(kept);if(heat!=null)entry.menu.restoreHeatRuntime(heat);
    }
    void tickManagedStation(BlockPos pos,CompoundTag row)throws IOException{
        if(!calcite.world.ManagedHeatStation.canonicalStation(row)||!world.uniqueBlockEntity(pos,row)||kind(row)==null||!kind(row).furnace()&&kind(row)!=StockStationMenu.Kind.BREWING_STAND)
            throw new IOException("managed station row is not the actual stock owner");
        tickStation(pos,true);
    }
    void tick(Set<BlockPos.ChunkPos> columns) throws IOException {tick(columns,null,null);}
    void tick(Set<BlockPos.ChunkPos> columns,LiveDaylightDetectors.Turn daylight) throws IOException {tick(columns,daylight,null);}
    void tick(Set<BlockPos.ChunkPos> columns,LiveDaylightDetectors.Turn daylight,LiveCatalystCursors catalysts) throws IOException {
        tick(columns,daylight,catalysts,null);
    }
    void tick(Set<BlockPos.ChunkPos> columns,LiveDaylightDetectors.Turn daylight,LiveCatalystCursors catalysts,
              LiveSavedVibrations vibrations) throws IOException {tick(columns,daylight,catalysts,vibrations,null);}
    void tick(Set<BlockPos.ChunkPos> columns,LiveDaylightDetectors.Turn daylight,LiveCatalystCursors catalysts,
              LiveSavedVibrations vibrations,LiveSavedJukeboxes jukeboxes) throws IOException {
        tick(columns,daylight,catalysts,vibrations,jukeboxes,null);
    }
    void tick(Set<BlockPos.ChunkPos> columns,LiveDaylightDetectors.Turn daylight,LiveCatalystCursors catalysts,
              LiveSavedVibrations vibrations,LiveSavedJukeboxes jukeboxes,LiveBells bells) throws IOException {
        tick(columns,daylight,catalysts,vibrations,jukeboxes,bells,null);
    }
    void tick(Set<BlockPos.ChunkPos> columns,LiveDaylightDetectors.Turn daylight,LiveCatalystCursors catalysts,
              LiveSavedVibrations vibrations,LiveSavedJukeboxes jukeboxes,LiveBells bells,StockEmptyCrafter crafters) throws IOException {
        tick(columns,daylight,catalysts,vibrations,jukeboxes,bells,crafters,null);
    }
    void tick(Set<BlockPos.ChunkPos> columns,LiveDaylightDetectors.Turn daylight,LiveCatalystCursors catalysts,
              LiveSavedVibrations vibrations,LiveSavedJukeboxes jukeboxes,LiveBells bells,StockEmptyCrafter crafters,
              LiveStockTrialSpawners trialSpawners) throws IOException {
        tick(columns,daylight,catalysts,vibrations,jukeboxes,bells,crafters,trialSpawners,null);
    }
    void tick(Set<BlockPos.ChunkPos> columns,LiveDaylightDetectors.Turn daylight,LiveCatalystCursors catalysts,
              LiveSavedVibrations vibrations,LiveSavedJukeboxes jukeboxes,LiveBells bells,StockEmptyCrafter crafters,
              LiveStockTrialSpawners trialSpawners,LiveStockBeacons beacons) throws IOException {
        tick(columns,daylight,catalysts,vibrations,jukeboxes,bells,crafters,trialSpawners,beacons,null);
    }
    void tick(Set<BlockPos.ChunkPos> columns,LiveDaylightDetectors.Turn daylight,LiveCatalystCursors catalysts,
              LiveSavedVibrations vibrations,LiveSavedJukeboxes jukeboxes,LiveBells bells,StockEmptyCrafter crafters,
              LiveStockTrialSpawners trialSpawners,LiveStockBeacons beacons,LiveStockConduits conduits) throws IOException {
        tick(columns,daylight,catalysts,vibrations,jukeboxes,bells,crafters,trialSpawners,beacons,conduits,null);
    }
    void tick(Set<BlockPos.ChunkPos> columns,LiveDaylightDetectors.Turn daylight,LiveCatalystCursors catalysts,
              LiveSavedVibrations vibrations,LiveSavedJukeboxes jukeboxes,LiveBells bells,StockEmptyCrafter crafters,
              LiveStockTrialSpawners trialSpawners,LiveStockBeacons beacons,LiveStockConduits conduits,LiveStockHiveTimers hives) throws IOException {
        tick(columns,daylight,catalysts,vibrations,jukeboxes,bells,crafters,trialSpawners,beacons,conduits,hives,null);
    }
    void tick(Set<BlockPos.ChunkPos> columns,LiveDaylightDetectors.Turn daylight,LiveCatalystCursors catalysts,
              LiveSavedVibrations vibrations,LiveSavedJukeboxes jukeboxes,LiveBells bells,StockEmptyCrafter crafters,
              LiveStockTrialSpawners trialSpawners,LiveStockBeacons beacons,LiveStockConduits conduits,LiveStockHiveTimers hives,LiveStockGatewayTimers gateways) throws IOException {
        for(var column:columns) {
            var entities=level.stationScanRows(new calcite.world.ChunkPos(column.x(),column.z())).orElse(null);
            if(!(entities instanceof ListTag list))continue;
            for(var raw:list.elements()) {
                if(!(raw instanceof CompoundTag entity))continue;
                if(blocks.tickOrdinaryHopperRow(column,entity))continue;
                if(bells!=null&&bells.tickRow(column,entity))continue;
                if(crafters!=null&&crafters.tickRow(column,entity))continue;
                if(trialSpawners!=null&&trialSpawners.tickRow(column,entity))continue;
                if(beacons!=null&&beacons.tickRow(column,entity))continue;
                if(conduits!=null&&conduits.tickRow(column,entity))continue;
                if(hives!=null&&hives.tickRow(column,entity))continue;
                if(gateways!=null&&gateways.tickRow(column,entity))continue;
                if(daylight!=null&&daylight.tickRow(column,entity))continue;
                if(vibrations!=null&&vibrations.tickRow(column,entity))continue;
                if(catalysts!=null&&catalysts.tickRow(column,entity))continue;
                if(jukeboxes!=null&&jukeboxes.tickRow(column,entity))continue;
                if(kind(entity)==null&&!campfire(entity))continue;
                var fields=entity.children();
                if(!(fields.get("x") instanceof IntTag x)||!(fields.get("y") instanceof IntTag y)
                        ||!(fields.get("z") instanceof IntTag z))continue;
                var pos=new BlockPos(x.value(),y.value(),z.value());
                if(campfire(entity)) { campfireTick(pos,entity,vibrations);continue; }
                tickStation(pos,false);
            }
        }
        // Entries are reloaded from the column when it begins ticking again. Preserve open
        // viewers' objects in held columns even when their block is temporarily outside ticking range.
        active.keySet().removeIf(pos->level.full(new calcite.world.ChunkPos(pos.x()>>4,pos.z()>>4)).isEmpty());
    }
}
