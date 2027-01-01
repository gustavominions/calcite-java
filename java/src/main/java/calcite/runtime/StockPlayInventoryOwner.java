package calcite.runtime;

import calcite.game.InventoryMenu;
import calcite.game.BundleContents;
import calcite.game.CreativeInventory;
import calcite.game.HotbarSwap;
import calcite.game.ContainerShiftTransfer;
import calcite.game.ItemCooldowns;
import calcite.game.PlayerCrafting;
import calcite.game.PlayerInventory;
import calcite.game.PlayerItemUse;
import calcite.game.PlayInventoryBinding;
import calcite.game.StockConsumables;
import calcite.game.PlayerBlockUse;
import calcite.wire.PlayContainerPackets;
import calcite.wire.PlayContainerButtonPackets;
import calcite.wire.PlayCraftingTablePackets;
import calcite.wire.PlayHeldInputPackets;
import calcite.wire.PlayItemUsePackets;
import calcite.wire.ProtocolException;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.Component;
import calcite.wire.ScalarItemStacks.NumberValue;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.StockItemData;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Optional;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** One admitted player's container-zero inventory and its persisted ordinary stock. */
public final class StockPlayInventoryOwner {
    private final Thread owner = Thread.currentThread();
    private final PlayerInventory<Stack> inventory;
    private final ScalarItemStacks items;
    private final BundleContents bundles;
    private final ItemCooldowns cooldowns = new ItemCooldowns();
    private final BooleanSupplier ready;
    private java.util.function.Supplier<calcite.game.AuthoritativeMovement.Mode> mode=
            ()->calcite.game.AuthoritativeMovement.Mode.SURVIVAL;
    private final PlayInventoryIngress ingress;
    private final InventoryMenu<Stack> menu;
    private final CreativeInventory<Stack> creative;
    private final PlayerCrafting.Catalog<Stack> recipes;
    private final StockCraftingRecipes catalog;
    private final StockMapScaling mapScaling;
    private final java.util.Set<StockLockedMapDelivery.ExplorerTarget> savedExplorerTargets;
    private Table table;
    private Storage storage;
    private boolean applyingLocalMenu;
    private record LocalAdmission(java.util.UUID id,long entry,BooleanSupplier valid,Consumer<List<byte[]>> retirement){}
    private Station station;
    private int nextContainer,latestExternalState;
    private void externalStateSent(int state) {
        if((storage!=null&&storage.contents instanceof LocalStockMenu)||state>latestExternalState)latestExternalState=state;
    }
    private Stack cursor;
    private GuestDeath guestDeath;
    private int selected;
    private PlayerStatistics statistics;
    private Consumer<CraftReceipt> craftReceipts;
    record CommittedCraft(String recipe,List<Stack> grid,Stack result){}
    @FunctionalInterface interface CraftObserver {
        void completed(PlayContainerPackets.Header header,int width,List<CommittedCraft> batches);
    }
    private BooleanSupplier listensCrafts;
    private CraftObserver craftObserver;
    private ArrayList<CommittedCraft> craftClick;
    void bindCommittedCrafts(BooleanSupplier listens,CraftObserver observer){
        check();
        if(catalog==null||craftObserver!=null)throw new IllegalStateException("stock craft observer unavailable");
        listensCrafts=Objects.requireNonNull(listens);craftObserver=Objects.requireNonNull(observer);
    }
    private void rememberCraft(PlayerCrafting.Recipe<Stack> recipe,String special,List<Stack> grid,Stack shown){
        if(craftClick==null)return;
        String key=recipe==null?special:catalog.recipeId(recipe);
        // The receiver needs the actual registry's recipe ID, not a guessed result key.
        if(key!=null)craftClick.add(new CommittedCraft(key,grid,shown));
    }
    private boolean verifiedStockTrim;
    void enableVerifiedStockTrim(){
        check();
        if(catalog==null||tableOpen())throw new IllegalStateException("stock trim owner unavailable");
        verifiedStockTrim=true;
    }
    private java.util.function.Predicate<String> craftUsability=ignored->true;

    /** Only the admitted book and live world rule decide if a matched recipe is usable. */
    void bindCraftUsability(BooleanSupplier limited,java.util.function.Predicate<String> book) {
        check();Objects.requireNonNull(limited);Objects.requireNonNull(book);
        craftUsability=id->!limited.getAsBoolean()||id!=null&&book.test(id);
    }
    @FunctionalInterface interface StationAwards { void award(StockStationMenu.Cooked receipt)throws IOException; }
    private java.util.function.Supplier<java.util.random.RandomGenerator> stationRandom=java.util.concurrent.ThreadLocalRandom::current;
    private java.util.function.Supplier<java.util.random.RandomGenerator> damageRandom=java.util.concurrent.ThreadLocalRandom::current;
    void bindDamageRandom(java.util.function.Supplier<java.util.random.RandomGenerator> random){
        check();damageRandom=Objects.requireNonNull(random);
    }
    private StationAwards stationAwards=receipt->{};

    void bindStationAwards(java.util.function.Supplier<java.util.random.RandomGenerator> random,StationAwards receiver) {
        check();stationRandom=Objects.requireNonNull(random);stationAwards=Objects.requireNonNull(receiver);
    }

    private Consumer<Stack> brewedReceipts;
    void bindBrewedReceipts(Consumer<Stack> receiver){
        check();
        if(brewedReceipts!=null)throw new IllegalStateException("stock brewing receipt binding already installed");
        brewedReceipts=Objects.requireNonNull(receiver);
    }

    @FunctionalInterface interface InventoryReceipts {
        void changed(Stack stack,Consumer<byte[]> output);
    }
    private InventoryReceipts inventoryReceipts;
    private boolean inventoryReceiptsStarted;
    void bindInventoryReceipts(InventoryReceipts receiver){
        check();
        if(inventoryReceipts!=null)throw new IllegalStateException("stock inventory listener already installed");
        inventoryReceipts=Objects.requireNonNull(receiver);
    }
    /** Initial saved stacks must be heard once, after the verified peer has
     * become active; the bootstrap content was assembled before this binding. */
    void startInventoryReceipts(Consumer<byte[]> sink){
        check();
        if(inventoryReceipts==null||inventoryReceiptsStarted)return;
        if(tableOpen())throw new IllegalStateException("initial inventory listener has an external menu");
        for(int n=5;n<=45;n++){
            Stack stack=inventory.menuSlot(n);
            if(stack!=null)inventoryReceipts.changed(stack,sink);
        }
        menu.rememberCurrentListeners();
        inventoryReceiptsStarted=true;
    }
    /** Preserve the prior bounded path for non-stock and speculative guest
     * menus. Their draft clicks are never an ordinary stock receipt. */
    boolean pollsInventoryAdvancements(){
        return !inventoryReceiptsStarted||storage!=null&&storage.contents instanceof LocalStockMenu;
    }
    private void inventoryReceipt(Stack stack,Consumer<byte[]> sink){
        if(inventoryReceiptsStarted)inventoryReceipts.changed(stack,sink);
    }

    record CraftReceipt(String recipe,List<Stack> grid,boolean special) {}
    void bindCraftReceipts(Consumer<CraftReceipt> receiver) {
        check();
        if(catalog==null||craftReceipts!=null)throw new IllegalStateException("stock recipe receipt binding unavailable");
        craftReceipts=Objects.requireNonNull(receiver);
    }
    private Consumer<List<Stack>> recipeReceipt(PlayerCrafting.Recipe<Stack> recipe) {
        var receiver=craftReceipts;
        if(receiver==null)return null;
        var id=catalog.recipeId(recipe);
        return id==null?null:grid->receiver.accept(new CraftReceipt(id,grid,false));
    }
    private Consumer<List<Stack>> specialRecipeReceipt(String id) {
        var receiver=craftReceipts;
        return receiver==null?null:grid->receiver.accept(new CraftReceipt(id,grid,true));
    }

    void bindStatistics(PlayerStatistics stats) {
        check();
        if(statistics!=null)throw new IllegalStateException("player statistics already bound");
        statistics=Objects.requireNonNull(stats);
    }

    private void countCraft(Stack result,int counted) {
        if(statistics!=null&&counted>0)statistics.award("minecraft:crafted",StockItemData.name(result.item()),counted);
    }

    void countPickup(int item,int count) {
        check();
        if(statistics!=null)statistics.award("minecraft:picked_up",StockItemData.name(item),count);
    }

    void countMined(String block) {
        check();
        if(statistics!=null)statistics.award("minecraft:mined",block,1);
    }

    void countUsed(int item) {
        check();
        if(statistics!=null)statistics.award("minecraft:used",StockItemData.name(item),1);
    }

    void countCustom(String name) {
        check();
        if(statistics!=null)statistics.awardCustom(name,1);
    }

    private void countDrop(Stack dropped) {
        if(statistics==null)return;
        statistics.award("minecraft:dropped",StockItemData.name(dropped.item()),dropped.count());
        statistics.awardCustom("drop",1);
    }

    private java.util.function.Supplier<LiveItemTransfers> transfers;
    void withItemTransfers(java.util.function.Supplier<LiveItemTransfers> transfers){
        check();this.transfers=Objects.requireNonNull(transfers);
    }
    private boolean canThrow(){return transfers!=null&&transfers.get()!=null;}
    private boolean throwCursor(Stack stack){
        var transfer=transfers==null?null:transfers.get();
        if(transfer==null)return false;
        // This helper also sees crafted results. A genuine cursor source still
        // has the exact matching stack and count before its committed withdrawal.
        return transfer.cursor(stack,cursor!=null&&stack!=null&&cursor.count()>=stack.count()
                &&sameMenuComponents(cursor,stack)?this:null);
    }
    private boolean commitCraftingOverflow(List<Stack> stacks) {
        if(stacks.isEmpty())return true;
        var transfer=transfers==null?null:transfers.get();
        if(transfer==null)return false;
        var drops=transfer.prepareMenuDrops(stacks);
        if(drops.isEmpty())return false;
        drops.orElseThrow().commit();
        return true;
    }
    /** Reserve a physical item-use remainder without changing the live inventory. */
    java.util.Optional<LiveItemEntities.BlockDrops> prepareUseOverflow(Stack stack) {
        check();
        var transfer=transfers==null?null:transfers.get();
        return transfer==null?java.util.Optional.empty():transfer.prepareUseOverflow(stack);
    }
    private boolean throwSlot(InventoryMenu.World<Stack> menu,int slot,Stack before,Stack taken,Stack remainder){
        var transfer=transfers==null?null:transfers.get();
        if(transfer==null||!transfer.slot(menu,slot,before,taken,remainder,this))return false;
        countDrop(taken);
        return true;
    }
    boolean dropHeld(boolean all){
        check();if(spectatorMode())return false;Stack before=held();
        if(before==null||transfers==null)return false;
        Stack taken=all||before.count()==1?before:new Stack(before.item(),1,before.patch());
        var hand=new MenuWorld(ignored->{});
        return throwSlot(hand,36+selected,before,taken,before.count()==taken.count()?null:
                new Stack(before.item(),before.count()-taken.count(),before.patch()));
    }


    public StockPlayInventoryOwner(calcite.wire.NbtCodec.CompoundTag saved, int selected,
                                   BooleanSupplier ready) throws ProtocolException {
        this(saved, selected, ready, null);
    }
    public StockPlayInventoryOwner(calcite.wire.NbtCodec.CompoundTag saved, int selected,
            BooleanSupplier ready, StockCraftingRecipes catalog) throws ProtocolException {
        this(saved, selected, ready, catalog, null);
    }
    public StockPlayInventoryOwner(calcite.wire.NbtCodec.CompoundTag saved, int selected,
            BooleanSupplier ready, StockCraftingRecipes catalog, StockMapScaling mapScaling) throws ProtocolException {
        this(saved,selected,ready,catalog,mapScaling,null);
    }

    /** Existing ticketed player owner consumes its world's ordinary storage codec.
     * Detached stock callers retain the same pinned stock fallback. */
    StockPlayInventoryOwner(calcite.wire.NbtCodec.CompoundTag saved, int selected,
            BooleanSupplier ready, StockCraftingRecipes catalog, StockMapScaling mapScaling,
            PlayerInventoryStorage<Stack> storage) throws ProtocolException {
        if (selected < 0 || selected >= PlayerInventory.HOTBAR_SLOTS)
            throw new ProtocolException("invalid saved hotbar selection");
        var data=saved == null ? new calcite.wire.NbtCodec.CompoundTag(Map.of()) : saved;
        this.items=storage==null?ScalarItemStacks.builtin():storage.stockCodec();
        this.bundles=new BundleContents(items);
        this.inventory=storage==null?StockPlayerSlots.restore(data):storage.restore(data);
        this.selected = selected;
        this.savedExplorerTargets=new java.util.HashSet<>(StockLockedMapDelivery.savedExplorerTargets(inventory,selected));
        inventory.watchHand(selected);
        this.ready = Objects.requireNonNull(ready);
        this.catalog = catalog;
        this.mapScaling = mapScaling;
        this.recipes = catalog == null ? new PlayerCrafting.Catalog<>(StockPlayerRecipes.recipes()) : catalog.craftingPlan();
        // Reject a stack that cannot be sent by the admitted stock codec before joining Play.
        for (var slot : inventory.snapshot(selected).items()) StockItemData.toSavedPlay(slot.stack());
        var menus = new ArrayList<InventoryMenu<Stack>>(1);
        ingress = new PlayInventoryIngress(sink -> {
            var world = new MenuWorld(sink);
            var built = new InventoryMenu<>(world, 1);
            built.installCrafting(StockPlayerRecipes.stacks(recipe -> true, catalog,
                    StockPlayInventoryOwner.this::recipeReceipt, StockPlayInventoryOwner.this::specialRecipeReceipt,
                    mapScaling == null ? ignored -> null : mapScaling,
                    key->craftUsability.test(key)), recipes);
            built.seedInitialContent();
            menus.add(built);
            return built;
        }, new PlayContainerPackets.Bounds(items.itemCount(), items.componentCount()));
        menu = menus.getFirst();
        creative = new CreativeInventory<>((MenuWorld)menu.world(),menu,items.creativeDecoder(),0);
    }
    PlayInventoryIngress ingress() { check(); return ingress; }
    void receiveCreative(byte[] packet,Consumer<byte[]> output)throws ProtocolException {
        check();
        if(guestDeath!=null){calcite.wire.PlayCreativeSlotPackets.read(packet);return;}
        if(storage!=null&&storage.contents instanceof LocalStockMenu){
            calcite.wire.PlayCreativeSlotPackets.read(packet);
            storage.withOutput(output,storage.menu::cancelledClick);return;
        }
        ingress.creative(packet,output,creative);
    }
    void tickCreative(){check();creative.tickDropBudget();}
    void withMode(java.util.function.Supplier<calcite.game.AuthoritativeMovement.Mode> mode) {
        check();this.mode=Objects.requireNonNull(mode);
    }
    private boolean spectatorMode(){return mode.get()==calcite.game.AuthoritativeMovement.Mode.SPECTATOR;}
    private boolean creativeMode(){return mode.get()==calcite.game.AuthoritativeMovement.Mode.CREATIVE;}
    /** The same authoritative gamemode used by the ordinary creative inventory owner. */
    boolean creativeItemUseAllowed(){check();return ready.getAsBoolean()&&creativeMode();}
    boolean savedExplorerTarget(StockLockedMapDelivery.ExplorerTarget target){check();return savedExplorerTargets.contains(target);}
    void receivedExplorerTarget(LiveItemEntities.ExplorerOriginReceipt receipt){
        check();
        var target=receipt.target();
        if(StockLockedMapDelivery.savedExplorerTargets(inventory,selected).contains(target))savedExplorerTargets.add(target);
    }
    public int selected() { check(); return selected; }
    public PlayerInventory<Stack> inventory() { check(); return inventory; }
    public Stack held() { check(); return inventory.selected(selected); }
    ItemCooldowns cooldowns() { check(); return cooldowns; }
    boolean cooling(Stack stack) {
        check();
        return stack!=null&&cooldowns.isOnCooldown(cooldownGroup(stack,StockConsumables.cooldown(stack)));
    }
    void startUseCooldown(Stack original,Consumer<byte[]> output) {
        startUseCooldown(original,output,null);
    }
    void startUseCooldown(Stack original,Consumer<byte[]> output,String chargedGroup) {
        check();
        var cooldown=StockConsumables.cooldown(original);
        if(cooldown==null)return;
        String group=cooldownGroup(original,cooldown);
        if(group.equals(chargedGroup))return;
        int ticks=ItemCooldowns.fromSeconds(cooldown.seconds());
        var packet=encode(()->PlayItemUsePackets.writeCooldown(group,ticks));
        cooldowns.add(group,ticks);
        output.accept(packet);
    }
    /** The normal held-group calculation used by both native cooldown entry points. */
    static String cooldownGroup(Stack stack,PlayerItemUse.Cooldown cooldown) {
        return cooldown!=null&&cooldown.group()!=null?cooldown.group():StockItemData.name(stack.item());
    }
    /** A detached command insertion plan. Overflow must be reserved before commit. */
    final class GivePlan {
        private final Stack[] before, after;
        private final int selectedAt=selected;
        private final Stack offhandBefore, offhandAfter;
        private final List<Stack> overflow;
        private boolean used;
        GivePlan(Stack[] before,Stack[] after,Stack offhandBefore,Stack offhandAfter,List<Stack> overflow) {
            this.before=before;this.after=after;this.offhandBefore=offhandBefore;this.offhandAfter=offhandAfter;
            this.overflow=List.copyOf(overflow);
        }
        List<Stack> overflow(){return overflow;}
        void commit() { commit(-1,null); }
        /** Native EmptyMapItem consumes the hand before Inventory.add. A
         * distinct newly made item cannot change the still-present source. */
        void consumeOneAndCommit(int handSlot,Stack source){
            check();
            if(source==null||source.count()<2||!overflow.isEmpty()||
                    (handSlot!=45&&handSlot!=36+selected)||
                    !Objects.equals(inventory.menuSlot(handSlot),source)||
                    !(handSlot==45?Objects.equals(offhandBefore,offhandAfter):Objects.equals(before[selected],after[selected])))
                throw new IllegalStateException("give source changed or would overlap");
            commit(handSlot,new Stack(source.item(),source.count()-1,source.patch()));
        }
        private void commit(int consumedSlot,Stack left) {
            check();
            if(used||selected!=selectedAt||!Objects.equals(inventory.worn(PlayerInventory.Equipment.OFFHAND),offhandBefore))
                throw new IllegalStateException("give inventory changed");
            for(int n=0;n<before.length;n++)if(!Objects.equals(inventory.slot(n,selected),before[n]))
                throw new IllegalStateException("give inventory changed");
            used=true;
            if(consumedSlot>=0)inventory.setMenuSlot(consumedSlot,left);
            for(int n=0;n<after.length;n++)if(!Objects.equals(before[n],after[n]))inventory.setSlot(n,selected,after[n]);
            if(!Objects.equals(offhandBefore,offhandAfter))inventory.setWorn(PlayerInventory.Equipment.OFFHAND,offhandAfter);
        }
    }
    GivePlan prepareGive(Stack item,int count) {
        check();
        var prototype=new Stack(item.item(),1,item.patch());
        int max=items.effective(prototype,Component.MAX_STACK_SIZE) instanceof NumberValue n?n.value():1;
        if(count<1||count>max*100)throw new IllegalArgumentException("invalid give count");
        var before=new Stack[PlayerInventory.SLOTS];
        for(int n=0;n<before.length;n++)before[n]=inventory.slot(n,selected);
        var after=before.clone();
        Stack offhand=inventory.worn(PlayerInventory.Equipment.OFFHAND),offhandAfter=offhand;
        int remaining=count;
        // Stock insertion prefers the selected slot, then the offhand, then other stacks.
        if(giveMerge(after[selected],prototype,max)) {
            int moved=Math.min(remaining,max-after[selected].count());
            after[selected]=new Stack(item.item(),after[selected].count()+moved,after[selected].patch());remaining-=moved;
        }
        if(remaining>0&&giveMerge(offhandAfter,prototype,max)) {
            int moved=Math.min(remaining,max-offhandAfter.count());
            offhandAfter=new Stack(item.item(),offhandAfter.count()+moved,offhandAfter.patch());remaining-=moved;
        }
        for(int n=0;n<after.length&&remaining>0;n++) {
            if(!giveMerge(after[n],prototype,max))continue;
            int moved=Math.min(remaining,max-after[n].count());
            after[n]=new Stack(item.item(),after[n].count()+moved,after[n].patch());remaining-=moved;
        }
        for(int n=0;n<after.length&&remaining>0;n++)if(after[n]==null) {
            int moved=Math.min(remaining,max);after[n]=new Stack(item.item(),moved,item.patch());remaining-=moved;
        }
        var overflow=new ArrayList<Stack>();
        while(remaining>0){int moved=Math.min(remaining,max);overflow.add(new Stack(item.item(),moved,item.patch()));remaining-=moved;}
        return new GivePlan(before,after,offhand,offhandAfter,overflow);
    }
    /** Vanilla Inventory.add used by /loot give, not the /give overflow
     * drop plan. Damaged stacks take a whole free slot; a creative player
     * accepts discarded remainder. Native patch equality, not effective
     * defaults, controls stacking. */
    Optional<GivePlan> prepareLootInsert(Stack stack)throws IOException{
        check();
        if(stack==null||stack.count()<1||!pluginSlotsReady()||StockItemData.encodingError(stack)!=null||StockItemData.toSavedPlay(stack)==null)
            return Optional.empty();
        var before=new Stack[PlayerInventory.SLOTS];
        for(int n=0;n<before.length;n++)before[n]=inventory.slot(n,selected);
        var after=before.clone();var offhand=inventory.worn(PlayerInventory.Equipment.OFFHAND);var offhandAfter=offhand;
        int left=stack.count();
        if(lootDamaged(stack)){
            for(int n=0;n<after.length;n++)if(after[n]==null){after[n]=stack;left=0;break;}
        }else{
            // Native room_for: selected, then offhand, then physical slots.
            // Each accepted merge fills all available room before finding
            // the next matching stack or first free physical slot.
            if(lootRoom(after[selected],stack)){
                int moved=Math.min(left,lootMaximum(after[selected])-after[selected].count());
                var old=after[selected];after[selected]=new Stack(old.item(),old.count()+moved,old.patch());left-=moved;
            }
            if(left>0&&lootRoom(offhandAfter,stack)){
                int moved=Math.min(left,lootMaximum(offhandAfter)-offhandAfter.count());
                offhandAfter=new Stack(offhandAfter.item(),offhandAfter.count()+moved,offhandAfter.patch());left-=moved;
            }
            for(int n=0;n<after.length&&left>0;n++)if(lootRoom(after[n],stack)){
                var old=after[n];int moved=Math.min(left,lootMaximum(old)-old.count());
                after[n]=new Stack(old.item(),old.count()+moved,old.patch());left-=moved;
            }
            for(int n=0;n<after.length&&left>0;n++)if(after[n]==null){
                int moved=Math.min(left,lootMaximum(stack));
                after[n]=new Stack(stack.item(),moved,stack.patch());left-=moved;
            }
        }
        var overflow=left>0&&!creativeMode()?List.of(new Stack(stack.item(),left,stack.patch())):List.<Stack>of();
        return Optional.of(new GivePlan(before,after,offhand,offhandAfter,overflow));
    }
    boolean insertLootStack(Stack stack,Consumer<byte[]> output)throws IOException{
        var prepared=prepareLootInsert(stack);if(prepared.isEmpty())return false;
        var plan=prepared.orElseThrow();boolean offhandChanged=!sameMenuStack(plan.offhandBefore,plan.offhandAfter);
        plan.commit();syncPluginInventory(offhandChanged?1L<<40:0L,output);
        return plan.overflow().isEmpty();
    }
    private int lootMaximum(Stack stack){return Math.min(99,items.effective(stack,Component.MAX_STACK_SIZE) instanceof NumberValue n?n.value():1);}
    private boolean lootDamaged(Stack stack){
        return items.effective(stack,Component.MAX_DAMAGE) instanceof NumberValue max&&max.value()>0&&
                items.effective(stack,Component.DAMAGE) instanceof NumberValue damage&&damage.value()>0&&
                items.effective(stack,Component.UNBREAKABLE)==null;
    }
    private boolean lootRoom(Stack here,Stack stack)throws IOException{
        return here!=null&&lootMaximum(here)>1&&!lootDamaged(here)&&here.count()<lootMaximum(here)&&
                StockLootRecipeCommands.sameLootComponents(here,stack);
    }
    /** Native loot entityReplace on the already owned player slots. Keep the
     * actual accepted drop index (including cleared trailing slots), then
     * publish once per player. Unsupported ender/body/saddle/active-grid
     * owners are never synthesized. */
    PreparedCohortService.LootPlacement replaceLootSlots(int start,int count,List<Stack> drops,Consumer<byte[]> output)throws IOException{
        check();if(count<0||!pluginSlotsReady())return new PreparedCohortService.LootPlacement(0,-1);
        int hits=0,last=-1;long changed=0;
        for(int i=0;i<count;i++){
            int id=start+i;
            if(i>=drops.size()&&(id<0||id>600))break;
            Stack next=i<drops.size()?drops.get(i):null;
            if(!lootSlotAdmitted(id,next))continue;
            Stack prior=id==499?cursor:personalGrid(id)?inventory.menuSlot(commandMenuSlot(id)):inventory.slot(id,selected);
            if(id==499)cursor=next;
            else if(personalGrid(id)){inventory.setMenuSlot(commandMenuSlot(id),next);ingress.commandGridChanged(output);}
            else inventory.setSlot(id,selected,next);
            if(id>=99&&id<=103&&!sameMenuStack(prior,next))changed|=1L<<(id==99?40:36+id-100);
            hits++;last=Math.min(i,drops.size());
        }
        if(hits>0)syncPluginInventory(changed,output);
        return new PreparedCohortService.LootPlacement(hits,last);
    }
    private boolean lootSlotAdmitted(int id,Stack next){
        if(!(id>=0&&id<PlayerInventory.SLOTS||id>=98&&id<=103||id==499||personalGrid(id)))return false;
        if(personalGrid(id)&&!personalGridReady()||!commandStackFits(id,next))return false;
        if(next==null||id<100||id>103)return true;
        var desired=switch(id){
            case 100->calcite.wire.StockItemEquipmentData.Slot.FEET;
            case 101->calcite.wire.StockItemEquipmentData.Slot.LEGS;
            case 102->calcite.wire.StockItemEquipmentData.Slot.CHEST;
            default->calcite.wire.StockItemEquipmentData.Slot.HEAD;
        };
        var component=items.effective(next,Component.EQUIPPABLE);
        var equip=component instanceof calcite.wire.StockItemEquipmentData.Equippable e?e:null;
        if(id!=103&&(equip==null||equip.slot()!=desired))return false;
        // Preserve the existing no-synthetic-equip-sound fence. Native
        // onEquipItem makes no sound for spectator/identical or mismatched
        // head items. Empty removal is already owned.
        return equip==null||equip.slot()!=desired||equip.equipSound()==null||spectatorMode()||
                sameMenuComponents(inventory.slot(id,selected),next);
    }

    private boolean giveMerge(Stack stack,Stack item,int max) {
        return stack!=null&&stack.count()<max&&sameItemAndComponents(stack,item);
    }
    private boolean sameItemAndComponents(Stack stack,Stack item){
        if(stack==null||stack.item()!=item.item())return false;
        for(var component:Component.values())if(!Objects.equals(items.effective(stack,component),items.effective(item,component)))return false;
        return true;
    }
    private static boolean sameMenuComponents(Stack a,Stack b) {
        if (a==null||b==null||a.item()!=b.item()||a.patch().size()!=b.patch().size()) return false;
        if (a.patch().isEmpty()) return true;
        // Native compares the component map, independent of the transport's component order.
        var pending=new java.util.EnumMap<Component,ScalarItemStacks.Value>(Component.class);
        for (var part:a.patch()) pending.put(part.component(),part.value());
        if (pending.size()!=a.patch().size()) return false;
        for (var part:b.patch()) {
            if (!pending.containsKey(part.component())||!Objects.equals(pending.remove(part.component()),part.value()))
                return false;
        }
        return pending.isEmpty();
    }

    private static boolean sameMenuStack(Stack a,Stack b) {
        return a==b||a!=null&&b!=null&&a.count()==b.count()&&sameMenuComponents(a,b);
    }
    private boolean menuStackable(Stack stack) {
        if(items.effective(stack,Component.MAX_STACK_SIZE) instanceof NumberValue max && max.value()<=1)return false;
        return items.effective(stack,Component.MAX_DAMAGE)==null
                ||items.effective(stack,Component.UNBREAKABLE)!=null
                ||!(items.effective(stack,Component.DAMAGE) instanceof NumberValue damage)||damage.value()<=0;
    }

    /** Only admitted physical slots, captured without mutation or menu synchronization. */
    Optional<List<Stack>> queryCommandSlots(int[] slots){
        check();
        var values=new ArrayList<Stack>(slots.length);
        for(int slot:slots){
            if(!(slot>=0&&slot<PlayerInventory.SLOTS||slot>=98&&slot<=103))return Optional.empty();
            values.add(inventory.slot(slot,selected));
        }
        return Optional.of(java.util.Collections.unmodifiableList(values));
    }

    private static final int[] CLEAR_ORDER={0,1,2,3,4,5,6,7,8,9,10,11,12,13,14,15,16,17,
            18,19,20,21,22,23,24,25,26,27,28,29,30,31,32,33,34,35,100,101,102,103,99,105,106};

    /** Native ClearInventoryCommands: physical inventory/equipment order, four personal grid
     * slots, then the active cursor. Never count the derived result or another container's stock.
     */
    int clearCommandItems(java.util.function.Predicate<Stack> predicate,int most,Consumer<byte[]> output)
            throws ProtocolException {
        check();
        if(most< -1)throw new IllegalArgumentException("clear limit");
        boolean counting=most==0;
        int limit=most<=0?Integer.MAX_VALUE:most,count=0;
        // Finish the bounded owner cut before editing. Predicate evaluation cannot leave a
        // partly cleared inventory if a component is unexpectedly outside its codec domain.
        int[] remove=counting?null:new int[CLEAR_ORDER.length+5];
        for(int i=0;i<CLEAR_ORDER.length+5&&count<limit;i++){
            Stack stack=clearStack(i);
            if(stack==null||stack.item()==0||!predicate.test(stack))continue;
            int taken=Math.min(stack.count(),limit-count);
            if(!counting)remove[i]=taken;
            count+=taken;
        }
        if(counting)return count;
        if(count==0){
            // Native mutation-mode clear runs the menu pass even on a miss.
            syncPluginInventory(0,output);
            return 0;
        }
        long hidden=0;
        for(int i=0;i<remove.length;i++){
            int taken=remove[i];
            if(taken==0)continue;
            var stack=clearStack(i);
            Stack left=taken==stack.count()?null:new Stack(stack.item(),stack.count()-taken,stack.patch());
            if(i<CLEAR_ORDER.length){
                int slot=CLEAR_ORDER[i];
                inventory.setSlot(slot,selected,left);
                if(slot>=100&&slot<=103)hidden|=1L<<(36+slot-100);
                else if(slot==99)hidden|=1L<<40;
            }else if(i<CLEAR_ORDER.length+4)inventory.setMenuSlot(1+i-CLEAR_ORDER.length,left);
            else cursor=left;
        }
        // The ordinary broadcast derives grid result first, then changed slots/cursor.
        // For an open menu, also repair physical armor/offhand not present in its projection.
        syncPluginInventory(hidden,output);
        return count;
    }
    private Stack clearStack(int i){
        if(i<CLEAR_ORDER.length)return inventory.slot(CLEAR_ORDER[i],selected);
        if(i<CLEAR_ORDER.length+4)return inventory.menuSlot(1+i-CLEAR_ORDER.length);
        return cursor;
    }

    /** Player.getSlot(id).get() with its ordinary bundle selection kept alongside the copied stack. */
    Optional<PlayerInventory.PickedStack<Stack>> readCommandCopy(int slot){
        check();
        if(slot==499)return Optional.of(new PlayerInventory.PickedStack<>(cursor,-1));
        int menuSlot=commandMenuSlot(slot);
        if(menuSlot>=0)return Optional.of(inventory.pickedStack(menuSlot));
        if(slot==105||slot==106)return Optional.of(new PlayerInventory.PickedStack<>(inventory.slot(slot,selected),-1));
        return Optional.empty();
    }
    private int commandMenuSlot(int slot){
        if(slot>=0&&slot<36)return slot<9?36+slot:slot;
        if(slot==98)return 36+selected;
        if(slot==99)return 45;
        if(slot>=100&&slot<=103)return 8-(slot-100);
        if(slot>=500&&slot<=503)return 1+slot-500;
        return -1;
    }
    /** Copy a stack and its live bundle pick without granting an independent mutation elsewhere. */
    boolean replaceCommandCopy(int slot,PlayerInventory.PickedStack<Stack> copy,Consumer<byte[]> output)
            throws ProtocolException {
        check();
        if(!commandItemSlot(slot))return false;
        if(slot>=99&&slot<=103&&!pluginSlotsReady()||personalGrid(slot)&&!personalGridReady())return false;
        // Unlike the physical inventory, the active carried stack is not a menu slot.
        // The Java cursor has no live bundle selection sidecar yet.
        if(slot==499&&(!pluginSlotsReady()||copy.index()>=0))return false;
        var next=copy.stack();
        if(!lootSlotAdmitted(slot,next))return false;
        int index=copy.index();
        if(!commandPickFits(next,index))return false;
        Stack prior=slot>=99&&slot<=103?inventory.slot(slot,selected):null;
        // setPickedStack replaces the selected stack epoch even for a byte-identical copy.
        if(slot==499)cursor=next;
        else inventory.setPickedStack(commandMenuSlot(slot),copy);
        syncCommandSlot(slot,prior,next,output);
        return true;
    }

    private boolean commandPickFits(Stack next,int index){
        return index<0||next!=null&&items.effective(next,Component.BUNDLE_CONTENTS) instanceof ScalarItemStacks.BundleValue bundle
                &&index<bundle.contents().size();
    }
    private static boolean commandItemSlot(int slot){
        return slot>=0&&slot<PlayerInventory.SLOTS||slot>=98&&slot<=103||slot==499||personalGrid(slot);
    }
    private static void checkCommandRange(int[] slots){
        if(slots.length==0||slots.length>PlayerInventory.SLOTS)throw new IllegalArgumentException("invalid owned slot range");
        var seen=new java.util.HashSet<Integer>();
        for(int slot:slots)
            if(!commandItemSlot(slot)||!seen.add(slot))
                throw new IllegalArgumentException("invalid owned slot range");
    }
    private Stack commandItemAt(int slot){
        return slot==499?cursor:personalGrid(slot)?inventory.menuSlot(commandMenuSlot(slot)):inventory.slot(slot,selected);
    }
    private static long commandEquipmentChange(int slot,boolean changed){
        return changed&&slot>=99&&slot<=103?1L<<(slot==99?40:36+slot-100):0;
    }
    /** Native provider cuts are copied before the destination is changed. Grid writes
     * notify twice per admitted slot; hand/equipment writes broadcast once per player. */
    int replaceCommandCopies(int[] slots,List<PlayerInventory.PickedStack<Stack>> copies,Consumer<byte[]> output)throws ProtocolException{
        check();checkCommandRange(slots);
        if(slots.length!=copies.size())throw new IllegalArgumentException("provider cut length");
        if(!pluginSlotsReady())return 0;
        int changed=0;long hidden=0;boolean broadcast=false;
        for(int n=0;n<slots.length;n++){
            var copy=copies.get(n);var next=copy.stack();int slot=slots[n];
            if(!lootSlotAdmitted(slot,next)||!commandPickFits(next,copy.index())||slot==499&&copy.index()>=0)continue;
            var prior=commandItemAt(slot);
            if(slot==499)cursor=next;
            else inventory.setPickedStack(commandMenuSlot(slot),copy);
            if(personalGrid(slot))ingress.commandGridChanged(output);else broadcast=true;
            hidden|=commandEquipmentChange(slot,!sameMenuStack(prior,next));
            changed++;
        }
        if(broadcast)syncPluginInventory(hidden,output);
        return changed;
    }
    int modifyCommandSlots(int[] slots,java.util.function.UnaryOperator<Stack> modifier,Consumer<byte[]> output)throws ProtocolException{
        check();checkCommandRange(slots);
        if(!pluginSlotsReady())return 0;
        int changed=0;long hidden=0;boolean broadcast=false;
        for(int slot:slots){
            if(personalGrid(slot)&&!personalGridReady())continue;
            var prior=commandItemAt(slot);var next=modifier.apply(prior);
            if(!lootSlotAdmitted(slot,next))continue;
            if(slot==499)cursor=next;
            else if(personalGrid(slot))inventory.setMenuSlot(commandMenuSlot(slot),next);
            else inventory.setSlot(slot,selected,next);
            if(personalGrid(slot))ingress.commandGridChanged(output);else broadcast=true;
            hidden|=commandEquipmentChange(slot,!sameMenuStack(prior,next));
            changed++;
        }
        if(broadcast)syncPluginInventory(hidden,output);
        return changed;
    }
    private boolean commandStackFits(int slot,Stack next){
        if(next==null)return true;
        try{
            if(StockItemData.toSavedPlay(next)==null)return false;
        }catch(ProtocolException|IllegalArgumentException invalid){return false;}
        // The stock mainhand alias is ordinary inventory. A bespoke mainhand equippable
        // requiring an equip hook/sound is outside this owner.
        if(slot==98&&items.effective(next,Component.EQUIPPABLE) instanceof calcite.wire.StockItemEquipmentData.Equippable equip
                &&equip.slot()==calcite.wire.StockItemEquipmentData.Slot.MAINHAND&&equip.equipSound()!=null)return false;
        // Native onEquipItem produces no sound for a spectator, an absent new stack,
        // or identical item/components. Until that player's seeded sound owner is
        // available, refuse a genuinely new sound-bearing offhand equippable.
        if(slot==99&&!spectatorMode()&&!sameMenuComponents(inventory.menuSlot(45),next)
                &&items.effective(next,Component.EQUIPPABLE) instanceof calcite.wire.StockItemEquipmentData.Equippable equip
                &&equip.slot()==calcite.wire.StockItemEquipmentData.Slot.OFFHAND&&equip.equipSound()!=null)return false;
        return true;
    }

    /** Physical inventory or the active carried stack. Resolve and publish on the same owner. */
    boolean modifyCommandSlot(int slot,java.util.function.UnaryOperator<Stack> modifier,Consumer<byte[]> output)
            throws ProtocolException {
        check();
        if(!commandItemSlot(slot))return false;
        if((slot==499||slot>=99&&slot<=103)&&!pluginSlotsReady()||personalGrid(slot)&&!personalGridReady())return false;
        var prior=slot==499?cursor:personalGrid(slot)?inventory.menuSlot(commandMenuSlot(slot)):inventory.slot(slot,selected);
        var next=modifier.apply(prior);
        if(!lootSlotAdmitted(slot,next))return false;
        if(slot==499)cursor=next;
        else if(personalGrid(slot))inventory.setMenuSlot(commandMenuSlot(slot),next);
        else inventory.setSlot(slot,selected,next);
        syncCommandSlot(slot,prior,next,output);
        return true;
    }
    private static boolean personalGrid(int slot){return slot>=500&&slot<504;}
    private boolean personalGridReady(){
        // Keep the player's own crafting inputs/result separate from an open external
        // crafting, storage or station screen, whose private-grid lifetime is different.
        return !tableOpen()&&menu.commandGridReady();
    }
    private void syncCommandSlot(int slot,Stack prior,Stack next,Consumer<byte[]> output)throws ProtocolException{
        if(slot>=99&&slot<=103)syncPluginInventory(commandEquipmentChange(slot,!sameMenuStack(prior,next)),output);
        else if(personalGrid(slot))ingress.commandGridChanged(output);
        else broadcastCommandInventory(output);
    }

    void broadcastCommandInventory(Consumer<byte[]> output)throws ProtocolException {
        check();
        if(table!=null||storage!=null||station!=null)broadcastTable(output);else ingress.broadcast(output);
    }
    boolean pluginSlotsReady(){
        check();
        if(table!=null)return table.valid.getAsBoolean();
        if(station!=null)return station.live();
        if(storage!=null)return storage.live()&&storage.contents.readable();
        return true;
    }
    void syncPluginInventory(long changed,Consumer<byte[]> output)throws ProtocolException{
        broadcastCommandInventory(output);
        if(!tableOpen())return;
        for(int slot=36;slot<=40;slot++){
            if((changed&(1L<<slot))==0)continue;
            int menuSlot=slot==40?45:8-(slot-36);
            var current=inventory.menuSlot(menuSlot);
            var packet=calcite.wire.PlayStockInventoryReturns.equipment(slot,current);
            menu.equipmentSent(menuSlot,current);
            output.accept(packet);
        }
    }
    private BooleanSupplier listensWear;
    private StockWearLedger wearLedger;
    void bindWearObserver(BooleanSupplier listens){
        check();
        if(listensWear!=null)throw new IllegalStateException("wear observer already bound");
        listensWear=Objects.requireNonNull(listens);
    }
    private void recordWear(int menuSlot,Stack before,Stack after,int max,int damage,int delta){
        if(listensWear==null||!listensWear.getAsBoolean())return;
        if(wearLedger==null)wearLedger=new StockWearLedger();
        wearLedger.record(menuSlot,before,after,max,damage,delta);
    }
    List<PreparedCohortService.StockWear> flushWear(){
        check();
        if(wearLedger==null)return List.of();
        return wearLedger.take(listensWear.getAsBoolean());
    }
    record ExperienceRepair(int remaining,boolean changed) {}
    private static final PlayerInventory.Equipment[] MENDING_ORDER=PlayerInventory.Equipment.values();

    /** Native repairPlayerItems for the already admitted stock equipment. The
     * owner lends its existing gameplay RNG; never draw from a private stream.
     * A one-point repair spends zero XP but still changes the physical stack. */
    ExperienceRepair repairExperience(int amount,java.util.random.RandomGenerator random) {
        check();
        int remaining=amount;
        boolean changed=false;
        while(remaining>0){
            int eligible=0;
            for(int i=0;i<MENDING_ORDER.length;i++){
                var slot=MENDING_ORDER[i];
                Stack s=slot==PlayerInventory.Equipment.MAINHAND?held():inventory.worn(slot);
                if(s!=null&&s.item()<ScalarItemStacks.builtin().itemCount()&&
                        items.effective(s,Component.MAX_DAMAGE) instanceof NumberValue max&&max.value()>0&&
                        items.effective(s,Component.UNBREAKABLE)==null&&
                        items.effective(s,Component.DAMAGE) instanceof NumberValue n&&n.value()>0&&
                        StockEnchantments.level(s,"minecraft:mending")>0)
                    eligible|=1<<i;
            }
            if(eligible==0)break;
            int pick=random.nextInt(Integer.bitCount(eligible));
            while(pick-->0)eligible&=eligible-1;
            var slot=MENDING_ORDER[Integer.numberOfTrailingZeros(eligible)];
            Stack s=slot==PlayerInventory.Equipment.MAINHAND?held():inventory.worn(slot);
            int damage=((NumberValue)items.effective(s,Component.DAMAGE)).value();
            int max=((NumberValue)items.effective(s,Component.MAX_DAMAGE)).value();
            // Stock mending's MultiplyValue factor is 2 for every admitted
            // level. Native MutableFloat.intValue is a saturating f32 cast.
            int toRepair=(int)((float)remaining*2.0F);
            int repaired=Math.min(damage,toRepair);
            if(repaired<=0)return new ExperienceRepair(0,changed);
            int kept=Math.max(0,Math.min(damage-repaired,max));
            var patch=new java.util.LinkedHashMap<Component,ScalarItemStacks.Change>();
            for(var change:s.patch())patch.put(change.component(),change);
            var base=items.effective(new Stack(s.item(),s.count(),List.of()),Component.DAMAGE);
            if(base instanceof NumberValue n&&n.value()==kept)patch.remove(Component.DAMAGE);
            else patch.put(Component.DAMAGE,new ScalarItemStacks.Change(Component.DAMAGE,new NumberValue(kept)));
            var next=new Stack(s.item(),s.count(),List.copyOf(patch.values()));
            if(slot==PlayerInventory.Equipment.MAINHAND)inventory.changeMenuSlot(36+selected,next);
            else inventory.setWorn(slot,next);
            if(slot.ordinal()<=5){
                int menuSlot=slot==PlayerInventory.Equipment.MAINHAND?36+selected:
                        slot==PlayerInventory.Equipment.OFFHAND?45:10-slot.ordinal();
                recordWear(menuSlot,s,next,max,kept,damage-kept);
            }
            changed=true;
            // Native wrapping i32 multiplication and truncating division.
            // Canonical stock orb values are positive saved shorts and never overflow.
            remaining-=repaired*remaining/toRepair;
        }
        return new ExperienceRepair(remaining,changed);
    }
    private static final PlayerInventory.Equipment[] PASSIVE_ARMOR_SLOTS=PlayerInventory.Equipment.values();
    private Stack[] passiveArmorObserved;
    private int[] passiveArmorParts;
    /** Read the real held/worn slots, without building a detached map or
     * mutating equipment/attributes. Stack and its patch are immutable;
     * retain each slot's exact proof until that owned stack is replaced. */
    int passiveArmorValue(){
        check();
        if(passiveArmorObserved==null){
            passiveArmorObserved=new Stack[PASSIVE_ARMOR_SLOTS.length];
            passiveArmorParts=new int[PASSIVE_ARMOR_SLOTS.length];
        }
        int value=0;
        for(int i=0;i<PASSIVE_ARMOR_SLOTS.length;i++){
            var slot=PASSIVE_ARMOR_SLOTS[i];
            Stack stack=slot==PlayerInventory.Equipment.MAINHAND?held():inventory.worn(slot);
            if(stack!=passiveArmorObserved[i]){
                passiveArmorParts[i]=StockPassiveArmor.slot(items,stack,slot);
                passiveArmorObserved[i]=stack;
            }
            int part=passiveArmorParts[i];
            if(part==StockPassiveArmor.UNKNOWN)return StockPassiveArmor.UNKNOWN;
            value+=part;
        }
        return StockPassiveArmor.sanitize(value);
    }
    Map<PlayerInventory.Equipment,Stack> equipment() {
        check();
        var out = new java.util.EnumMap<PlayerInventory.Equipment,Stack>(PlayerInventory.Equipment.class);
        for (var slot : PlayerInventory.Equipment.values()) {
            Stack stack = slot == PlayerInventory.Equipment.MAINHAND ? held() : inventory.worn(slot);
            if (stack != null) out.put(slot, stack);
        }
        return Map.copyOf(out);
    }
    private static final List<PlayerInventory.Equipment> ARMOR = List.of(PlayerInventory.Equipment.FEET,
            PlayerInventory.Equipment.LEGS, PlayerInventory.Equipment.CHEST, PlayerInventory.Equipment.HEAD);

    boolean plainArmor() {
        check();
        for (var slot : ARMOR) if (StockEquipmentSlots.enchanted(inventory.worn(slot))) return false;
        return true;
    }

    /** Wear is applied before reading armor attributes, including when a piece breaks. */
    float armorDamage(float damage,boolean commit) {
        return armorDamage(damage,commit,LiveCombatEnchantments.Source.MELEE);
    }
    float armorDamage(float damage, boolean commit,LiveCombatEnchantments.Source source) {
        return armorDamage(damage,commit,source,null);
    }
    float stockDirectArmorDamage(float damage,java.util.function.Consumer<PlayerInventory.Equipment> broken){
        return armorDamage(damage,true,LiveCombatEnchantments.Source.MELEE,java.util.Objects.requireNonNull(broken));
    }
    private float armorDamage(float damage,boolean commit,LiveCombatEnchantments.Source source,
                              java.util.function.Consumer<PlayerInventory.Equipment> broken) {
        check();
        var worn = new java.util.EnumMap<PlayerInventory.Equipment, Stack>(PlayerInventory.Equipment.class);
        worn.putAll(equipment());
        int wear = Math.max(1, (int)(damage / 4));
        if(damage>0)for (var slot : ARMOR) {
            Stack stack = worn.get(slot);
            if (stack == null || items.effective(stack, Component.UNBREAKABLE) != null
                    || !(items.effective(stack, Component.MAX_DAMAGE) instanceof NumberValue max)
                    || !(items.effective(stack, Component.DAMAGE) instanceof NumberValue oldDamage)
                    || !(items.effective(stack,Component.EQUIPPABLE) instanceof calcite.wire.StockItemEquipmentData.Equippable e)
                    || !e.damageOnHurt()||stockFireResistance(stack,source)) continue;
            int actualWear=commit?durabilityWear(stack,wear):wear;
            if(actualWear==0)continue;
            int damageAfter=oldDamage.value()+actualWear;
            int next=Math.clamp(damageAfter,0,max.value());
            Stack changed=null;
            if(next<max.value()){
                changed=withWearDamage(stack,next);
                worn.put(slot,changed);
            }else worn.remove(slot);
            if(commit){
                inventory.setWorn(slot,changed);
                if(changed==null&&broken!=null){
                    broken.accept(slot);
                    if(statistics!=null)statistics.award("minecraft:broken",StockItemData.name(stack.item()),1);
                }
                recordWear(10-slot.ordinal(),stack,changed,max.value(),damageAfter,oldDamage.value()-damageAfter);
            }
        }
        float armor = (float)Math.floor(Math.clamp(StockEquipmentSlots.attribute(worn, "minecraft:armor", 0), 0, 30));
        float toughness = (float)Math.clamp(StockEquipmentSlots.attribute(worn, "minecraft:armor_toughness", 0), 0, 20);
        return calcite.game.CombatRules.afterArmor(damage, armor, toughness);
    }
    private boolean stockFireResistance(Stack stack,LiveCombatEnchantments.Source source){
        return (source==LiveCombatEnchantments.Source.FIRE||source==LiveCombatEnchantments.Source.FIREBALL
                    ||source==LiveCombatEnchantments.Source.ON_FIRE)
                &&items.effective(stack,Component.DAMAGE_RESISTANT) instanceof calcite.wire.StockItemUseData.Resistant resistant
                &&"minecraft:is_fire".equals(resistant.types().tag());
    }
    private int durabilityWear(Stack stack,int amount){
        return StockEnchantments.level(stack,"minecraft:unbreaking")<=0?amount:
                StockEnchantments.wear(stack,amount,damageRandom.get());
    }
    private Stack withWearDamage(Stack stack,int damage){
        var patch=new java.util.LinkedHashMap<Component,ScalarItemStacks.Change>();
        for(var change:stack.patch())patch.put(change.component(),change);
        var base=items.effective(new Stack(stack.item(),stack.count(),List.of()),Component.DAMAGE);
        if(base instanceof NumberValue n&&n.value()==damage)patch.remove(Component.DAMAGE);
        else patch.put(Component.DAMAGE,new ScalarItemStacks.Change(Component.DAMAGE,new NumberValue(damage)));
        return new Stack(stack.item(),stack.count(),List.copyOf(patch.values()));
    }
    /** Only the already admitted stock chest elytra, with the actual
     * glider component and matching equippable slot. Do not admit other
     * glider items or foreign equipment through the movement owner. */
    Stack stockGlider(){
        check();
        var chest=inventory.worn(PlayerInventory.Equipment.CHEST);
        if(chest==null||!StockItemData.name(chest.item()).equals("minecraft:elytra")||
                items.effective(chest,Component.GLIDER)==null||
                !(items.effective(chest,Component.EQUIPPABLE) instanceof calcite.wire.StockItemEquipmentData.Equippable e)||
                e.slot()!=calcite.wire.StockItemEquipmentData.Slot.CHEST)return null;
        if(items.effective(chest,Component.UNBREAKABLE)==null&&
                items.effective(chest,Component.MAX_DAMAGE) instanceof NumberValue max&&
                items.effective(chest,Component.DAMAGE) instanceof NumberValue damage&&
                Math.clamp(damage.value(),0,max.value())>=max.value()-1)return null;
        return chest;
    }
    /** A native cadence draw already selected this held ordinary elytra.
     * Its durability effect uses the existing level random owner. */
    boolean wearStockGlider(Stack observed){
        check();
        if(observed==null||!observed.equals(stockGlider())||
                mode.get()==calcite.game.AuthoritativeMovement.Mode.CREATIVE||
                mode.get()==calcite.game.AuthoritativeMovement.Mode.SPECTATOR||
                items.effective(observed,Component.UNBREAKABLE)!=null||
                !(items.effective(observed,Component.MAX_DAMAGE) instanceof NumberValue max)||
                !(items.effective(observed,Component.DAMAGE) instanceof NumberValue old))return false;
        int wear=durabilityWear(observed,1);
        if(wear==0)return false;
        // nextDamageWillBreak was excluded by the same held candidate.
        if(wear!=1)throw new IllegalStateException("invalid stock elytra wear");
        int next=Math.clamp(old.value()+wear,0,max.value());
        var after=withWearDamage(observed,next);
        inventory.setWorn(PlayerInventory.Equipment.CHEST,after);
        recordWear(6,observed,after,max.value(),next,old.value()-next);
        return true;
    }
    /** Consume exactly the stack observed by an accepted ordinary placement. */
    public boolean consumeHeld(Stack observed) {
        check();
        if (observed == null || !Objects.equals(held(), observed)) return false;
        inventory.setMenuSlot(36 + selected, observed.count() == 1 ? null
                : new Stack(observed.item(), observed.count() - 1, observed.patch()));
        return true;
    }
    record MilkPlan(Stack result,boolean change,boolean overflow,Runnable commit) {}
    MilkPlan prepareMilkBucket(int hand,Stack observed,boolean creative){
        return prepareFilledContainer(hand,observed,creative,"minecraft:bucket","minecraft:milk_bucket");
    }
    MilkPlan prepareFilledContainer(int hand,Stack observed,boolean creative,String input,String output){
        return prepareFilledContainer(hand,observed,creative,input,new Stack(StockItemData.id(output),1,List.of()));
    }
    MilkPlan prepareFilledContainer(int hand,Stack observed,boolean creative,String input,Stack milk){
        check();
        int selectedBefore=selected,slot=hand==1?45:36+selectedBefore;
        if(observed==null||!Objects.equals(inventory.menuSlot(slot),observed)
                ||observed.item()!=StockItemData.id(input))return null;
        if(creative)for(int n=5;n<PlayerInventory.MENU_SLOTS;n++){
            if(sameItemAndComponents(inventory.menuSlot(n),milk))return new MilkPlan(milk,false,false,()->{});
        }
        boolean swap=!creative&&observed.count()==1;
        int empty=-1;
        if(!swap)for(int n=0;n<PlayerInventory.SLOTS;n++)if(inventory.slot(n,selectedBefore)==null){empty=n;break;}
        int destination=empty;
        if(creative&&destination<0)return new MilkPlan(milk,false,false,()->{});
        return new MilkPlan(milk,true,!swap&&destination<0,()->{
            check();
            if(selected!=selectedBefore||!Objects.equals(inventory.menuSlot(slot),observed)
                    ||destination>=0&&inventory.slot(destination,selectedBefore)!=null)
                throw new IllegalStateException("milking inventory changed");
            if(swap){inventory.setMenuSlot(slot,milk);return;}
            if(!creative)inventory.setMenuSlot(slot,new Stack(observed.item(),observed.count()-1,observed.patch()));
            if(destination>=0)inventory.setSlot(destination,selectedBefore,milk);
        });
    }
    record CauldronHand(boolean replaced,Runnable commit){}
    /** Native Handed.Filled/Changed, with existing real player slots only.
     * Reserve the entire ordinary result before accepting the terrain edit.
     * A survival overflow still requires a separate durable cross-owner drop. */
    CauldronHand prepareCauldronHand(int hand,Stack observed,StockCauldronUse.Plan use)throws IOException{
        check();
        int slot=hand==1?45:36+selected;
        if(tableOpen()||observed==null||!Objects.equals(observed,inventory.menuSlot(slot))||!StockCauldronUse.resultOwned(use))return null;
        boolean infinite=creativeMode();
        if(use.handed()==StockCauldronUse.Handed.QUIET)return new CauldronHand(false,()->{});
        Stack result=use.result();
        int selectedAt=selected;
        var snapshot=inventory.snapshot(selected);
        if(use.handed()==StockCauldronUse.Handed.CHANGED||!infinite&&observed.count()==1){
            boolean replaced=use.handed()!=StockCauldronUse.Handed.CHANGED;
            return new CauldronHand(replaced,()->{
                if(selected!=selectedAt||!inventory.snapshot(selected).equals(snapshot))
                    throw new IllegalStateException("cauldron hand changed");
                inventory.setMenuSlot(slot,result);
            });
        }
        // Native creative limit tests all ordinary physical equipment and
        // storage slots, with exact item+component equality.
        if(infinite&&use.handed()==StockCauldronUse.Handed.FILLED)
            for(int n=5;n<=45;n++)if(sameMenuComponents(inventory.menuSlot(n),result))
                return new CauldronHand(false,()->{});
        var give=prepareLootInsert(result).orElse(null);
        if(give==null||!give.overflow().isEmpty())return null;
        return new CauldronHand(false,()->{
            if(infinite)give.commit();else give.consumeOneAndCommit(slot,observed);
        });
    }
    /** Reserve the complete bucket result before the world is changed. */
    Runnable prepareBucketExchange(Stack observed,Stack result,boolean creative,boolean pickup) {
        check();
        if(observed==null||result==null||!Objects.equals(held(),observed))return null;
        var before=inventory.snapshot(selected);
        if(creative&&!pickup)return ()->{};
        if(creative) {
            for(int i=0;i<PlayerInventory.SLOTS;i++){
                Stack s=inventory.slot(i,selected);
                if(s!=null&&s.item()==result.item())return ()->{};
            }
        }
        var copy=PlayerInventory.restore(before.items(),before.equipment());
        boolean swap=!creative&&observed.count()==1;
        if(!swap)for(int n=0;n<=4;n++)if(inventory.menuSlot(n)!=null)return null;
        if(!creative&&!swap)copy.setMenuSlot(36+selected,
                new Stack(observed.item(),observed.count()-1,observed.patch()));
        if(swap)copy.setMenuSlot(36+selected,result);
        StockCursorReturn.Plan insertion=null;
        if(!swap){
            try{insertion=StockCursorReturn.plan(copy,selected,result).orElse(null);}
            catch(ProtocolException unsupported){return null;}
            if(insertion==null)return null;
        }
        var plan=insertion;
        return ()->{
            check();
            if(!inventory.snapshot(selected).equals(before)||!Objects.equals(held(),observed))
                throw new IllegalStateException("bucket inventory changed during use");
            if(swap)inventory.setMenuSlot(36+selected,result);
            else{
                if(!creative)inventory.setMenuSlot(36+selected,
                        new Stack(observed.item(),observed.count()-1,observed.patch()));
                if(!plan.apply(inventory,selected,result))
                    throw new IllegalStateException("bucket return changed during use");
            }
        };
    }
    void countDirectVictimDamage(String kind,float amount){
        check();if(statistics!=null&&amount>0F&&amount<3.4028235e37F)statistics.awardCustom(kind,Math.round(amount*10F));
    }
    void countKilledResident(String species){
        check();if(statistics!=null)statistics.award("minecraft:killed",species,1);
    }
    void countMeleeDamage(float dealt){
        check();if(statistics!=null)statistics.awardCustom("damage_dealt",Math.round(dealt*10F));
    }
    boolean wearStockMelee(Stack observed,int amount){return wearInHand(0,observed,amount,true);}
    boolean wearStockShield(calcite.game.PlayerBlockUse.Hand hand,Stack observed,int amount){
        if(!StockTimedUse.shield(observed))return false;
        return wearInHand(hand==calcite.game.PlayerBlockUse.Hand.OFF?1:0,observed,amount,true);
    }
    void countShieldDamage(float amount){
        check();
        if(amount>0&&amount<3.4028235e37F&&statistics!=null)
            statistics.awardCustom("damage_blocked_by_shield",Math.round(amount*10F));
    }
    /** Wear the observed tool after a successful ordinary break. */
    void wearHeld(Stack observed,int amount) {
        wearInHand(0,observed,amount);
    }
    void wearMiningTool(Stack observed,int amount,boolean countBreak) {
        wearInHand(0,observed,amount,countBreak);
    }
    boolean wearInHand(int hand,Stack observed,int amount) {
        return wearInHand(hand,observed,amount,false);
    }
    private boolean wearInHand(int hand,Stack observed,int amount,boolean countBreak) {
        check();
        int slot=hand==1?45:36+selected;
        if(observed==null||amount<=0||!Objects.equals(inventory.menuSlot(slot),observed)
                ||items.effective(observed,Component.UNBREAKABLE)!=null
                ||!(items.effective(observed,Component.MAX_DAMAGE) instanceof NumberValue max)||max.value()<=0
                ||!(items.effective(observed,Component.DAMAGE) instanceof NumberValue old))return false;
        amount=durabilityWear(observed,amount);
        if(amount==0)return false;
        int damageAfter=old.value()+amount;
        int next=Math.clamp(damageAfter,0,max.value());
        var worn=withWearDamage(observed,next);
        if(next>=max.value()){
            inventory.setMenuSlot(slot,observed.count()==1?null:
                    new Stack(worn.item(),worn.count()-1,worn.patch()));
            if(countBreak&&statistics!=null)statistics.award("minecraft:broken",StockItemData.name(observed.item()),1);
        }else inventory.changeMenuSlot(slot,worn);
        // Native apply_wear uses no after image on break, even if the
        // remaining count of an unusual stack is still present.
        recordWear(slot,observed,next>=max.value()?null:worn,max.value(),damageAfter,old.value()-damageAfter);
        return true;
    }
    /** Detached death plan. Crafting results are derived and never counted as stock. */
    final class DeathPlan {
        private final PlayerInventory.Saved<Stack> before;
        private final List<Stack> cursorAndGrid, drops;
        private final Stack cursorBefore, guestCursor;
        private final boolean delayGuest,fullGuestCursor;
        private final int selectedBefore;
        private final List<PlayerInventory.Slotted<Stack>> retained;
        private final boolean keep;
        private final Table oldTable;
        private final Storage oldStorage;
        private final Station oldStation;
        private boolean committed,progressCompleted;
        DeathPlan(boolean keep)throws ProtocolException {
            this.keep=keep;before=inventory.snapshot(selected);oldTable=table;oldStorage=storage;oldStation=station;
            cursorBefore=cursor;selectedBefore=selected;
            // Native remove_container drops an interactive virtual cursor even where
            // keep_inventory retained the player's physical inventory. It is not a guest top
            // stack or part of the ordinary around-body inventory death loot.
            guestCursor=oldStorage!=null&&oldStorage.guestBundles()&&scalarRespawnStack(cursor)?cursor:null;
            var transientStock=new ArrayList<Stack>();
            if(cursor!=null&&guestCursor==null)transientStock.add(cursor);
            if(table==null){for(int i=1;i<=4;i++)if(inventory.menuSlot(i)!=null)transientStock.add(inventory.menuSlot(i));}
            else {for(int i=1;i<=9;i++)if(table.grid[i]!=null)transientStock.add(table.grid[i]);}
            if(station!=null)station.addVirtualInputs(transientStock);
            cursorAndGrid=List.copyOf(transientStock);
            var out=new ArrayList<Stack>();
            var copy=PlayerInventory.restore(keep?before.items():List.<PlayerInventory.Slotted<Stack>>of(),
                    Map.<PlayerInventory.Equipment,Stack>of());
            if(keep){
                for(var stack:transientStock){
                    var plan=StockCursorReturn.plan(copy,selected,stack);
                    if(plan.isEmpty()||!plan.orElseThrow().apply(copy,selected,stack))out.add(stack);
                }
            }else{
                for(var slot:before.items())out.add(slot.stack());
                out.addAll(before.equipment().values());out.addAll(transientStock);
            }
            retained=copy.snapshot(selected).items();drops=List.copyOf(out);
            // The exact scalar guest cursor waits for remove_dead even with a full
            // keep-inventory bag. The existing held-body departure cut settles a
            // nonreturnable cursor before releasing the entity ticket.
            delayGuest=oldStorage!=null&&oldStorage.guestBundles()&&scalarRespawnStack(cursor);
            fullGuestCursor=delayGuest&&guestCursor!=null&&StockCursorReturn.plan(copy,selected,guestCursor).isEmpty();
        }
        List<Stack> drops(){return drops;}
        Stack guestCursor(){return delayGuest?null:guestCursor;}
        void validate(){
            check();if(committed||guestDeath!=null||table!=oldTable||storage!=oldStorage||station!=oldStation
                    ||selectedBefore!=selected||!Objects.equals(cursorBefore,cursor)||!before.equals(inventory.snapshot(selected)))
                throw new IllegalStateException("death inventory changed");
        }
        void commit(Consumer<byte[]> send){
            validate();committed=true;
            for(int n=0;n<PlayerInventory.SLOTS;n++)inventory.setSlot(n,selected,null);
            for(var slot:retained)inventory.setSlot(slot.slot(),selected,slot.stack());
            if(!keep)for(var slot:PlayerInventory.Equipment.values())inventory.setWorn(slot,null);
            for(int n=0;n<=4;n++)inventory.setMenuSlot(n,null);
            if(table!=null){send.accept(PlayContainerPackets.writeClientboundClose(table.id));table=null;}
            if(storage!=null){
                var closing=storage;
                if(delayGuest){
                    // The physical inventory's death already committed. Move only the
                    // exact guest cursor into the dead-body receipt; don't close the
                    // tracked view or publish a cursor packet before remove_dead.
                    guestDeath=new GuestDeath(closing,guestCursor,fullGuestCursor);
                    cursor=null;return;
                }
                if(closing.guestBundles()){
                    // The known dead view is no longer an active inventory before the
                    // CLOSED-gone guest callback. Its immutable plugin top is the snapshot.
                    storage=null;cursor=null;
                    closing.contents.closed(spectatorMode());
                    send.accept(PlayContainerPackets.writeClientboundClose(closing.id));
                }else{closing.contents.closed(spectatorMode());send.accept(PlayContainerPackets.writeClientboundClose(closing.id));storage=null;}
            }
            if(station!=null){send.accept(PlayContainerPackets.writeClientboundClose(station.id));station=null;}
            cursor=null;send.accept(contentPacket());
        }
        void completeProgress(){
            check();
            if(!committed)throw new IllegalStateException("death inventory not committed");
            if(progressCompleted)return;
            progressCompleted=true;
            if(statistics!=null){
                statistics.awardCustom("deaths",1);
                statistics.resetCustom("time_since_death");
                statistics.resetCustom("time_since_rest");
            }
        }
    }
    DeathPlan prepareDeath(boolean keep)throws ProtocolException {check();return new DeathPlan(keep);}

    /** An exact memory-menu cursor that is still this authenticated, live player's
     * stock. No arbitrary Store, foreign selector, or rich/selected cursor enters
     * the ordinary coupled departure writer. */
    final class GuestLeave {
        private final Storage window;private final LocalStockMenu top;private final Stack stack;
        private final long revision;private final List<Stack> topBefore;
        private final PlayerInventory.Saved<Stack> playerBefore;private final int selection;
        private boolean retired,used;
        private final boolean stopping;
        GuestLeave(Storage window,LocalStockMenu top,boolean stopping){
            this.window=window;this.top=top;this.stopping=stopping;stack=cursor;revision=top.revision();topBefore=top.snapshot();
            selection=selected;playerBefore=inventory.snapshot(selected);
        }
        Stack stack(){return stack;}
        boolean current(){
            check();return !used&&guestDeath==null&&table==null&&station==null&&selected==selection
                    &&Objects.equals(cursor,stack)&&playerBefore.equals(inventory.snapshot(selected))
                    &&(retired?storage==null&&top.isClosed():storage==window&&(stopping?top.canShutdownDropTop():top.canDropTop())
                        &&top.revision()==revision&&top.snapshot()==topBefore);
        }
        void gone(){
            if(!current()||retired)throw new IllegalStateException("stale guest departure menu");
            // Keep the cursor in the real owner until the paired durable cut
            // accepts it. Any preflight refusal can still return it normally.
            retired=true;storage=null;top.closed(spectatorMode(),false);
        }
        void transferred(){
            if(!retired||!current())throw new IllegalStateException("guest departure source changed");
            used=true;cursor=null;
        }
    }
    /** EOF invalidates the ordinary active-play predicate before the held
     * session's close callback. Do not return this exact cursor in the
     * preceding broadcast; that callback either couples it or returns it. */
    boolean ownsCleanGuestLeaveCursor(){
        check();return guestDeath==null&&storage!=null&&storage.contents instanceof LocalStockMenu top
                &&top.interactive()&&top.canDropTop()&&cursor!=null&&scalarRespawnStack(cursor)
                &&scalarPhysicalInventory()&&ready.getAsBoolean()&&!spectatorMode();
    }
    GuestLeave prepareGuestLeave(java.util.UUID player,long entry,boolean stopping){
        check();
        if(guestDeath!=null||storage==null||!(storage.contents instanceof LocalStockMenu top)||!top.interactive()
                ||!(stopping?top.canShutdownDropTop():top.canDropTop())||cursor==null||!scalarRespawnStack(cursor)||!scalarPhysicalInventory()
                ||storage.localAdmission==null||!player.equals(storage.localAdmission.id())||entry<=0
                ||entry!=storage.localAdmission.entry()||!ready.getAsBoolean()||spectatorMode())return null;
        return new GuestLeave(storage,top,stopping);
    }

    /** One exact dead body's pending virtual-menu removal, independent of live cursor
     * use. Only the death owner may admit its physical item; ordinary departure may
     * conservatively retain it without creating a second physical copy. */
    final class GuestDeath {
        private final Storage window;private final Stack stack;
        private boolean retired;
        private final boolean fullCursor;
        GuestDeath(Storage window,Stack stack,boolean fullCursor){this.window=window;this.stack=stack;this.fullCursor=fullCursor;}
        Stack stack(){return stack;}
        boolean mustDropBeforeDetach(){return fullCursor;}
        void validate(){
            check();if(guestDeath!=this||cursor!=null||table!=null||station!=null
                    ||(!retired&&storage!=window)||(retired&&storage!=null))
                throw new IllegalStateException("guest death menu receipt changed");
        }
        void retire(Consumer<byte[]> send,boolean notify){
            validate();if(retired)return;
            // Detach before the immutable gone callback, including unload/reload.
            retired=true;storage=null;window.contents.closed(spectatorMode());
            if(notify)send.accept(PlayContainerPackets.writeClientboundClose(window.id));
        }
        void finish(Consumer<byte[]> send,boolean notify){
            validate();retire(send,notify);guestDeath=null;
            if(notify)send.accept(contentPacket());
        }
        boolean returnForDeparture()throws ProtocolException{
            validate();
            if(stack!=null){
                var saved=inventory.snapshot(selected);
                var copy=PlayerInventory.restore(saved.items(),saved.equipment());
                var plan=StockCursorReturn.plan(copy,selected,stack);
                if(plan.isEmpty()||!plan.orElseThrow().apply(copy,selected,stack))return false;
                commitReturnedInventory(copy);
            }
            finish(ignored->{},false);return true;
        }
    }
    GuestDeath pendingGuestDeath(){check();return guestDeath;}
    boolean fullGuestDeathPending(){check();return guestDeath!=null&&guestDeath.mustDropBeforeDetach();}
    boolean returnPendingGuestDeath()throws ProtocolException{
        check();return guestDeath==null||guestDeath.returnForDeparture();
    }

    /** Closed ordinary stock scalar state, for the current-rule death/respawn
     * path only. No custom/nested/unknown can_drop decision is inferred. */
    private static boolean scalarRespawnStack(Stack stack){
        if(stack==null)return true;
        if(stack.count()<=0)return false;
        for(var change:stack.patch())
            if(change.component()!=Component.DAMAGE||!(change.value() instanceof NumberValue n)||n.value()<0)
                return false;
        try{return StockItemData.toSavedPlay(stack)!=null;}
        catch(ProtocolException unsupported){return false;}
    }
    boolean scalarClosedInventory(){
        check();if(table!=null||storage!=null||station!=null||cursor!=null)return false;
        return scalarPhysicalInventory();
    }
    /** Current-rule death is also provable for an exact stock guest-memory menu;
     * opaque local stores and selected/rich stacks retain the older conservative route. */
    boolean scalarGuestDeathInventory(){
        check();return table==null&&station==null&&storage!=null&&storage.guestBundles()
                &&scalarRespawnStack(cursor)&&scalarPhysicalInventory();
    }
    private boolean scalarPhysicalInventory(){
        for(int i=0;i<=4;i++)if(inventory.menuSlot(i)!=null)return false;
        for(int i=0;i<PlayerInventory.SLOTS;i++)if(!scalarRespawnStack(inventory.slot(i,selected)))return false;
        for(var slot:PlayerInventory.Equipment.values())if(!scalarRespawnStack(inventory.worn(slot)))return false;
        return true;
    }
    /** Native respawned_player(keeps=false) copies no ordinary drop-capable
     * scalar stacks. This is not another death/drop or statistic event. */
    boolean discardProvenScalarRespawnInventory(){
        check();if(!scalarClosedInventory())return false;
        for(int i=0;i<PlayerInventory.SLOTS;i++)inventory.setSlot(i,selected,null);
        for(var slot:PlayerInventory.Equipment.values())inventory.setWorn(slot,null);
        inventory.changeWatchedHand(0);selected=0;
        return true;
    }


    public PlayContainerPackets.ContentUpdate<Stack> initialContent() {
        check();
        var slots = new ArrayList<Stack>(PlayerInventory.MENU_SLOTS);
        for (int n = 0; n < PlayerInventory.MENU_SLOTS; n++) slots.add(inventory.menuSlot(n));
        return new PlayContainerPackets.ContentUpdate<>(0, menu.state(), slots, cursor);
    }
    boolean cleanForTransfer() {
        check();
        if (cursor != null || table != null) return false;
        for (int n = 0; n <= 4; n++) if (inventory.menuSlot(n) != null) return false;
        return true;
    }
    byte[] contentPacket() {
        check();
        return encode(() -> PlayContainerPackets.writeContent(initialContent(), items.stockMapCodec()));
    }
    boolean receiveHandSwap(byte[] body,calcite.game.AuthoritativeMovement.Snapshot motion,Runnable stopUsing)
            throws ProtocolException {
        check();
        int action=calcite.wire.PlayBlockActionPackets.readAction(body).action();
        if(action!=calcite.game.PlayerDigging.Action.SWAP_ITEM_WITH_OFFHAND.ordinal())return false;
        if(!ready.getAsBoolean()||!motion.loaded()||motion.awaitingTeleport()||!motion.profile().body().alive()
                ||motion.profile().mode()==calcite.game.AuthoritativeMovement.Mode.SPECTATOR)return true;
        int hand=36+selected,offhand=45;
        var main=inventory.menuSlot(hand);
        var off=inventory.menuSlot(offhand);
        int mainPick=inventory.bundlePick(hand),offPick=inventory.bundlePick(offhand);
        inventory.setMenuSlot(offhand,main);
        inventory.pickBundleItem(offhand,mainPick);
        inventory.setMenuSlot(hand,off);
        inventory.pickBundleItem(hand,offPick);
        if(stopUsing!=null)stopUsing.run();
        return true;
    }

    @FunctionalInterface interface HeldSelection {
        boolean allow(int oldSlot,int requested)throws IOException;
    }

    /** Check the owner's event before accepting the client's predicted selection. */
    void select(byte[] body,calcite.game.AuthoritativeMovement.Snapshot motion,HeldSelection callback,
                Runnable stopMainHandUse,Consumer<byte[]> send)throws IOException {
        check();
        if(!(PlayHeldInputPackets.read(body) instanceof PlayHeldInputPackets.Carried carried))
            throw new ProtocolException("expected a carried item selection");
        int requested=carried.slot();
        if(!motion.loaded()||motion.awaitingTeleport()||requested<0||requested>=PlayerInventory.HOTBAR_SLOTS
                ||requested==selected)return;
        if(callback!=null&&!callback.allow(selected,requested)){
            send.accept(calcite.wire.PlayJoinPackets.writeHeldSlot(selected));
            return;
        }
        inventory.changeWatchedHand(requested);
        if(stopMainHandUse!=null)stopMainHandUse.run();
        selected=requested;
    }
    /** Return cursor and grid stock as one plan, before freezing the player save. */
    public void drained(calcite.world.SavedWorldStart.PlayerSession lease, calcite.wire.LoginConfigurationSession.Result source,
                        BoundedPlayTranscript.CloseInfo close) throws IOException {
        check();
        if(!returnPendingGuestDeath())throw new IOException("cannot retain pending guest death cursor");
        if (close.failure().isPresent() || (close.reason() != BoundedPlayTranscript.CloseReason.PEER_EOF
                && close.reason() != BoundedPlayTranscript.CloseReason.OWNER_SHUTDOWN)) {
            if(storage!=null)storage.contents.closed(spectatorMode());
            lease.drainedSelectedStock(source, close, inventory, cursor, selected);
            return;
        }
        if (table != null && !closeTable()) throw new IOException("inventory has no room for the crafting table grid");
        if (storage != null && !closeStorage()) throw new IOException("cannot return storage cursor");
        if (station != null && !closeStation()) throw new IOException("cannot return station cursor");
        if (!returnTransient()) throw new IOException("inventory close cannot return all cursor and crafting stock");
        lease.drainedSelectedStock(source, close, inventory, cursor, selected);
    }
    void drained(calcite.world.SavedWorldStart.PlayerSession lease,calcite.wire.LoginConfigurationSession.Result source,
                 BoundedPlayTranscript.CloseInfo close,StockPlayVitals vitals,
                 PreparedSavedRecipeBook savedBook,PreparedFreshRecipeBook freshBook)throws IOException {
        check();
        if(!returnPendingGuestDeath())throw new IOException("cannot retain pending guest death cursor");
        if (table != null && !closeTable()) throw new IOException("inventory has no room for the crafting table grid");
        if (storage != null && !closeStorage()) throw new IOException("cannot return storage cursor");
        if (station != null && !closeStation()) throw new IOException("cannot return station cursor");
        if(!returnTransient())throw new IOException("inventory close cannot return all cursor and crafting stock");
        lease.drainedLiveStockWithBook(source,close,inventory,cursor,selected,vitals,savedBook,freshBook);
    }
    private boolean returnTransient() throws ProtocolException {
        var transientStacks = new ArrayList<Stack>();
        if (cursor != null) transientStacks.add(cursor);
        for (int n = 1; n <= 4; n++) if (inventory.menuSlot(n) != null) transientStacks.add(inventory.menuSlot(n));
        if (!returnStacks(transientStacks)) return false;
        for (int n = 0; n <= 4; n++) inventory.setMenuSlot(n, null);
        cursor = null;
        return true;
    }
    /** Return as much as fits, reserving all physical overflow before committing any changes. */
    private boolean returnStacks(List<Stack> stacks) throws ProtocolException {
        var saved=inventory.snapshot(selected);
        var copy=PlayerInventory.restore(saved.items(),saved.equipment());
        var overflow=new ArrayList<Stack>();
        for(var stack:stacks) {
            var plan=StockCursorReturn.planMenuClosePartial(copy,selected,stack);
            if(plan.isEmpty()||!plan.orElseThrow().apply(copy,selected,stack))return false;
            if(plan.orElseThrow().remainder()!=null)overflow.add(plan.orElseThrow().remainder());
        }
        if(!overflow.isEmpty()) {
            var transfer=transfers==null?null:transfers.get();
            if(transfer==null)return false;
            var drops=transfer.prepareMenuDrops(overflow);
            if(drops.isEmpty())return false;
            drops.orElseThrow().commit();
        }
        commitReturnedInventory(copy);
        return true;
    }
    /** A checkpoint may return transient stock in a detached copy without altering the open menu. */
    java.util.Optional<PlayerInventory<Stack>> checkpointInventory() throws ProtocolException {
        check();if(guestDeath!=null)return Optional.empty();
        var saved=inventory.snapshot(selected);
        var copy=PlayerInventory.restore(saved.items(),saved.equipment());
        var stacks=new ArrayList<Stack>();
        if(cursor!=null)stacks.add(cursor);
        if(table==null) {
            for(int n=1;n<=4;n++)if(inventory.menuSlot(n)!=null)stacks.add(inventory.menuSlot(n));
        } else {
            for(int n=1;n<=9;n++)if(table.grid[n]!=null)stacks.add(table.grid[n]);
        }
        if(station!=null)station.addVirtualInputs(stacks);
        for(var stack:stacks) {
            var plan=StockCursorReturn.planMenuClose(copy,selected,stack);
            if(plan.isEmpty()||!plan.orElseThrow().apply(copy,selected,stack))return java.util.Optional.empty();
        }
        return java.util.Optional.of(copy);
    }
    private void commitReturnedInventory(PlayerInventory<Stack> copy) {
        for (int n=0;n<PlayerInventory.SLOTS;n++) {
            Stack updated=copy.slot(n,selected);
            if (!Objects.equals(inventory.slot(n,selected),updated)) inventory.setSlot(n,selected,updated);
        }
        Stack offhand=copy.menuSlot(45);
        if (!Objects.equals(inventory.menuSlot(45),offhand)) inventory.setMenuSlot(45,offhand);
    }
    private InventoryMenu.ActionOutcome swapOverflow(InventoryMenu.World<Stack> world,int target,
            int targetMenu,int fromMenu,Stack source,Stack displaced,int capacity) {
        try {
            var saved=inventory.snapshot(selected);
            var copy=PlayerInventory.restore(saved.items(),saved.equipment());
            copy.setMenuSlot(fromMenu,new Stack(source.item(),source.count()-capacity,source.patch()));
            Stack placed=new Stack(source.item(),capacity,source.patch());
            if(targetMenu>=0)copy.setMenuSlot(targetMenu,placed);
            var plan=StockCursorReturn.planMenuClosePartial(copy,selected,displaced);
            if(plan.isEmpty()||!plan.orElseThrow().apply(copy,selected,displaced))
                return InventoryMenu.ActionOutcome.UNSUPPORTED;
            Stack remainder=plan.orElseThrow().remainder();
            if(remainder!=null&&!commitCraftingOverflow(List.of(remainder)))return InventoryMenu.ActionOutcome.DONE;
            commitReturnedInventory(copy);
            if(targetMenu<9)world.setSlot(target,placed);
            return InventoryMenu.ActionOutcome.DONE;
        } catch(ProtocolException failure) { throw new UncheckedIOException(failure); }
    }
    private void check() {
        if (Thread.currentThread() != owner) throw new IllegalStateException("stock inventory belongs to its player owner");
    }
    @FunctionalInterface private interface Encode { byte[] body() throws ProtocolException; }
    private static byte[] encode(Encode operation) {
        try { return operation.body(); } catch (ProtocolException error) { throw new UncheckedIOException(error); }
    }

    /** Open a table only with a clean player grid. The validity check remains bound to the clicked block. */
    boolean openTable(BooleanSupplier valid, Consumer<byte[]> send) throws ProtocolException {
        check();
        if (table != null || storage != null || station != null || cursor != null || !ready.getAsBoolean() || !valid.getAsBoolean()) return false;
        for (int n = 0; n <= 4; n++) if (inventory.menuSlot(n) != null) return false;
        nextContainer = nextContainer % 100 + 1;
        table = new Table(nextContainer, valid);
        send.accept(PlayCraftingTablePackets.open(nextContainer));
        table.withOutput(send, table.menu::initialize);
        return true;
    }
    boolean tableOpen() { check(); return guestDeath!=null || table != null || storage != null || station != null; }

    boolean openLocalMenu(LocalStockMenu view,java.util.UUID id,long entry,BooleanSupplier valid,Consumer<byte[]> send,
                          Consumer<List<byte[]>> retirementSend)throws ProtocolException{
        check();if(!ready.getAsBoolean()||spectatorMode()||!valid.getAsBoolean())return false;
        for(int n=0;n<=4;n++)if(inventory.menuSlot(n)!=null)return false;
        int next=nextContainer%100+1;var body=view.open(next); // validate new screen before retiring anything
        boolean wasApplying=applyingLocalMenu;applyingLocalMenu=true;
        try{
            if(tableOpen()){
                if(storage==null||!(storage.contents instanceof LocalStockMenu prior)||!view.replaces(prior))return false;
                // Exactly the old memory view's owner, no physical or foreign-plugin store. The
                // ordinary close transaction returns the real cursor and sends CLOSED first.
                if(!closeLocalStorage(send,true))return false;
            }
            if(cursor!=null||tableOpen()||!ready.getAsBoolean()||spectatorMode()||!valid.getAsBoolean())return false;
            if(!view.claim(id,entry,()->{
                check();if(storage==null||storage.contents!=view)return true;
                var retired=new ArrayList<byte[]>();
                if(!closeLocalStorage(retired::add,true))return false;
                retirementSend.accept(List.copyOf(retired));return true;
            }))return false;
            nextContainer=next;storage=new Storage(next,view,valid);
            storage.localAdmission=new LocalAdmission(id,entry,valid,retirementSend);
            send.accept(body);storage.withOutput(send,storage.menu::initialize);
            view.opened();if(storage!=null&&storage.contents==view&&view.synchronous())settleLocalMenu(storage,send);return true;
        }finally{applyingLocalMenu=wasApplying;}
    }

    boolean openStorage(LivePlayWorld world,List<calcite.game.BlockPos> parts,StockStorageMenu.Kind kind,
                        BooleanSupplier valid,Consumer<byte[]> send) throws ProtocolException {
        return openStorage(world,parts,kind,valid,()->null,send);
    }
    boolean openStorage(LivePlayWorld world,List<calcite.game.BlockPos> parts,StockStorageMenu.Kind kind,
                        BooleanSupplier valid,java.util.function.Supplier<calcite.game.Aabb> viewer,Consumer<byte[]> send)throws ProtocolException{
        return openStorage(world,parts,kind,valid,viewer,send,null);
    }
    @FunctionalInterface interface PendingChestFill {boolean fill()throws IOException;}
    boolean openStorage(LivePlayWorld world,List<calcite.game.BlockPos> parts,StockStorageMenu.Kind kind,
                        BooleanSupplier valid,java.util.function.Supplier<calcite.game.Aabb> viewer,Consumer<byte[]> send,
                        PendingChestFill fill)throws ProtocolException{
        check();
        if(table!=null||storage!=null||station!=null||cursor!=null||!ready.getAsBoolean()||!valid.getAsBoolean())return false;
        for(int n=0;n<=4;n++)if(inventory.menuSlot(n)!=null)return false;
        // All existing window/cursor/readiness gates ran first. Only the
        // ordinary actual use-on-block caller can supply this seeded
        // source, never the command, spectator, or direct menu surfaces.
        if(fill!=null&&kind==StockStorageMenu.Kind.CHEST&&parts.size()==1&&world.blockEntity(parts.getFirst())
                .filter(e->e.children().containsKey("LootTable")).isPresent()){
            if(spectatorMode())return false;
            try{if(!fill.fill())return false;}
            catch(IOException unavailable){throw new UncheckedIOException(unavailable);}
        }
        StockStorageMenu contents;
        try { contents=new StockStorageMenu(world,parts,kind,held()); }
        catch(ProtocolException unavailable) { return false; }
        if(!contents.canOpen(spectatorMode()))return false;
        nextContainer=nextContainer%100+1;
        storage=new Storage(nextContainer,contents,valid);
        send.accept(contents.open(nextContainer));
        storage.withOutput(send,storage.menu::initialize);
        contents.opened(this::spectatorMode,viewer);
        return true;
    }

    boolean openStation(LiveStockStations stations,calcite.game.BlockPos pos,StockStationMenu.Kind kind,
                        BooleanSupplier valid,Consumer<byte[]> send)throws ProtocolException {
        check();
        if(table!=null||storage!=null||station!=null||cursor!=null||!ready.getAsBoolean()||!valid.getAsBoolean())return false;
        for(int n=0;n<=4;n++)if(inventory.menuSlot(n)!=null)return false;
        if(kind==StockStationMenu.Kind.CARTOGRAPHY&&mapScaling==null)return false;
        var contents=kind.virtual()?stations.virtual(kind,mapScaling):stations.menu(pos).orElse(null);
        if(contents==null||contents.kind()!=kind)return false;
        if(kind==StockStationMenu.Kind.SMITHING&&verifiedStockTrim)contents.enableVerifiedStockTrim();
        nextContainer=nextContainer%100+1;
        station=new Station(nextContainer,stations,pos,contents,valid);
        send.accept(kind.open(nextContainer));
        station.withOutput(send,()->{station.menu.initialize();station.sendData();});
        return true;
    }

    void receiveButton(int id,byte[] body,Consumer<byte[]> send)throws ProtocolException {
        check();
        var click=PlayContainerButtonPackets.read(body);
        if(station==null)return;
        if(!station.live()){closeStationAndNotify(send);return;}
        if(click.container()!=station.id||!ready.getAsBoolean()||spectatorMode())return;
        if(station.contents.select(click.button())) {
            station.save();
            station.withOutput(send,()->{station.menu.broadcast();station.sendData();});
        }
    }
    private boolean closeStation()throws ProtocolException {
        var returning=new ArrayList<Stack>();
        if(cursor!=null)returning.add(cursor);
        station.addVirtualInputs(returning);
        if(!returning.isEmpty()&&!returnStacks(returning))return false;
        cursor=null;
        menu.takeSharedInventoryView(station.menu,station.start());
        station=null;
        return true;
    }
    private void closeStationAndNotify(Consumer<byte[]> send)throws ProtocolException {
        int id=station.id;
        if(closeStation())send.accept(PlayContainerPackets.writeClientboundClose(id));
        else station.withOutput(send,station.menu::sendAll);
    }
    private void receiveStation(int id,byte[] body,Consumer<byte[]> send)throws ProtocolException {
        if(id==PlayContainerPackets.CLOSE_ID) {
            if(PlayContainerPackets.readClose(body)==station.id&&!closeStation()) {
                send.accept(station.contents.kind().open(station.id));
                station.withOutput(send,()->{station.menu.sendAll();station.resetData();station.sendData();});
            }
            return;
        }
        if(!station.live()){closeStationAndNotify(send);return;}
        station.withOutput(send,()->{station.binding.click(body);station.sendData();});
        station.save();
    }

    /** Station slots are shared with the world for block entities and private for workstations. */
    private final class Station implements InventoryMenu.World<Stack>,ContainerShiftTransfer.Slots<Stack> {
        final int id;
        final LiveStockStations stations;
        final calcite.game.BlockPos pos;
        final StockStationMenu contents;
        final BooleanSupplier valid;
        final InventoryMenu<Stack> menu;
        final PlayInventoryBinding<Stack> binding;
        Consumer<byte[]> output;
        int[] sentData;
        long cartographySounded;
        StockLockedMapDelivery.ExplorerTarget pendingCartographyTarget;
        Station(int id,LiveStockStations stations,calcite.game.BlockPos pos,StockStationMenu contents,BooleanSupplier valid) {
            this.id=id;this.stations=stations;this.pos=pos;this.contents=contents;this.valid=valid;
            menu=new InventoryMenu<>(this,0,id);
            binding=new PlayInventoryBinding<>(menu,new PlayContainerPackets.Bounds(items.itemCount(),items.componentCount()));
        }
        @FunctionalInterface interface Operation { void run()throws ProtocolException; }
        void withOutput(Consumer<byte[]> sink,Operation operation)throws ProtocolException {
            if(output!=null)throw new IllegalStateException("nested station output");
            output=Objects.requireNonNull(sink);
            try{operation.run();}finally{output=null;}
        }
        boolean live() {
            return valid.getAsBoolean()&&(contents.kind().virtual()||stations.menu(pos).orElse(null)==contents);
        }
        void save() {
            if(contents.kind().virtual())return;
            try {
                if(!stations.save(pos))throw new IllegalStateException("station changed during interaction");
            } catch(IOException failure){throw new UncheckedIOException(failure);}
        }
        int start(){return contents.size();}
        void addVirtualInputs(List<Stack> returning) {
            if(!contents.kind().virtual())return;
            for(int n=0;n<start();n++)if(n!=contents.resultSlot()&&contents.slot(n)!=null)returning.add(contents.slot(n));
        }
        void resetData(){sentData=null;}
        void sendData() {
            int[] data=contents.kind()==StockStationMenu.Kind.STONECUTTER?new int[]{contents.selected()}:contents.data();
            for(int n=0;n<data.length;n++)if(sentData==null||n>=sentData.length||data[n]!=sentData[n])
                output.accept(PlayContainerPackets.writeDataSlot(new PlayContainerPackets.DataSlotUpdate(id,(short)n,(short)data[n])));
            sentData=data;
        }
        @Override public int menuSize(){return start()+36;}
        @Override public boolean playerInventoryListener(int n){return n>=start()&&n<start()+36;}
        @Override public void inventoryChanged(int n,Stack stack){inventoryReceipt(stack,output);}
        @Override public void finishClick(PlayContainerPackets.Header header,InventoryMenu.ActionOutcome outcome){
            if(inventoryReceiptsStarted&&outcome==InventoryMenu.ActionOutcome.DONE)save();
        }
        @Override public boolean resultSlot(int n){return n==contents.resultSlot();}
        @Override public boolean ready(){return ready.getAsBoolean()&&valid.getAsBoolean();}
        @Override public boolean spectator(){return spectatorMode();}
        @Override public boolean infiniteMaterials(){return creativeMode();}
        @Override public void acted(){}
        @Override public Stack slot(int n) {
            return n>=0&&n<start()?contents.slot(n):n>=start()&&n<start()+36?inventory.menuSlot(9+n-start()):
                    n==start()+36?inventory.menuSlot(45):null;
        }
        @Override public Stack get(int n){return slot(n);}
        @Override public void setSlot(int n,Stack s) {
            if(n>=0&&n<start()){
                // Any input write refreshes/replaces a retained made result.
                // A pending target receipt can no longer belong to that slot.
                if(contents.kind()==StockStationMenu.Kind.CARTOGRAPHY&&n!=contents.resultSlot())
                    pendingCartographyTarget=null;
                contents.setSlot(n,s);
            }
            else if(n>=start()&&n<start()+36)inventory.setMenuSlot(9+n-start(),s);
            else if(n==start()+36)inventory.setMenuSlot(45,s);
        }
        @Override public void setByPlayer(int n,Stack s){setSlot(n,s);}
        @Override public void replace(int n,Stack s){setSlot(n,s);}
        @Override public void changed(int n){}
        @Override public Stack carried(){return cursor;}
        @Override public void setCarried(Stack s){cursor=s;}
        @Override public Stack withCount(Stack s,int count){return new Stack(s.item(),count,s.patch());}
        @Override public int count(Stack s){return s.count();}
        @Override public boolean sameStack(Stack a,Stack b){return sameMenuStack(a,b);}
        @Override public boolean sameComponents(Stack a,Stack b){return sameMenuComponents(a,b);}
        @Override public boolean sameItem(Stack a,Stack b){return a.item()==b.item();}
        @Override public boolean stackable(Stack s){return menuStackable(s);}
        @Override public boolean quickMoveStackable(Stack s){return menuStackable(s);}
        @Override public boolean mayPickup(int n){return n>=0&&n<=start()+36;}
        @Override public boolean mayPlace(int n,Stack s){
            return n>=0&&n<=start()+36&&(n>=start()||contents.mayPlace(n,s));
        }
        @Override public boolean ordinaryPickup(int n){return mayPickup(n);}
        @Override public boolean ordinarySwapSlot(int n){return mayPickup(n);}
        @Override public InventoryMenu.ActionOutcome swapOverflow(int target,int from,Stack source,Stack displaced,int capacity){
            if(brewedReceipts==null||creativeMode()||spectatorMode()||contents.kind()!=StockStationMenu.Kind.BREWING_STAND||
                    target<0||target>=3||from<start()+27||from>start()+36||capacity!=1||
                    source.item()!=StockItemData.id("minecraft:glass_bottle")||!source.patch().isEmpty()||
                    source.count()<2||source.count()>64||displaced.count()!=1)return InventoryMenu.ActionOutcome.UNSUPPORTED;
            // Only already admitted ordinary stock bottles, without custom
            // potion patches or wider slot/entity authority.
            boolean plain=calcite.world.ManagedBrewStation.plainPotion(displaced);
            if(displaced.patch().isEmpty()){
                String name=StockItemData.name(displaced.item());
                plain=name.equals("minecraft:glass_bottle")||name.equals("minecraft:potion")||
                        name.equals("minecraft:splash_potion")||name.equals("minecraft:lingering_potion");
            }
            if(!plain)return InventoryMenu.ActionOutcome.UNSUPPORTED;
            try{
                var before=inventory.snapshot(selected);
                var copy=PlayerInventory.restore(before.items(),before.equipment());
                int fromMenu=from==start()+36?45:9+from-start();
                copy.setMenuSlot(fromMenu,withCount(source,source.count()-1));
                var plan=StockCursorReturn.planMenuClosePartial(copy,selected,displaced);
                if(plan.isEmpty()||!plan.orElseThrow().apply(copy,selected,displaced))
                    return InventoryMenu.ActionOutcome.UNSUPPORTED;
                var remainder=plan.orElseThrow().remainder();
                // Actual player thrower, held entity column and accepted
                // physical transfer. Never erase the displaced stack when
                // that owner is unavailable.
                if(remainder!=null){
                    var transfer=transfers==null?null:transfers.get();
                    if(transfer==null)return InventoryMenu.ActionOutcome.DONE;
                    var drop=transfer.preparePlayerMenuDrop(remainder,StockPlayInventoryOwner.this);
                    if(drop.isEmpty()||!drop.orElseThrow().commit())return InventoryMenu.ActionOutcome.DONE;
                }
                commitReturnedInventory(copy);
                setByPlayer(target,withCount(source,1));
                taken(target,displaced);
                if(remainder!=null)countDrop(remainder);
                return InventoryMenu.ActionOutcome.DONE;
            }catch(ProtocolException failure){throw new UncheckedIOException(failure);}
        }
        @Override public boolean mayQuickCraft(int n,Stack s){return n<menuSize()&&mayPlace(n,s);}
        @Override public int itemMaximum(Stack s){return items.effective(s,Component.MAX_STACK_SIZE) instanceof NumberValue n?n.value():1;}
        @Override public int slotMaximum(int n,Stack s){return n>=0&&n<start()?contents.maximum(n,s):itemMaximum(s);}
        @Override public int maximum(int n,Stack s){return slotMaximum(n,s);}
        @Override public PlayContainerPackets.HashedStack hashVisible(Stack s){
            try{
                if(contents.kind()==StockStationMenu.Kind.CARTOGRAPHY&&sameMenuStack(slot(contents.resultSlot()),s)&&postProcessed(s))
                    return StockItemData.hashVisibleCartographyResult(s);
                return StockItemData.hashVisiblePlay(s);
            }catch(ProtocolException failure){throw new UncheckedIOException(failure);}
        }
        // Native fits_stack_save short-circuits on the already admitted stock
        // registry. Whether a remainder can really be thrown is decided by
        // the later owner-specific reservation, never by this shape check.
        @Override public boolean fitsSwapDisplaced(Stack displaced){return true;}
        @Override public boolean fitsItemEntity(Stack s){return canThrow();}
        @Override public boolean commitCursorThrow(Stack s){return throwCursor(s);}
        @Override public boolean commitSlotThrow(int n,Stack before,Stack taken,Stack rest){return throwSlot(this,n,before,taken,rest);}
        @Override public void cursorThrown(Stack s){countDrop(s);}
        @Override public void sendFull(int state,List<Stack> slots,Stack carried){
            externalStateSent(state);
            output.accept(encode(()->PlayContainerPackets.writeResultContent(
                    new PlayContainerPackets.ContentUpdate<>(id,state,slots,carried),items.stockMapCodec(),
                    contents.kind()==StockStationMenu.Kind.CARTOGRAPHY?items.stockCartographyResultCodec():items.stockMapCodec(),
                    contents.resultSlot())));
        }
        @Override public void sendSlot(int state,int n,Stack s){
            externalStateSent(state);
            output.accept(encode(()->PlayContainerPackets.writeSlot(
                    new PlayContainerPackets.SlotUpdate<>(id,state,(short)n,s),
                    contents.kind()==StockStationMenu.Kind.CARTOGRAPHY&&n==contents.resultSlot()?items.stockCartographyResultCodec():items.stockMapCodec())));
        }
        @Override public void sendCursor(Stack s){output.accept(encode(()->PlayContainerPackets.writeCursor(s,items.stockMapCodec())));}
        @Override public void taken(int n,Stack stack) {
            // PotionSlot.onTake is not a recipe result. The native slot can
            // award even a water/no-base-potion stack, including a hotbar
            // swap. A bottle merely brewing or being inserted never does.
            if(contents.kind()==StockStationMenu.Kind.BREWING_STAND&&n>=0&&n<3){
                if(brewedReceipts!=null&&items.effective(stack,Component.POTION_CONTENTS) instanceof ScalarItemStacks.PotionValue){
                    // Native container_changed before menu_effects. Do not
                    // publish from an uncommitted block-entity mutation.
                    save();
                    brewedReceipts.accept(stack);
                }
                return;
            }
            if(n!=contents.resultSlot())return;
            if(contents.kind()==StockStationMenu.Kind.CARTOGRAPHY){
                var made=pendingCartographyTarget;pendingCartographyTarget=null;
                if(made!=null&&made.equals(StockLockedMapDelivery.explorerTarget(stack))&&
                        (made.equals(StockLockedMapDelivery.explorerTarget(cursor))||
                         StockLockedMapDelivery.savedExplorerTargets(inventory,selected).contains(made)))
                    savedExplorerTargets.add(made);
                contents.consumeCartographyResult();
                long now=stations.gameTime();
                if(now!=cartographySounded){stations.cartographySound(pos);cartographySounded=now;}
                return;
            }
            if(contents.kind().furnace()) {
                boolean hadRecipes=!contents.recipesUsed().isEmpty();
                var cooked=contents.claimCooked(stationRandom.get());
                countCraft(stack,stack.count());
                if(hadRecipes) {
                    // Commit the taken output and consumed recipe receipt on the station
                    // owner before publishing the award. A later take cannot award it twice.
                    save();
                    try{stationAwards.award(cooked);}
                    catch(IOException failure){throw new UncheckedIOException(failure);}
                }
            } else {
                var receipt=contents.onTake(n);
                if(receipt!=null) {
                    countCraft(stack,stack.count());
                    if(craftReceipts!=null)craftReceipts.accept(new CraftReceipt(receipt.recipe(),receipt.inputs(),false));
                }
            }
        }
        @Override public InventoryMenu.ActionOutcome pickupOverride(int n,boolean primary) {
            if(!contents.kind().virtual()||n!=contents.resultSlot())return null;
            Stack result=slot(n),carried=cursor;
            if(result==null)return InventoryMenu.ActionOutcome.DONE;
            if(postProcessed(result)){
                // A fresh map ID cannot merge with the preview's source ID.
                if(carried!=null)return InventoryMenu.ActionOutcome.DONE;
                result=processCartography(result);
                if(result==null)return InventoryMenu.ActionOutcome.DONE;
            }
            if(carried!=null&&(!sameComponents(carried,result)||
                    carried.count()+result.count()>itemMaximum(carried)))return InventoryMenu.ActionOutcome.DONE;
            setSlot(n,null);
            cursor=carried==null?result:withCount(carried,carried.count()+result.count());
            taken(n,result);
            return InventoryMenu.ActionOutcome.DONE;
        }
        private boolean postProcessed(Stack stack){
            return stack!=null&&stack.patch().stream().anyMatch(c->c.component()==Component.MAP_POST_PROCESSING);
        }
        private Stack processCartography(Stack preview){
            pendingCartographyTarget=null;
            if(contents.kind()!=StockStationMenu.Kind.CARTOGRAPHY||mapScaling==null)return null;
            // Revalidate current authoritative source before allocating. Ordinary
            // inputs cannot contain this transient, and only result slot two calls this.
            var sourceId=items.effective(contents.slot(0),Component.MAP_ID);
            if(!(sourceId instanceof NumberValue n)||n.value()<0)return null;
            var source=mapScaling.snapshot(n.value());
            var step=items.effective(preview,Component.MAP_POST_PROCESSING);
            if(source==null||source.locked()||
                    (step==calcite.wire.StockItemTransient.MapStep.SCALE?source.scale()>=4:
                     step!=calcite.wire.StockItemTransient.MapStep.LOCK||!mapScaling.savedOnlyLockSource(n.value(),source)))return null;
            var target=StockLockedMapDelivery.explorerTarget(contents.slot(0));
            var requested=StockLockedMapDelivery.explorerTarget(preview);
            var result=mapScaling.processCartographyResult(preview);
            var nextId=items.effective(result,Component.MAP_ID);
            if(!(nextId instanceof NumberValue next)||next.value()==n.value())return null;
            var made=StockLockedMapDelivery.explorerTarget(result);
            if(target!=null&&target.equals(requested)&&savedExplorerTarget(target)&&made!=null
                    &&made.item()==target.item()&&made.id()!=target.id()&&made.target().equals(target.target()))pendingCartographyTarget=made;
            return result;
        }
        private int move(Stack stack,int left,List<Integer> targets) {
            if(menuStackable(stack))for(int n:targets) {
                if(left<=0)break;
                Stack here=slot(n);
                if(here==null||!mayPlace(n,stack)||!sameComponents(here,stack))continue;
                int count=Math.min(left,Math.min(itemMaximum(stack),slotMaximum(n,stack))-here.count());
                if(count<=0)continue;
                setSlot(n,withCount(here,here.count()+count));left-=count;
            }
            for(int n:targets) {
                if(left<=0)break;
                if(slot(n)!=null||!mayPlace(n,stack))continue;
                int count=Math.min(left,Math.min(itemMaximum(stack),slotMaximum(n,stack)));
                if(count>0){setSlot(n,withCount(stack,count));left-=count;}
            }
            return left;
        }
        /** Native empty numbered-hotbar/offhand SWAP of an actual
         * cartography result. The other end is a physical inventory slot
         * and must be empty before an ID is durably made. */
        private InventoryMenu.ActionOutcome cartographyResultSwap(int n,int button){
            if((button!=40&&(button<0||button>=PlayerInventory.HOTBAR_SLOTS))||!mayPickup(n))return InventoryMenu.ActionOutcome.DONE;
            // SWAP's inventory target is not a visible station slot for
            // button 40. Use the existing physical offhand sentinel, not
            // a synthetic client slot or a hidden-slot correction packet.
            int dest=button==40?start()+36:start()+27+button;
            Stack result=slot(n);
            if(result==null||slot(dest)!=null)return InventoryMenu.ActionOutcome.DONE;
            if(postProcessed(result)){
                result=processCartography(result);
                if(result==null)return InventoryMenu.ActionOutcome.DONE;
            }
            setSlot(dest,result);
            setSlot(n,null);
            taken(n,result);
            return InventoryMenu.ActionOutcome.DONE;
        }
        @Override public InventoryMenu.ActionOutcome overrideClick(PlayContainerPackets.Header h) {
            int source=h.slot();
            boolean copying=contents.kind()==StockStationMenu.Kind.CARTOGRAPHY;
            if(copying&&source==contents.resultSlot()&&h.input()==PlayContainerPackets.Input.SWAP)
                return cartographyResultSwap(source,h.button());
            // Existing ordinary transfer paths remain; generic THROW and
            // creative clone are still outside this actual result owner.
            if(copying&&source==contents.resultSlot()&&h.input()!=PlayContainerPackets.Input.PICKUP&&h.input()!=PlayContainerPackets.Input.QUICK_MOVE)
                return InventoryMenu.ActionOutcome.DONE;
            if(h.input()==PlayContainerPackets.Input.QUICK_MOVE) {
                if(source<0||source>=menuSize()||(h.button()!=0&&h.button()!=1))return InventoryMenu.ActionOutcome.DONE;
                Stack stack=slot(source);
                if(stack==null||!mayPickup(source))return InventoryMenu.ActionOutcome.DONE;
                if(contents.kind().virtual()&&source==contents.resultSlot()) {
                    int item=stack.item();
                    var targets=new ArrayList<Integer>();
                    for(int n=menuSize()-1;n>=start();n--)targets.add(n);
                    while(stack!=null&&stack.item()==item) {
                        boolean newlyMade=false;
                        if(copying&&postProcessed(stack)){
                            // CAL-1069: native post-processes the result
                            // before trying the reverse inventory move.
                            stack=processCartography(stack);
                            if(stack==null)break;
                            newlyMade=true;
                        }
                        int left=move(stack,stack.count(),targets);
                        if(left==stack.count()){
                            // Native retains the actual newly made normal result
                            // in slot two when its destination is full. Neither
                            // inputs nor sound nor recipient provenance advance.
                            if(newlyMade)setSlot(source,stack);
                            break;
                        }
                        // Native cartography_quick_move invokes on_take
                        // when even one clone fits. One of each input is
                        // consumed; refresh replaces the untransferred
                        // remainder rather than returning a free copy.
                        setSlot(source,left==0?null:withCount(stack,left));
                        taken(source,withCount(stack,stack.count()-left));
                        stack=slot(source);
                    }
                    return InventoryMenu.ActionOutcome.DONE;
                }
                var targets=new ArrayList<Integer>();
                if(source<start()) {
                    if(source==contents.resultSlot()||contents.kind()==StockStationMenu.Kind.BREWING_STAND)
                        for(int n=menuSize()-1;n>=start();n--)targets.add(n);
                    else for(int n=start();n<menuSize();n++)targets.add(n);
                } else targets.addAll(contents.quickTargets(stack));
                int left=move(stack,stack.count(),targets);
                if(left==stack.count()&&source>=start()) {
                    if(copying&&!targets.isEmpty())return InventoryMenu.ActionOutcome.DONE;
                    targets.clear();
                    int split=start()+27;
                    for(int n=source<split?split:start();n<(source<split?menuSize():split);n++)targets.add(n);
                    left=move(stack,left,targets);
                }
                if(left!=stack.count()) {
                    setSlot(source,left==0?null:withCount(stack,left));
                    taken(source,withCount(stack,stack.count()-left));
                }
                return InventoryMenu.ActionOutcome.DONE;
            }
            if(h.input()==PlayContainerPackets.Input.SWAP) {
                int button=h.button();
                if(source<0||source>=menuSize()||(button!=40&&(button<0||button>8)))return InventoryMenu.ActionOutcome.DONE;
                return HotbarSwap.executeFrom(this,source,button==40?start()+36:start()+27+button);
            }
            if(h.input()==PlayContainerPackets.Input.THROW&&source>=0&&source<start()) {
                Stack before=slot(source);
                if(cursor==null&&before!=null&&mayPickup(source)&&canThrow()) {
                    int count=h.button()==0?1:before.count();
                    Stack take=withCount(before,count), rest=count==before.count()?null:withCount(before,before.count()-count);
                    // The physical transfer already invokes Slot.onTake exactly once.
                    commitSlotThrow(source,before,take,rest);
                }
                return InventoryMenu.ActionOutcome.DONE;
            }
            return null;
        }
    }

    @FunctionalInterface interface ClickGate {
        boolean cancelled(PlayContainerPackets.Header click,List<Stack> visible,Stack cursor)throws IOException;
    }
    private BooleanSupplier listensForClick=()->false;
    private ClickGate clickGate;
    void withClickGate(BooleanSupplier listens,ClickGate gate){
        check();if(clickGate!=null)throw new IllegalStateException("click gate already installed");
        listensForClick=Objects.requireNonNull(listens);clickGate=Objects.requireNonNull(gate);
    }
    @FunctionalInterface interface StockMenuDropGate {PreparedCohortService.StockMenuDropDecision offer(Stack stack)throws IOException;}
    private BooleanSupplier listensForStockMenuDrop=()->false;
    private StockMenuDropGate stockMenuDropGate;
    void withStockMenuDropGate(BooleanSupplier listens,StockMenuDropGate gate){
        check();if(stockMenuDropGate!=null)throw new IllegalStateException("stock menu drop gate already installed");
        listensForStockMenuDrop=Objects.requireNonNull(listens);stockMenuDropGate=Objects.requireNonNull(gate);
    }
    record DirectUseHand(int selected,long epoch,int pick,Stack stack,Object menu) {}
    DirectUseHand directUseHand(PlayerBlockUse.Hand hand) {
        check();
        int slot=hand==PlayerBlockUse.Hand.MAIN?36+selected:45;
        return new DirectUseHand(selected, hand==PlayerBlockUse.Hand.MAIN?inventory.watchHand(selected):0,
                inventory.bundlePick(slot),inventory.menuSlot(slot),activeMenu());
    }
    /** Native whole-view resend publishes only the current peer's ordinary
     * inventory and its actual live open screen, never a stale bootstrap. */
    void resendCurrentInventory(Consumer<byte[]> output)throws ProtocolException {
        check();ingress.repair(output);
        if(table!=null&&table.valid.getAsBoolean())table.withOutput(output,table.menu::sendAll);
        else if(storage!=null&&storage.live())storage.withOutput(output,storage.menu::sendAll);
        else if(station!=null&&station.live())station.withOutput(output,()->{station.menu.sendAll();station.sendData();});
    }
    void repairDirectUse(PlayerBlockUse.Hand hand,Consumer<byte[]> output)throws ProtocolException {
        check();
        if(table!=null)table.withOutput(output,table.menu::sendAll);
        else if(storage!=null)storage.withOutput(output,storage.menu::sendAll);
        else if(station!=null)station.withOutput(output,()->{station.menu.sendAll();station.sendData();});
        else {ingress.repair(output);return;}
        if(hand==PlayerBlockUse.Hand.OFF) {
            var held=inventory.menuSlot(45);
            menu.equipmentSent(45,held);
            output.accept(calcite.wire.PlayStockInventoryReturns.equipment(40,held));
        }
    }
    private InventoryMenu<Stack> activeMenu(){
        return table!=null?table.menu:storage!=null?storage.menu:station!=null?station.menu:menu;
    }
    private int menuId(){return table!=null?table.id:storage!=null?storage.id:station!=null?station.id:0;}
    private boolean validMenu(){
        return table!=null?table.valid.getAsBoolean():storage!=null?storage.valid.getAsBoolean():station!=null?station.live():true;
    }
    private void repairMenuOffhand(Consumer<byte[]> output)throws ProtocolException{
        var held=inventory.menuSlot(45);
        menu.equipmentSent(45,held);
        output.accept(calcite.wire.PlayStockInventoryReturns.equipment(40,held));
    }
    private void correctCancelledClick(Consumer<byte[]> output,boolean offhand)throws ProtocolException{
        if(table!=null)table.withOutput(output,table.menu::cancelledClick);
        else if(storage!=null)storage.withOutput(output,storage.menu::cancelledClick);
        else if(station!=null)station.withOutput(output,()->{station.menu.cancelledClick();station.sendData();});
        else {ingress.cancelledClick(output);return;}
        if(offhand)repairMenuOffhand(output);
    }
    private boolean interceptClick(byte[] body,Consumer<byte[]> output)throws ProtocolException{
        if(clickGate==null||!listensForClick.getAsBoolean()||!ready.getAsBoolean()||spectatorMode()||!validMenu())return false;
        var incoming=PlayContainerPackets.readHeader(body);var header=incoming.header();var clicked=activeMenu();
        if(header.container()!=menuId()||header.slot()>=clicked.world().menuSize())return false;
        // Faults must occur before any trusted handler can observe this packet.
        PlayContainerPackets.readPredictions(incoming.payload(),new PlayContainerPackets.Bounds(items.itemCount(),items.componentCount()));
        if(storage!=null&&!storage.contents.stillSaved())storage.contents.refresh();
        var slots=new ArrayList<Stack>(clicked.world().menuSize());
        for(int n=0;n<clicked.world().menuSize();n++)slots.add(clicked.world().slot(n));
        boolean cancelled;
        try{cancelled=clickGate.cancelled(header,java.util.Collections.unmodifiableList(slots),cursor);}
        catch(IOException failure){throw new UncheckedIOException(failure);}
        // Plugin writes are committed independently. A redirected click must never run against
        // the new menu or its state; the predicted player's own slots are sent again.
        if(clicked!=activeMenu()||header.container()!=menuId()||!validMenu()){
            if(!validMenu()){
                if(table!=null)closeInvalidTable(output);
                else if(storage!=null)closeStorageAndNotify(output);
                else if(station!=null)closeStationAndNotify(output);
            }
            ingress.repair(output);return true;
        }
        if(cancelled||!ready.getAsBoolean()||spectatorMode()){
            correctCancelledClick(output,header.input()==PlayContainerPackets.Input.SWAP&&header.button()==40);
            return true;
        }
        return false;
    }
    // CAL-446/748: visible slot to the player's own inventory. External container
    // stacks need their separate stack-local owner for selected-item state; do not
    // mistake their menu indices (including synthetic offhand) for player slots.
    private int bundleSelectionSlot(int visible){
        if(visible<0)return -1;
        if(table==null&&storage==null&&station==null)return visible<PlayerInventory.MENU_SLOTS?visible:-1;
        int start=table!=null?10:storage!=null?storage.start():station.start();
        return visible>=start&&visible<start+36?visible-start+9:-1;
    }
    private void receiveBundleSelection(byte[] body)throws ProtocolException{
        var selection=PlayContainerPackets.readBundleSelection(body);
        if(!validMenu())return;
        // Native #1781 allows only the player's visible inventory of an
        // interactive virtual menu. Top slots belong to the plugin and a
        // button screen admits no selected-item packet at all.
        if(storage!=null&&storage.guestBundles()&&storage.contents instanceof LocalStockMenu top
                &&(!top.interactive()||selection.slot()<storage.start()))return;
        int slot=bundleSelectionSlot(selection.slot());
        if(slot<0)return;
        var observed=inventory.menuSlot(slot);
        try{
            var result=bundles.select(observed,inventory.bundlePick(slot),selection.selected());
            if(result.isEmpty())return;
            var chosen=result.orElseThrow();
            // A strict template/encoding problem is suppressed, never an inventory mutation.
            String encoding=StockItemData.encodingError(chosen.stack());
            if(encoding!=null)throw new IllegalArgumentException(encoding);
            if(!Objects.equals(chosen.stack(),observed)){
                StockItemData.toSavedPlay(chosen.stack());
                inventory.setMenuSlot(slot,chosen.stack());
            }
            inventory.pickBundleItem(slot,chosen.picked());
        }catch(ProtocolException|IllegalArgumentException invalid){
            System.getLogger(StockPlayInventoryOwner.class.getName()).log(System.Logger.Level.WARNING,
                    "Bundle item selection was ignored: "+invalid.getMessage());
        }
        // Vanilla sends no immediate slot correction for an ordinary pick. The
        // normal menu broadcast observes a repaired contents stack, if any.
    }
    void receiveInventory(int id,byte[] body,Consumer<byte[]> output)throws ProtocolException{
        check();if(guestDeath!=null)return;
        if(id==PlayContainerPackets.BUNDLE_SELECT_ID){receiveBundleSelection(body);return;}
        if(id==PlayContainerPackets.CLICK_ID&&storage!=null&&storage.contents instanceof LocalStockMenu){
            var incoming=PlayContainerPackets.readHeader(body);
            var predictions=PlayContainerPackets.readPredictions(incoming.payload(),new PlayContainerPackets.Bounds(items.itemCount(),items.componentCount()));
            var window=storage;var view=(LocalStockMenu)window.contents;
            if(view.synchronous())settleLocalMenu(window,output);
            if(storage!=window)return;
            if(!window.live()){closeStorageAndNotify(output);return;}
            if(!window.accepts(incoming.header())||spectatorMode()||!ready.getAsBoolean()){
                window.withOutput(output,window.menu::cancelledClick);return;
            }
            long revision=view.revision();int state=window.menu.state();
            if(interceptClick(body,output)){if(storage==window&&view.synchronous())settleLocalMenu(window,output);return;}
            if(storage==window&&view.synchronous()){
                settleLocalMenu(window,output);
                // Native inventory_click may edit or retire the view before its
                // gesture runs. It already published its successor; do not
                // execute or issue another correction against its old state.
                if(storage!=window||view.revision()!=revision||window.menu.state()!=state){
                    if(incoming.header().input()==PlayContainerPackets.Input.SWAP&&incoming.header().button()==40)repairMenuOffhand(output);
                    return;
                }
            }
            if(storage==window){window.localClick(incoming.header(),predictions,output);if(storage==window&&view.synchronous())settleLocalMenu(window,output);}
            return;
        }
        if(id==PlayContainerPackets.CLICK_ID&&interceptClick(body,output))return;
        // Native completed_crafts runs only after the entire ordinary
        // result click and its inventory broadcast, never after preview,
        // station, speculative guest menu or a vetoed ingress.
        if(id==PlayContainerPackets.CLICK_ID&&craftObserver!=null&&listensCrafts.getAsBoolean()
                &&station==null&&storage==null){
            var header=PlayContainerPackets.readHeader(body).header();
            if(header.slot()==0&&header.container()==(table==null?0:table.id)){
                if(craftClick!=null)throw new IllegalStateException("nested craft observation");
                int width=table==null?2:3;
                var batches=new ArrayList<CommittedCraft>();craftClick=batches;
                try{if(table==null)ingress.receive(id,body,output);else receiveTable(id,body,output);}
                finally{craftClick=null;}
                if(!batches.isEmpty())craftObserver.completed(header,width,List.copyOf(batches));
                return;
            }
        }
        if(tableOpen())receiveTable(id,body,output);
        else ingress.receive(id,body,output);
    }

    void receiveTable(int id, byte[] body, Consumer<byte[]> send) throws ProtocolException {
        check();
        if(station!=null) { receiveStation(id,body,send);return; }
        if(storage!=null) { receiveStorage(id,body,send);return; }
        if (table == null) throw new IllegalStateException("crafting table is absent");
        if (id == PlayContainerPackets.CLOSE_ID) {
            if (PlayContainerPackets.readClose(body) == table.id && !closeTable()) {
                send.accept(PlayCraftingTablePackets.open(table.id));
                table.withOutput(send, table.menu::sendAll);
            }
            return;
        }
        if (!table.valid.getAsBoolean()) { closeInvalidTable(send); return; }
        if(id==PlayContainerPackets.CLICK_ID&&table.grid[0]!=null&&
                table.grid[0].patch().stream().anyMatch(c->c.component()==Component.MAP_POST_PROCESSING)){
            var incoming=PlayContainerPackets.readHeader(body);var h=incoming.header();
            // A map ID is durably allocated while taking the result. The
            // existing throw/overflow path can fail after that allocation;
            // do not activate that path without its own transactional owner.
            if(h.slot()==0&&h.container()==table.id&&h.input()==PlayContainerPackets.Input.THROW){
                PlayContainerPackets.readPredictions(incoming.payload(),new PlayContainerPackets.Bounds(items.itemCount(),items.componentCount()));
                table.withOutput(send,table.menu::sendAll);return;
            }
        }
        table.withOutput(send, () -> table.binding.click(body));
    }

    void broadcastTable(Consumer<byte[]> send) throws ProtocolException {
        check();if(guestDeath!=null)return;
        if(station!=null) {
            if(!station.live()) { closeStationAndNotify(send);return; }
            station.withOutput(send,()->{station.menu.broadcast();station.sendData();});
            return;
        }
        if(storage!=null) {
            if(!storage.live()) { closeStorageAndNotify(send);return; }
            var window=storage;if(window.contents instanceof LocalStockMenu)settleLocalMenu(window,send);
            if(storage!=window)return;
            boolean still=storage.contents.stillSaved();
            if(!still)storage.contents.refresh();
            storage.withOutput(send,()->{if(!still||!storage.menu.broadcastIfStill())storage.menu.broadcast();});
            return;
        }
        if (table == null) return;
        if (!table.valid.getAsBoolean()) { closeInvalidTable(send); return; }
        table.withOutput(send, table.menu::broadcast);
    }

    /** Apply a guest's committed menu operation before another gesture reads the window. */
    private void settleLocalMenu(Storage window,Consumer<byte[]> send)throws ProtocolException{
        if(storage!=window||!(window.contents instanceof LocalStockMenu view))return;
        var change=view.takeChange();
        if(change!=null){
            if(change.close()){closeStorageAndNotify(send);return;}
            var before=view.snapshot();
            if(view.publish(change.slots())){
                window.forgetEditedPicks(before,change.slots());
                if(view.edited(change.title()))send.accept(view.open(window.id));
            }
            window.withOutput(send,window.menu::cancelledClick);
        }
        if(applyingLocalMenu||storage!=window||window.localAdmission==null)return;
        var replacement=view.replacement();if(replacement.isEmpty())return;
        var next=replacement.get();var admission=window.localAdmission;
        if(!openLocalMenu(next,admission.id(),admission.entry(),admission.valid(),send,admission.retirement()))next.rejected();
    }

    private void closeInvalidTable(Consumer<byte[]> send) throws ProtocolException {
        int id = table.id;
        if (closeTable()) send.accept(PlayContainerPackets.writeClientboundClose(id));
        else table.withOutput(send, table.menu::sendAll);
    }

    /** Plan every return against a detached inventory before releasing any grid stock. */
    private boolean closeTable() throws ProtocolException {
        var returning = new ArrayList<Stack>();
        if (cursor != null) returning.add(cursor);
        for (int n = 1; n <= 9; n++) if (table.grid[n] != null) returning.add(table.grid[n]);
        if(!returnStacks(returning))return false;
        cursor = null;
        menu.takeCraftingTableView(table.menu);
        table = null;
        return true;
    }

    private boolean closeStorage() throws ProtocolException {
        if(cursor!=null&&!returnStacks(List.of(cursor)))return false;
        cursor=null;var closing=storage;
        menu.takeSharedInventoryView(closing.menu,closing.contents.size());storage=null;
        closing.contents.closed(spectatorMode());return true;
    }
    /** Local virtual close returns only the player's cursor. It sends the exact inventory after
     * removing the window, then tells the old extension its committed top for the last time. */
    private boolean closeLocalStorage(Consumer<byte[]> send,boolean notify)throws ProtocolException{
        if(storage==null||!(storage.contents instanceof LocalStockMenu))throw new IllegalStateException("not a local menu");
        if(guestDeath!=null){guestDeath.retire(send,notify);return true;}
        if(cursor!=null&&!returnStacks(List.of(cursor)))return false;
        cursor=null;var closing=storage;menu.takeSharedInventoryView(closing.menu,closing.contents.size());storage=null;
        if(notify)send.accept(PlayContainerPackets.writeClientboundClose(closing.id));
        ingress.repair(send);((LocalStockMenu)closing.contents).closed(spectatorMode(),ready.getAsBoolean()&&closing.valid.getAsBoolean());return true;
    }
    private void closeStorageAndNotify(Consumer<byte[]> send)throws ProtocolException {
        if(storage.contents instanceof LocalStockMenu){if(!closeLocalStorage(send,true))storage.withOutput(send,storage.menu::sendAll);return;}
        int id=storage.id;if(closeStorage())send.accept(PlayContainerPackets.writeClientboundClose(id));
        else storage.withOutput(send,storage.menu::sendAll);
    }
    private void receiveStorage(int id,byte[] body,Consumer<byte[]> send)throws ProtocolException {
        if(id==PlayContainerPackets.CLOSE_ID) {
            if(PlayContainerPackets.readClose(body)==storage.id&&!(storage.contents instanceof LocalStockMenu?closeLocalStorage(send,false):closeStorage())) {
                send.accept(storage.contents.open(storage.id));
                storage.withOutput(send,storage.menu::sendAll);
            }
            return;
        }
        if(storage.contents instanceof LocalStockMenu){if(id==PlayContainerPackets.CLICK_ID)receiveInventory(id,body,send);return;}
        if(!storage.live()){closeStorageAndNotify(send);return;}
        if(!storage.contents.stillSaved())storage.contents.refresh();
        storage.withOutput(send,()->storage.binding.click(body));
        if(spectatorMode())return;
        try { storage.contents.save(); }
        catch(IOException failure){throw new UncheckedIOException(failure);}
    }

    /** A block container and the player's 36 shared slots. The final sentinel is the offhand. */
    private final class Storage implements InventoryMenu.World<Stack>,ContainerShiftTransfer.Slots<Stack> {
        final int id;
        final StockMenuContents contents;
        final BooleanSupplier valid;
        final InventoryMenu<Stack> menu;
        final PlayInventoryBinding<Stack> binding;
        Consumer<byte[]> output;LocalAdmission localAdmission;
        Storage(int id,StockMenuContents contents,BooleanSupplier valid) {
            this.id=id;this.contents=contents;this.valid=valid;
            menu=new InventoryMenu<>(this,contents instanceof LocalStockMenu?latestExternalState:0,id);
            binding=new PlayInventoryBinding<>(menu,new PlayContainerPackets.Bounds(items.itemCount(),items.componentCount()));
        }
        // Only this owner can see a draft. No physical item or toss is allocated before
        // the exact source edit is validated. A top slot can be thrown only from the
        // built-in memory owner, never an arbitrary SPI Store.
        Stack[] draft; Stack draftCursor;
        // A guest screen has stack-local selections. Identity marks are confined to the
        // speculative scratch, so a rejected gesture cannot mutate either physical owner.
        final Map<Integer,PlayerInventory.PickedStack<Stack>> topPicks=new HashMap<>();
        final IdentityHashMap<Stack,Integer> draftPicks=new IdentityHashMap<>();
        PlayerInventory.PickedStack<Stack> carriedPick;
        boolean guestBundles(){return contents instanceof LocalStockMenu top&&top.canDropTop();}
        int playerSlot(int n){return n==menuSize()?45:9+n-start();}
        int keptPick(PlayerInventory.PickedStack<Stack> receipt,Stack observed){
            return receipt!=null&&receipt.stack()==observed?receipt.index():-1;
        }
        int livePick(int n){
            return n<start()?keptPick(topPicks.get(n),slot(n)):inventory.bundlePick(playerSlot(n));
        }
        int pick(Stack s){return s==null?-1:draftPicks.getOrDefault(s,-1);}
        Stack markedCopy(Stack s,int pick){
            if(s==null||pick<0)return s;
            var distinct=new Stack(s.item(),s.count(),s.patch());draftPicks.put(distinct,pick);return distinct;
        }
        void forgetEditedPicks(List<Stack> before,List<Stack> after){
            if(!guestBundles())return;
            for(int n=0;n<start();n++)if(before.get(n)!=after.get(n))topPicks.remove(n);
        }
        final BundleContents.Interaction bundleInteraction=new BundleContents.Interaction(){
            @Override public int cursorSelection(){return pick(draftCursor);}
            @Override public int slotSelection(int n){return pick(slot(n));}
            @Override public void clearCursorSelection(){draftPicks.remove(draftCursor);}
            @Override public void clearSlotSelection(int n){draftPicks.remove(slot(n));}
            @Override public boolean slotContentsOpen(int n){return n>=start()||contents.takes(n)&&contents.puts(n,slot(n));}
            @Override public boolean cursorContentsMayEnter(int n){return n>=start()||contents.puts(n,null);}
        };
        Stack droppedStack;int droppedSlot;
        private boolean stageDrop(Stack stack,int slot){
            if(draft==null||droppedStack!=null||stack==null||!canThrow())return false;
            if(slot>=0&&slot<start()&&!(contents instanceof LocalStockMenu top&&top.canDropTop()))return false;
            droppedStack=stack;droppedSlot=slot;return true;
        }
        private boolean playerUntouched(Stack[] scratch,Stack carried){
            if(!Objects.equals(cursor,carried))return false;
            for(int i=start();i<scratch.length;i++){
                var prior=i==menuSize()?inventory.menuSlot(45):inventory.menuSlot(9+i-start());
                if(!Objects.equals(prior,scratch[i]))return false;
            }
            return true;
        }
        boolean accepts(PlayContainerPackets.Header h) {
            if(h.rawInput()!=h.input().ordinal()||h.container()!=id||h.state()!=menu.state()||h.slot()>=menuSize())return false;
            if(h.input()==PlayContainerPackets.Input.QUICK_CRAFT){
                int b=h.button(),phase=b&3;
                return b>=0&&b<=10&&phase!=3&&(phase==1?h.slot()>=0:h.slot()==InventoryMenu.OUTSIDE);
            }
            if(h.slot()<0)return h.input()==PlayContainerPackets.Input.PICKUP&&(h.slot()==InventoryMenu.OUTSIDE||h.slot()==-1)&&(h.button()==0||h.button()==1);
            return switch(h.input()){
                case PICKUP,QUICK_MOVE,PICKUP_ALL,THROW -> h.button()==0||h.button()==1;
                case SWAP -> h.button()>=0&&h.button()<9||h.button()==40;
                case CLONE -> h.button()==2;
                default -> false;
            };
        }
        void localClick(PlayContainerPackets.Header h,PlayContainerPackets.Predictions predictions,Consumer<byte[]> send)
                throws ProtocolException {
            var top=(LocalStockMenu)contents;
            if(!accepts(h)||!ready()||spectator()){withOutput(send,menu::cancelledClick);return;}
            if(!top.interactive()){
                // Native all-button views never move either the top or player slots. One valid
                // click can invoke the read-only observer, then the unchanged screen is corrected.
                var visible=new ArrayList<Stack>(menuSize());for(int i=0;i<menuSize();i++)visible.add(slot(i));
                top.clicked(visible,cursor,h);if(storage==this)withOutput(send,menu::cancelledClick);return;
            }
            var scratch=new Stack[menuSize()+1];
            boolean nativeBundles=guestBundles();
            for(int i=0;i<scratch.length;i++)scratch[i]=nativeBundles?markedCopy(slot(i),livePick(i)):slot(i);
            // All admitted actions address only visible slots. Queue outgoing deltas until commit.
            var packets=new ArrayList<byte[]>();Stack carried;Stack oldOffhand=scratch[menuSize()];
            boolean ok=false;Stack committedDrop=null;Stack proposedDrop;int proposedSlot;
            final var result=new InventoryMenu.Outcome[1];
            draft=scratch;draftCursor=nativeBundles?markedCopy(cursor,keptPick(carriedPick,cursor)):cursor;droppedStack=null;droppedSlot=-1;
            var picks=new int[scratch.length];java.util.Arrays.fill(picks,-1);int nextCursorPick=-1;
            boolean exactPrediction=nativeBundles&&!predictions.slots().isEmpty();
            try{
                withOutput(packets::add,()->result[0]=menu.click(h,predictions));
                carried=draftCursor;proposedDrop=droppedStack;proposedSlot=droppedSlot;
                if(nativeBundles){
                    for(int i=0;i<scratch.length;i++)picks[i]=pick(scratch[i]);
                    nextCursorPick=pick(carried);
                }
            }finally{draft=null;draftCursor=null;droppedStack=null;droppedSlot=-1;draftPicks.clear();}
            // An exact predicted same-state edit must account for every changed visible slot,
            // while the offhand packet remains authoritative. A missing/wrong hash is not a receipt.
            if(exactPrediction){
                for(int i=0;i<menuSize();i++)if(!Objects.equals(slot(i),scratch[i])&&
                        !Objects.equals(predictions.slots().get((short)i),scratch[i]==null?PlayContainerPackets.HashedStack.EMPTY:hashVisible(scratch[i])))exactPrediction=false;
                if(!Objects.equals(predictions.carried(),carried==null?PlayContainerPackets.HashedStack.EMPTY:hashVisible(carried)))exactPrediction=false;
            }
            // Native allow_menu_throws runs on the real still-unmodified inventory and menu.
            // Never expose the simulated slots to the callback. Guest edit/close effects are
            // settled first; any change to the exact menu/player receipt discards this gesture.
            if(result[0]==InventoryMenu.Outcome.CLICKED&&live()){
                var nextTop=java.util.Arrays.asList(scratch).subList(0,start());
                if(proposedDrop!=null){
                    Stack thrown=proposedDrop;boolean fromTop=proposedSlot>=0&&proposedSlot<start();
                    if(top.canDropTop()&&stockMenuDropGate!=null&&listensForStockMenuDrop.getAsBoolean()){
                        var priorTop=top.snapshot();long revision=top.revision();int state=menu.state();
                        var priorCursor=cursor;int priorSelected=selected;long hand=inventory.watchHand(selected);var priorMode=mode.get();
                        var priorSlots=new ArrayList<PlayerInventory.PickedStack<Stack>>(PlayerInventory.MENU_SLOTS);
                        for(int n=0;n<PlayerInventory.MENU_SLOTS;n++)priorSlots.add(inventory.pickedStack(n));
                        PreparedCohortService.StockMenuDropDecision decision;
                        try{decision=stockMenuDropGate.offer(proposedDrop);}catch(IOException failure){throw new UncheckedIOException(failure);}
                        if(storage==this&&top.synchronous())settleLocalMenu(this,send);
                        if(storage!=this)return; // actual close already returned cursor and repaired the peer
                        if(!live()){closeStorageAndNotify(send);return;}
                        boolean unchanged=top.snapshot()==priorTop&&top.revision()==revision&&menu.state()==state
                                &&Objects.equals(cursor,priorCursor)&&selected==priorSelected&&inventory.handEpoch()==hand&&mode.get()==priorMode;
                        for(int n=0;unchanged&&n<PlayerInventory.MENU_SLOTS;n++)unchanged=priorSlots.get(n).equals(inventory.pickedStack(n));
                        if(!unchanged||decision.cancelled()) {withOutput(send,menu::cancelledClick);return;}
                        thrown=decision.stack();
                        if(thrown==null||StockItemData.encodingError(thrown)!=null){withOutput(send,menu::cancelledClick);return;}
                        try{if(!calcite.game.StockVirtualMenuStack.valid(thrown)){withOutput(send,menu::cancelledClick);return;}}
                        catch(ProtocolException unsupported){withOutput(send,menu::cancelledClick);return;}
                    }
                    var preparedTop=fromTop&&playerUntouched(scratch,carried)?top.prepareTopDrop(proposedSlot,proposedDrop,nextTop):null;
                    // The source remains the original simulated withdrawal, even when the native
                    // item_drop handler explicitly supplies a different valid stock item effect.
                    if(fromTop?preparedTop!=null:top.snapshot().equals(nextTop)){
                        var transfer=transfers==null?null:transfers.get();
                        if(transfer!=null){var physical=transfer.preparePlayerMenuDrop(thrown,
                                fromTop||!Objects.equals(thrown,proposedDrop)?null:StockPlayInventoryOwner.this);
                            ok=physical.isPresent()&&physical.get().commit(preparedTop,proposedDrop);if(ok)committedDrop=thrown;}
                    }
                }else ok=top.publish(nextTop);
            }
            if(!ok){if(storage==this)withOutput(send,menu::cancelledClick);return;}
            if(nativeBundles){
                for(int i=0;i<start();i++){
                    if(picks[i]<0)topPicks.remove(i);
                    else topPicks.put(i,new PlayerInventory.PickedStack<>(top.slot(i),picks[i]));
                }
                for(int i=start();i<scratch.length;i++){
                    int n=playerSlot(i);
                    if(!Objects.equals(slot(i),scratch[i]))setSlot(i,scratch[i]);
                    if(inventory.bundlePick(n)!=picks[i])inventory.pickBundleItem(n,picks[i]);
                }
            }else for(int i=start();i<scratch.length;i++)if(!Objects.equals(slot(i),scratch[i]))setSlot(i,scratch[i]);
            cursor=carried;carriedPick=nextCursorPick<0?null:new PlayerInventory.PickedStack<>(cursor,nextCursorPick);
            if(committedDrop!=null)countDrop(committedDrop);
            if(!Objects.equals(oldOffhand,scratch[menuSize()])){
                StockPlayInventoryOwner.this.menu.equipmentSent(45,scratch[menuSize()]);
                packets.add(calcite.wire.PlayStockInventoryReturns.equipment(40,scratch[menuSize()]));
            }
            // A correctly predicted edit can suppress every slot packet. Still advance the
            // revision to reject a repeated click on the old screen rather than withdrawing twice.
            if(menu.state()==h.state()&&!exactPrediction)withOutput(packets::add,menu::sendAll);
            packets.forEach(send);
            top.clicked(java.util.Arrays.asList(scratch).subList(0,menuSize()),cursor,h);
        }
        boolean live(){return contents.sameOwner()&&valid.getAsBoolean();}
        @FunctionalInterface interface Operation { void run()throws ProtocolException; }
        void withOutput(Consumer<byte[]> sink,Operation operation)throws ProtocolException {
            if(output!=null)throw new IllegalStateException("nested storage output");
            output=Objects.requireNonNull(sink);
            try{operation.run();}finally{output=null;}
        }
        int start(){return contents.size();}
        @Override public int menuSize(){return start()+36;}
        @Override public boolean playerInventoryListener(int n){
            return !(contents instanceof LocalStockMenu)&&n>=start()&&n<start()+36;
        }
        @Override public void inventoryChanged(int n,Stack stack){inventoryReceipt(stack,output);}
        @Override public void finishClick(PlayContainerPackets.Header header,InventoryMenu.ActionOutcome outcome){
            if(inventoryReceiptsStarted&&!(contents instanceof LocalStockMenu)&&outcome==InventoryMenu.ActionOutcome.DONE)
                try{contents.save();}catch(IOException failure){throw new UncheckedIOException(failure);}
        }
        @Override public boolean resultSlot(int n){return false;}
        @Override public boolean ready(){return ready.getAsBoolean()&&live();}
        @Override public boolean spectator(){return spectatorMode();}
        @Override public boolean infiniteMaterials(){return creativeMode();}
        @Override public void acted(){}
        @Override public Stack slot(int n) {
            if(draft!=null&&n>=0&&n<draft.length)return draft[n];
            return n>=0&&n<start()?contents.slot(n):n>=start()&&n<start()+36?inventory.menuSlot(9+n-start()):
                    n==start()+36?inventory.menuSlot(45):null;
        }
        @Override public Stack get(int n){return slot(n);}
        @Override public void setSlot(int n,Stack s) {
            if(draft!=null){draft[n]=s;return;}
            if(n>=0&&n<start())contents.set(n,s);
            else if(n>=start()&&n<start()+36)inventory.setMenuSlot(9+n-start(),s);
            else if(n==start()+36)inventory.setMenuSlot(45,s);
        }
        @Override public void setByPlayer(int n,Stack s){setSlot(n,s);}
        @Override public void replace(int n,Stack s){setSlot(n,s);}
        @Override public void changed(int n){}
        @Override public Stack carried(){return draft!=null?draftCursor:cursor;}
        @Override public void setCarried(Stack s){if(draft!=null)draftCursor=s;else cursor=s;}
        @Override public Stack withCount(Stack s,int count){return count==s.count()?s:new Stack(s.item(),count,s.patch());}
        @Override public int count(Stack s){return s.count();}
        @Override public boolean sameStack(Stack a,Stack b){return sameMenuStack(a,b);}
        @Override public boolean sameComponents(Stack a,Stack b){return sameMenuComponents(a,b);}
        @Override public boolean sameItem(Stack a,Stack b){return a.item()==b.item();}
        @Override public boolean stackable(Stack s){return menuStackable(s);}
        @Override public boolean quickMoveStackable(Stack s){return menuStackable(s);}
        @Override public boolean mayPickup(int n){return n>=0&&n<=start()+36&&(n>=start()||contents.takes(n));}
        @Override public boolean mayPlace(int n,Stack s){
            return n>=0&&n<=start()+36&&(n>=start()||contents.puts(n,s));
        }
        @Override public boolean ordinaryPickup(int n){return n>=0&&n<=start()+36;}
        @Override public boolean occupiedPutOnly(int n){
            return guestBundles()&&n>=0&&n<start()&&!contents.takes(n)&&contents.puts(n,slot(n));
        }
        @Override public boolean mayQuickCraft(int n,Stack s){return n<menuSize()&&mayPlace(n,s);}
        @Override public int itemMaximum(Stack s){
            return items.effective(s,Component.MAX_STACK_SIZE) instanceof NumberValue n?n.value():1;
        }
        @Override public int slotMaximum(int n,Stack s){return itemMaximum(s);}
        @Override public int maximum(int n,Stack s){return contents instanceof LocalStockMenu&&n<start()&&!contents.puts(n,s)?0:itemMaximum(s);}
        @Override public PlayContainerPackets.HashedStack hashVisible(Stack s){
            try{return StockItemData.hashVisiblePlay(s);}catch(ProtocolException failure){throw new UncheckedIOException(failure);}
        }
        // Native fits_stack_save short-circuits on the already admitted stock
        // registry. Whether a remainder can really be thrown is decided by
        // the later owner-specific reservation, never by this shape check.
        @Override public boolean fitsSwapDisplaced(Stack displaced){return true;}
        @Override public boolean fitsItemEntity(Stack s){return canThrow();}
        @Override public boolean commitCursorThrow(Stack s){return draft!=null?stageDrop(s,-1):throwCursor(s);}
        @Override public boolean commitSlotThrow(int n,Stack before,Stack taken,Stack rest){
            if(draft==null)return throwSlot(this,n,before,taken,rest);
            if(n<0||n>=menuSize()||!mayPickup(n)||!Objects.equals(slot(n),before)||!stageDrop(taken,n))return false;
            removeForPickupAll(n,before,taken,rest);taken(n,taken);return true;
        }
        @Override public void cursorThrown(Stack s){if(draft==null)countDrop(s);}
        @Override public void sendFull(int state,List<Stack> slots,Stack carried){
            externalStateSent(state);
            output.accept(encode(()->PlayContainerPackets.writeContent(
                    new PlayContainerPackets.ContentUpdate<>(id,state,slots,carried),items.stockMapCodec())));
        }
        @Override public void sendSlot(int state,int n,Stack s){
            externalStateSent(state);
            output.accept(encode(()->PlayContainerPackets.writeSlot(
                    new PlayContainerPackets.SlotUpdate<>(id,state,(short)n,s),items.stockMapCodec())));
        }
        @Override public void sendCursor(Stack s){output.accept(encode(()->PlayContainerPackets.writeCursor(s,items.stockMapCodec())));}
        @Override public InventoryMenu.ActionOutcome pickupOverride(int n,boolean primary){
            return draft!=null&&guestBundles()?bundles.pickup(this,bundleInteraction,n,primary):null;
        }
        @Override public InventoryMenu.ActionOutcome overrideClick(PlayContainerPackets.Header h){
            if(contents instanceof LocalStockMenu&&h.input()==PlayContainerPackets.Input.THROW){
                int slot=h.slot();if(slot>=0&&slot<menuSize()&&carried()==null){
                    var here=slot(slot);if(here!=null&&mayPickup(slot)&&fitsItemEntity(here)){
                        int n=h.button()==0?1:here.count();var taken=withCount(here,n);var remainder=here.count()==n?null:withCount(here,here.count()-n);
                        commitSlotThrow(slot,here,taken,remainder);
                    }
                }
                return InventoryMenu.ActionOutcome.DONE;
            }
            if(contents instanceof LocalStockMenu&&h.input()==PlayContainerPackets.Input.CLONE){
                var here=slot(h.slot());
                if(infiniteMaterials()&&carried()==null&&mayPickup(h.slot())&&here!=null)
                    setCarried(withCount(here,itemMaximum(here)));
                return InventoryMenu.ActionOutcome.DONE;
            }
            if(h.input()==PlayContainerPackets.Input.QUICK_MOVE)
                return ContainerShiftTransfer.execute(this,start(),h.slot(),h.button());
            if(h.input()==PlayContainerPackets.Input.SWAP) {
                int b=h.button();
                if(h.slot()<0)return InventoryMenu.ActionOutcome.THREW;
                if(b!=40&&(b<0||b>8))return InventoryMenu.ActionOutcome.DONE;
                return HotbarSwap.executeFrom(this,h.slot(),b==40?start()+36:start()+27+b);
            }
            return null;
        }
    }

    /** The table uses its own grid and maps its last 36 slots onto the live player inventory. */
    private final class Table implements InventoryMenu.World<Stack> {
        final int id;
        final BooleanSupplier valid;
        final Stack[] grid = new Stack[10];
        final InventoryMenu<Stack> menu;
        final PlayInventoryBinding<Stack> binding;
        Consumer<byte[]> output;
        StockLockedMapDelivery.ExplorerTarget pendingCraftTarget;
        Table(int id, BooleanSupplier valid) {
            this.id = id; this.valid = Objects.requireNonNull(valid);
            menu = new InventoryMenu<>(this, 0, id);
            menu.installCrafting(StockPlayerRecipes.stacks(recipe -> true, catalog,
                    StockPlayInventoryOwner.this::recipeReceipt, StockPlayInventoryOwner.this::specialRecipeReceipt,
                    mapScaling == null ? ignored -> null : mapScaling,
                    key->craftUsability.test(key),this::processResult), recipes, PlayerCrafting.Layout.TABLE);
            binding = new PlayInventoryBinding<>(menu, new PlayContainerPackets.Bounds(items.itemCount(), items.componentCount()));
        }
        @FunctionalInterface interface Operation { void run() throws ProtocolException; }
        void withOutput(Consumer<byte[]> sink, Operation operation) throws ProtocolException {
            if (output != null) throw new IllegalStateException("nested crafting table output");
            output = Objects.requireNonNull(sink);
            try { operation.run(); } finally { output = null; }
        }
        @Override public boolean ready() { return StockPlayInventoryOwner.this.ready.getAsBoolean() && valid.getAsBoolean(); }
        @Override public boolean spectator(){return spectatorMode();}
        @Override public boolean infiniteMaterials(){return creativeMode();}
        @Override public void acted() {}
        private Stack processResult(Stack preview){
            pendingCraftTarget=null;
            if(mapScaling==null)return preview;
            var source=StockLockedMapDelivery.explorerTarget(grid[5]);
            var requested=StockLockedMapDelivery.explorerTarget(preview);
            var result=mapScaling.process(preview);
            var made=StockLockedMapDelivery.explorerTarget(result);
            if(source!=null&&source.equals(requested)&&savedExplorerTarget(source)&&made!=null
                    &&made.item()==source.item()&&made.id()!=source.id()&&made.target().equals(source.target()))pendingCraftTarget=made;
            return result;
        }
        @Override public void crafted(Stack result,int counted) {
            var made=pendingCraftTarget;pendingCraftTarget=null;
            if(made!=null&&made.equals(StockLockedMapDelivery.explorerTarget(result))
                    &&(made.equals(StockLockedMapDelivery.explorerTarget(cursor))||
                      StockLockedMapDelivery.savedExplorerTargets(inventory,selected).contains(made)))
                savedExplorerTargets.add(made);
            countCraft(result,counted);
        }
        @Override public boolean watchesCommittedCrafts(){return craftClick!=null;}
        @Override public void committedCraft(PlayerCrafting.Recipe<Stack> recipe,String special,List<Stack> grid,Stack shown){
            rememberCraft(recipe,special,grid,shown);
        }
        @Override public int craftingSelectedHotbar() { return selected; }
        @Override public Stack craftingTableOffhand() { return inventory.menuSlot(45); }
        @Override public void setCraftingTableOffhand(Stack stack) { inventory.setMenuSlot(45,stack); }
        @Override public boolean playerInventoryListener(int n){return n>=10&&n<46;}
        @Override public void inventoryChanged(int n,Stack stack){inventoryReceipt(stack,output);}
        @Override public Stack slot(int n) { return n >= 0 && n <= 9 ? grid[n] : n >= 10 && n < 46 ? inventory.menuSlot(n - 1) : n==46 ? inventory.menuSlot(45) : null; }
        @Override public void setSlot(int n, Stack stack) {
            if (n >= 0 && n <= 9) grid[n] = stack;
            else if (n >= 10 && n < 46) inventory.setMenuSlot(n - 1, stack);
            else if (n==46) inventory.setMenuSlot(45,stack);
        }
        @Override public Stack carried() { return cursor; }
        @Override public void setCarried(Stack stack) { cursor = stack; }
        @Override public Stack withCount(Stack stack, int count) { return new Stack(stack.item(), count, stack.patch()); }
        @Override public int count(Stack stack) { return stack.count(); }
        @Override public boolean sameStack(Stack a, Stack b) { return sameMenuStack(a,b); }
        @Override public boolean sameComponents(Stack a, Stack b) { return sameMenuComponents(a,b); }
        @Override public boolean sameItem(Stack a, Stack b) { return a.item() == b.item(); }
        @Override public boolean mayPickup(int n) { return n >= 0 && n < 46; }
        @Override public boolean mayPlace(int n, Stack stack) { return n >= 1 && n < 46; }
        @Override public boolean ordinaryPickup(int n) { return n >= 1 && n <= 46; }
        @Override public boolean mayQuickCraft(int n, Stack stack) { return n<46 && mayPlace(n, stack); }
        @Override public InventoryMenu.ActionOutcome swapOverflow(int target,int from,Stack source,Stack displaced,int capacity) {
            return StockPlayInventoryOwner.this.swapOverflow(this,target,target<10?-1:target-1,
                    from==46?45:from-1,source,displaced,capacity);
        }
        // Native fits_stack_save short-circuits on the already admitted stock
        // registry. Whether a remainder can really be thrown is decided by
        // the later owner-specific reservation, never by this shape check.
        @Override public boolean fitsSwapDisplaced(Stack displaced){return true;}
        @Override public boolean fitsItemEntity(Stack stack) { return canThrow(); }
        @Override public boolean commitCursorThrow(Stack stack) { return throwCursor(stack); }
        @Override public boolean commitCraftingThrow(Stack stack) { return throwCursor(stack); }
        @Override public boolean commitCraftingOverflow(List<Stack> stacks) { return StockPlayInventoryOwner.this.commitCraftingOverflow(stacks); }
        @Override public void craftingThrown(Stack stack) { countDrop(stack); }
        @Override public void cursorThrown(Stack stack) { countDrop(stack); }
        @Override public boolean commitSlotThrow(int slot,Stack before,Stack taken,Stack remainder) {
            return throwSlot(this,slot,before,taken,remainder);
        }
        @Override public int itemMaximum(Stack stack) {
            return items.effective(stack, Component.MAX_STACK_SIZE) instanceof NumberValue n ? n.value() : 1;
        }
        @Override public int slotMaximum(int n, Stack stack) { return itemMaximum(stack); }
        @Override public boolean quickMoveStackable(Stack stack) { return menuStackable(stack); }
        @Override public PlayContainerPackets.HashedStack hashVisible(Stack stack) {
            try {
                if(stack!=null&&sameMenuStack(grid[0],stack)&&stack.patch().stream().anyMatch(c->c.component()==Component.MAP_POST_PROCESSING))
                    return StockItemData.hashVisibleMapResult(stack);
                return StockItemData.hashVisiblePlay(stack);
            } catch (ProtocolException failure) { throw new UncheckedIOException(failure); }
        }
        @Override public void sendFull(int state, List<Stack> slots, Stack carried) {
            externalStateSent(state);
            output.accept(encode(() -> PlayContainerPackets.writeResultContent(
                    new PlayContainerPackets.ContentUpdate<>(id, state, slots, carried), items.stockMapCodec(),items.stockMapResultCodec())));
        }
        @Override public void sendSlot(int state, int n, Stack stack) {
            externalStateSent(state);
            output.accept(encode(() -> PlayContainerPackets.writeSlot(
                    new PlayContainerPackets.SlotUpdate<>(id, state, (short)n, stack), n==0?items.stockMapResultCodec():items.stockMapCodec())));
        }
        @Override public void sendCursor(Stack stack) {
            output.accept(encode(() -> PlayContainerPackets.writeCursor(stack, items.stockMapCodec())));
        }
        private int moveTableStock(Stack stack,int left,int start,int end) {
            int maximum = itemMaximum(stack);
            if (quickMoveStackable(stack)) {
                for (int n=start;n<end&&left>0;n++) {
                    Stack current=slot(n);
                    if (current==null||!sameComponents(current,stack)) continue;
                    int moved=Math.min(left,maximum-current.count());
                    if (moved<=0) continue;
                    Stack grown=withCount(current,current.count()+moved);
                    if (n<10) grid[n]=grown;
                    else inventory.changeMenuSlot(n-1,grown);
                    left-=moved;
                }
            }
            if (left>0) for (int n=start;n<end;n++) {
                if (slot(n)!=null||!mayPlace(n,stack)) continue;
                int moved=Math.min(left,maximum);
                setSlot(n,withCount(stack,moved));
                left-=moved;
                break;
            }
            return left;
        }

        @Override public InventoryMenu.ActionOutcome overrideClick(PlayContainerPackets.Header h) {
            int source = h.slot();
            if (h.input() == PlayContainerPackets.Input.QUICK_MOVE) {
                if (source < 1 || source >= 46 || (h.button() != 0 && h.button() != 1)) return InventoryMenu.ActionOutcome.DONE;
                Stack stack = slot(source);
                if (stack == null) return InventoryMenu.ActionOutcome.DONE;
                int left = stack.count();
                while (left > 0) {
                    int before = left;
                    if (source < 10) left = moveTableStock(stack,left,10,46);
                    else {
                        left = moveTableStock(stack,left,1,10);
                        if (left == before) left = source < 37 ? moveTableStock(stack,left,37,46)
                                : moveTableStock(stack,left,10,37);
                    }
                    if (left == before) break;
                }
                if (left == 0) setSlot(source,null);
                else if (left != stack.count()) {
                    Stack remainder=withCount(stack,left);
                    if (source<10) grid[source]=remainder;
                    else inventory.changeMenuSlot(source-1,remainder);
                }
                return InventoryMenu.ActionOutcome.DONE;
            }
            if (h.input() == PlayContainerPackets.Input.SWAP) {
                if(source<0||source>=46)return InventoryMenu.ActionOutcome.UNSUPPORTED;
                int button=h.button();
                if(button!=40&&(button<0||button>8))return InventoryMenu.ActionOutcome.DONE;
                return HotbarSwap.executeFrom(this,source,button==40?46:37+button);
            }
            return null;
        }
    }

    private final class MenuWorld implements CreativeInventory.World<Stack> {
        private final Consumer<byte[]> output;
        MenuWorld(Consumer<byte[]> output) { this.output = output; }
        @Override public boolean ready() { return ready.getAsBoolean(); }
        @Override public boolean spectator(){return spectatorMode();}
        @Override public boolean infiniteMaterials(){return creativeMode();}
        @Override public int selectedHotbar(){return selected;}
        @Override public boolean creativeItemEnabled(Stack stack){return true;}
        @Override public void refreshVirtualMenu(){menu.sendAll();}
        @Override public void flushCreativeEffects(){}
        @Override public void queueCreativeDrop(Stack stack){
            var transfer=transfers==null?null:transfers.get();
            if(transfer!=null)transfer.prepareMenuDrops(List.of(stack)).ifPresent(LiveItemEntities.BlockDrops::commit);
        }
        @Override public void acted() {}
        @Override public void crafted(Stack result,int counted) { countCraft(result,counted); }
        @Override public boolean watchesCommittedCrafts(){return craftClick!=null;}
        @Override public void committedCraft(PlayerCrafting.Recipe<Stack> recipe,String special,List<Stack> grid,Stack shown){
            rememberCraft(recipe,special,grid,shown);
        }
        @Override public int craftingSelectedHotbar() { return selected; }
        @Override public void inventoryChanged(int n,Stack stack){
            if(inventoryReceiptsStarted)inventoryReceipt(stack,ingress::emitAdvancement);
        }
        @Override public Stack slot(int n) { return inventory.menuSlot(n); }
        @Override public Stack carried() { return cursor; }
        @Override public void setSlot(int n, Stack stack) { inventory.setMenuSlot(n, stack); }
        @Override public InventoryMenu.ActionOutcome swapOverflow(int target,int from,Stack source,Stack displaced,int capacity) {
            return StockPlayInventoryOwner.this.swapOverflow(this,target,target>=9?target:-1,
                    from,source,displaced,capacity);
        }
        @Override public void setCarried(Stack stack) { cursor = stack; }
        @Override public Stack withCount(Stack stack, int count) { return new Stack(stack.item(), count, stack.patch()); }
        @Override public int count(Stack stack) { return stack.count(); }
        @Override public boolean sameStack(Stack a, Stack b) { return sameMenuStack(a,b); }
        @Override public boolean sameComponents(Stack a, Stack b) { return sameMenuComponents(a,b); }
        @Override public boolean sameItem(Stack a, Stack b) { return a.item() == b.item(); }
        @Override public boolean mayPickup(int n) {
            return n >= 0 && n <= 45 && (StockEquipmentSlots.armorSlot(n) == null || !StockEquipmentSlots.bindingCurse(slot(n)));
        }
        @Override public boolean mayPlace(int n, Stack stack) {
            var armor = StockEquipmentSlots.armorSlot(n);
            return armor != null ? StockEquipmentSlots.preferred(stack) == armor : n >= 1 && n <= 4 || n >= 9 && n <= 45;
        }
        @Override public int itemMaximum(Stack stack) {
            return items.effective(stack, Component.MAX_STACK_SIZE) instanceof NumberValue n ? n.value() : 1;
        }
        @Override public int slotMaximum(int n, Stack stack) { return StockEquipmentSlots.armorSlot(n) != null ? 1 : itemMaximum(stack); }
        @Override public boolean quickMoveStackable(Stack stack) { return menuStackable(stack); }
        @Override public PlayerInventory.Equipment quickMoveEquipment(Stack stack) { return StockEquipmentSlots.preferred(stack); }
        // Native fits_stack_save short-circuits on the already admitted stock
        // registry. Whether a remainder can really be thrown is decided by
        // the later owner-specific reservation, never by this shape check.
        @Override public boolean fitsSwapDisplaced(Stack displaced){return true;}
        @Override public boolean fitsItemEntity(Stack stack) { return canThrow(); }
        @Override public boolean commitCursorThrow(Stack stack) { return throwCursor(stack); }
        @Override public boolean commitCraftingThrow(Stack stack) { return throwCursor(stack); }
        @Override public boolean commitCraftingOverflow(List<Stack> stacks) { return StockPlayInventoryOwner.this.commitCraftingOverflow(stacks); }
        @Override public void craftingThrown(Stack stack) { countDrop(stack); }
        @Override public void cursorThrown(Stack stack) { countDrop(stack); }
        @Override public boolean commitSlotThrow(int slot,Stack before,Stack taken,Stack remainder) {
            return throwSlot(this,slot,before,taken,remainder);
        }
        @Override public PlayContainerPackets.HashedStack hashVisible(Stack stack) {
            try { return StockItemData.hashVisiblePlay(stack); } catch (ProtocolException failure) { throw new UncheckedIOException(failure); }
        }
        @Override public void sendFull(int state, List<Stack> slots, Stack carried) {
            output.accept(encode(() -> PlayContainerPackets.writeContent(
                    new PlayContainerPackets.ContentUpdate<>(0, state, slots, carried), items.stockMapCodec())));
        }
        @Override public void sendSlot(int state, int n, Stack stack) {
            output.accept(encode(() -> PlayContainerPackets.writeSlot(
                    new PlayContainerPackets.SlotUpdate<>(0, state, (short)n, stack), items.stockMapCodec())));
        }
        @Override public void sendCursor(Stack stack) {
            output.accept(encode(() -> PlayContainerPackets.writeCursor(stack, items.stockMapCodec())));
        }
        @Override public boolean ordinaryPickup(int n) { return n >= 1 && n <= 45; }
        @Override public void closeInventory() {
            try {
                if (!returnTransient()) throw new IllegalStateException("inventory has no room for transient stock");
            } catch (ProtocolException failure) { throw new UncheckedIOException(failure); }
        }
    }
}
