package calcite.runtime;

import calcite.game.InventoryMenu;
import calcite.game.ItemCooldowns;
import calcite.game.PlayerCrafting;
import calcite.game.PlayerInventory;
import calcite.game.PlayerItemUse;
import calcite.game.PlayInventoryBinding;
import calcite.game.StockConsumables;
import calcite.wire.PlayContainerPackets;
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
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** One admitted player's container-zero inventory and its persisted ordinary stock. */
public final class StockPlayInventoryOwner {
    private final Thread owner = Thread.currentThread();
    private final PlayerInventory<Stack> inventory;
    private final ScalarItemStacks items = ScalarItemStacks.builtin();
    private final ItemCooldowns cooldowns = new ItemCooldowns();
    private final BooleanSupplier ready;
    private final PlayInventoryIngress ingress;
    private final InventoryMenu<Stack> menu;
    private final List<PlayerCrafting.Recipe<Stack>> recipes;
    private final StockCraftingRecipes catalog;
    private Table table;
    private int nextContainer;
    private Stack cursor;
    private int selected;
    private PlayerStatistics statistics;
    private Consumer<CraftReceipt> craftReceipts;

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
    private boolean throwCursor(Stack stack){return transfers!=null&&transfers.get()!=null&&transfers.get().cursor(stack);}
    private boolean throwSlot(InventoryMenu.World<Stack> menu,int slot,Stack before,Stack taken,Stack remainder){
        var transfer=transfers==null?null:transfers.get();
        if(transfer==null||!transfer.slot(menu,slot,before,taken,remainder))return false;
        countDrop(taken);
        return true;
    }
    boolean dropHeld(boolean all){
        check();Stack before=held();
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
        if (selected < 0 || selected >= PlayerInventory.HOTBAR_SLOTS)
            throw new ProtocolException("invalid saved hotbar selection");
        this.inventory = StockPlayerSlots.restore(saved == null ? new calcite.wire.NbtCodec.CompoundTag(Map.of()) : saved);
        this.selected = selected;
        inventory.watchHand(selected);
        this.ready = Objects.requireNonNull(ready);
        this.catalog = catalog;
        this.recipes = catalog == null ? StockPlayerRecipes.recipes() : catalog.recipes();
        // Reject a stack that cannot be sent by the admitted stock codec before joining Play.
        for (var slot : inventory.snapshot(selected).items()) StockItemData.toSavedPlay(slot.stack());
        var menus = new ArrayList<InventoryMenu<Stack>>(1);
        ingress = new PlayInventoryIngress(sink -> {
            var world = new MenuWorld(sink);
            var built = new InventoryMenu<>(world, 1);
            built.installCrafting(StockPlayerRecipes.stacks(recipe -> true, catalog,
                    StockPlayInventoryOwner.this::recipeReceipt, StockPlayInventoryOwner.this::specialRecipeReceipt), recipes);
            built.seedInitialContent();
            menus.add(built);
            return built;
        }, new PlayContainerPackets.Bounds(items.itemCount(), items.componentCount()));
        menu = menus.getFirst();
    }
    PlayInventoryIngress ingress() { check(); return ingress; }
    public int selected() { check(); return selected; }
    public PlayerInventory<Stack> inventory() { check(); return inventory; }
    public Stack held() { check(); return inventory.selected(selected); }
    ItemCooldowns cooldowns() { check(); return cooldowns; }
    boolean cooling(Stack stack) {
        check();
        return stack!=null&&cooldowns.isOnCooldown(cooldownGroup(stack,StockConsumables.cooldown(stack)));
    }
    void startUseCooldown(Stack original,Consumer<byte[]> output) {
        check();
        var cooldown=StockConsumables.cooldown(original);
        if(cooldown==null)return;
        String group=cooldownGroup(original,cooldown);
        int ticks=ItemCooldowns.fromSeconds(cooldown.seconds());
        var packet=encode(()->PlayItemUsePackets.writeCooldown(group,ticks));
        cooldowns.add(group,ticks);
        output.accept(packet);
    }
    private static String cooldownGroup(Stack stack,PlayerItemUse.Cooldown cooldown) {
        return cooldown!=null&&cooldown.group()!=null?cooldown.group():StockItemData.name(stack.item());
    }
    /** A detached command insertion plan. Overflow must be reserved before commit. */
    final class GivePlan {
        private final Stack[] before, after;
        private final Stack offhandBefore, offhandAfter;
        private final List<Stack> overflow;
        private boolean used;
        GivePlan(Stack[] before,Stack[] after,Stack offhandBefore,Stack offhandAfter,List<Stack> overflow) {
            this.before=before;this.after=after;this.offhandBefore=offhandBefore;this.offhandAfter=offhandAfter;
            this.overflow=List.copyOf(overflow);
        }
        List<Stack> overflow(){return overflow;}
        void commit() {
            check();
            if(used||!Objects.equals(inventory.worn(PlayerInventory.Equipment.OFFHAND),offhandBefore))
                throw new IllegalStateException("give inventory changed");
            for(int n=0;n<before.length;n++)if(!Objects.equals(inventory.slot(n,selected),before[n]))
                throw new IllegalStateException("give inventory changed");
            used=true;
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

    void broadcastCommandInventory(Consumer<byte[]> output)throws ProtocolException {
        check();
        if(table!=null)broadcastTable(output);else ingress.broadcast(output);
    }
    /** Apply mending to equipped damaged stacks, returning the XP left to award. */
    int repairExperience(int amount) {
        check();
        int remaining=amount;
        var slots=List.of(PlayerInventory.Equipment.MAINHAND,PlayerInventory.Equipment.OFFHAND,
                PlayerInventory.Equipment.FEET,PlayerInventory.Equipment.LEGS,
                PlayerInventory.Equipment.CHEST,PlayerInventory.Equipment.HEAD);
        while(remaining>0){
            var picks=new ArrayList<PlayerInventory.Equipment>();
            for(var slot:slots){
                Stack s=slot==PlayerInventory.Equipment.MAINHAND?held():inventory.worn(slot);
                if(s!=null&&StockEnchantments.level(s,"minecraft:mending")>0&&
                        items.effective(s,Component.DAMAGE) instanceof NumberValue n&&n.value()>0)picks.add(slot);
            }
            if(picks.isEmpty())break;
            var slot=picks.get(java.util.concurrent.ThreadLocalRandom.current().nextInt(picks.size()));
            Stack s=slot==PlayerInventory.Equipment.MAINHAND?held():inventory.worn(slot);
            int damage=((NumberValue)items.effective(s,Component.DAMAGE)).value();
            int repaired=(int)Math.min(damage,2L*remaining);
            var patch=new java.util.LinkedHashMap<Component,ScalarItemStacks.Change>();
            for(var change:s.patch())patch.put(change.component(),change);
            patch.put(Component.DAMAGE,new ScalarItemStacks.Change(Component.DAMAGE,new NumberValue(damage-repaired)));
            var next=new Stack(s.item(),s.count(),List.copyOf(patch.values()));
            if(slot==PlayerInventory.Equipment.MAINHAND)inventory.setMenuSlot(36+selected,next);
            else inventory.setWorn(slot,next);
            remaining-=(int)((long)repaired*remaining/(2L*remaining));
        }
        return remaining;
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
    private static final List<PlayerInventory.Equipment> ARMOR = List.of(PlayerInventory.Equipment.HEAD,
            PlayerInventory.Equipment.CHEST, PlayerInventory.Equipment.LEGS, PlayerInventory.Equipment.FEET);

    boolean plainArmor() {
        check();
        for (var slot : ARMOR) if (StockEquipmentSlots.enchanted(inventory.worn(slot))) return false;
        return true;
    }

    /** Wear is applied before reading armor attributes, including when a piece breaks. */
    float armorDamage(float damage, boolean commit) {
        check();
        var worn = new java.util.EnumMap<PlayerInventory.Equipment, Stack>(PlayerInventory.Equipment.class);
        worn.putAll(equipment());
        int wear = Math.max(1, (int)(damage / 4));
        for (var slot : ARMOR) {
            Stack stack = worn.get(slot);
            if (stack == null || items.effective(stack, Component.UNBREAKABLE) != null
                    || !(items.effective(stack, Component.MAX_DAMAGE) instanceof NumberValue max)) continue;
            int old = items.effective(stack, Component.DAMAGE) instanceof NumberValue n ? n.value() : 0;
            long next = (long)old + wear;
            Stack changed = null;
            if (next < max.value()) {
                var patch = new java.util.LinkedHashMap<Component, ScalarItemStacks.Change>();
                for (var change : stack.patch()) patch.put(change.component(), change);
                patch.put(Component.DAMAGE, new ScalarItemStacks.Change(Component.DAMAGE, new NumberValue((int)next)));
                changed = new Stack(stack.item(), stack.count(), List.copyOf(patch.values()));
                worn.put(slot, changed);
            } else worn.remove(slot);
            if (commit) inventory.setWorn(slot, changed);
        }
        float armor = (float)Math.floor(Math.clamp(StockEquipmentSlots.attribute(worn, "minecraft:armor", 0), 0, 30));
        float toughness = (float)Math.clamp(StockEquipmentSlots.attribute(worn, "minecraft:armor_toughness", 0), 0, 20);
        return calcite.game.CombatRules.afterArmor(damage, armor, toughness);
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
        check();
        int selectedBefore=selected,slot=hand==1?45:36+selectedBefore;
        if(observed==null||!Objects.equals(inventory.menuSlot(slot),observed)
                ||observed.item()!=StockItemData.id("minecraft:bucket"))return null;
        var milk=new Stack(StockItemData.id("minecraft:milk_bucket"),1,List.of());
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
                ||!(items.effective(observed,Component.MAX_DAMAGE) instanceof NumberValue max)||max.value()<=0)return false;
        amount=StockEnchantments.wear(observed,amount);
        if(amount==0)return false;
        int old=items.effective(observed,Component.DAMAGE) instanceof NumberValue n?n.value():0;
        long next=(long)old+amount;
        var patch=new java.util.LinkedHashMap<Component,ScalarItemStacks.Change>();
        for(var change:observed.patch())patch.put(change.component(),change);
        patch.put(Component.DAMAGE,new ScalarItemStacks.Change(Component.DAMAGE,new NumberValue((int)Math.min(next,max.value()))));
        if(next>=max.value()){
            inventory.setMenuSlot(slot,observed.count()==1?null:
                    new Stack(observed.item(),observed.count()-1,List.copyOf(patch.values())));
            if(countBreak&&statistics!=null)statistics.award("minecraft:broken",StockItemData.name(observed.item()),1);
        }else inventory.changeMenuSlot(slot,new Stack(observed.item(),observed.count(),List.copyOf(patch.values())));
        return true;
    }
    /** Detached death plan. Crafting results are derived and never counted as stock. */
    final class DeathPlan {
        private final PlayerInventory.Saved<Stack> before;
        private final List<Stack> cursorAndGrid, drops;
        private final List<PlayerInventory.Slotted<Stack>> retained;
        private final boolean keep;
        private final Table oldTable;
        private boolean committed,progressCompleted;
        DeathPlan(boolean keep)throws ProtocolException {
            this.keep=keep;before=inventory.snapshot(selected);oldTable=table;
            var transientStock=new ArrayList<Stack>();
            if(cursor!=null)transientStock.add(cursor);
            if(table==null){for(int i=1;i<=4;i++)if(inventory.menuSlot(i)!=null)transientStock.add(inventory.menuSlot(i));}
            else {for(int i=1;i<=9;i++)if(table.grid[i]!=null)transientStock.add(table.grid[i]);}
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
        }
        List<Stack> drops(){return drops;}
        void commit(Consumer<byte[]> send){
            check();if(committed||table!=oldTable||!before.equals(inventory.snapshot(selected)))
                throw new IllegalStateException("death inventory changed");
            committed=true;
            for(int n=0;n<PlayerInventory.SLOTS;n++)inventory.setSlot(n,selected,null);
            for(var slot:retained)inventory.setSlot(slot.slot(),selected,slot.stack());
            if(!keep)for(var slot:PlayerInventory.Equipment.values())inventory.setWorn(slot,null);
            for(int n=0;n<=4;n++)inventory.setMenuSlot(n,null);
            if(table!=null){send.accept(PlayContainerPackets.writeClientboundClose(table.id));table=null;}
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
        if (close.failure().isPresent() || (close.reason() != BoundedPlayTranscript.CloseReason.PEER_EOF
                && close.reason() != BoundedPlayTranscript.CloseReason.OWNER_SHUTDOWN)) {
            lease.drainedSelectedStock(source, close, inventory, cursor, selected);
            return;
        }
        if (table != null && !closeTable()) throw new IOException("inventory has no room for the crafting table grid");
        if (!returnTransient()) throw new IOException("inventory close cannot return all cursor and crafting stock");
        lease.drainedSelectedStock(source, close, inventory, cursor, selected);
    }
    void drained(calcite.world.SavedWorldStart.PlayerSession lease,calcite.wire.LoginConfigurationSession.Result source,
                 BoundedPlayTranscript.CloseInfo close,StockPlayVitals vitals)throws IOException {
        check();
        if (table != null && !closeTable()) throw new IOException("inventory has no room for the crafting table grid");
        if(!returnTransient())throw new IOException("inventory close cannot return all cursor and crafting stock");
        lease.drainedLiveStock(source,close,inventory,cursor,selected,vitals);
    }
    private boolean returnTransient() throws ProtocolException {
        var saved=inventory.snapshot(selected);
        var copy=PlayerInventory.restore(saved.items(),saved.equipment());
        var transientStacks = new ArrayList<Stack>();
        if (cursor != null) transientStacks.add(cursor);
        for (int n = 1; n <= 4; n++) if (inventory.menuSlot(n) != null) transientStacks.add(inventory.menuSlot(n));
        for (var stack : transientStacks) {
            var plan = StockCursorReturn.planMenuClose(copy,selected,stack);
            if (plan.isEmpty() || !plan.orElseThrow().apply(copy, selected, stack)) return false;
        }
        commitReturnedInventory(copy);
        for (int n = 0; n <= 4; n++) inventory.setMenuSlot(n, null);
        cursor = null;
        return true;
    }
    private void commitReturnedInventory(PlayerInventory<Stack> copy) {
        for (int n=0;n<PlayerInventory.SLOTS;n++) {
            Stack updated=copy.slot(n,selected);
            if (!Objects.equals(inventory.slot(n,selected),updated)) inventory.setSlot(n,selected,updated);
        }
        Stack offhand=copy.menuSlot(45);
        if (!Objects.equals(inventory.menuSlot(45),offhand)) inventory.setMenuSlot(45,offhand);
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
        if (table != null || cursor != null || !ready.getAsBoolean() || !valid.getAsBoolean()) return false;
        for (int n = 0; n <= 4; n++) if (inventory.menuSlot(n) != null) return false;
        nextContainer = nextContainer % 100 + 1;
        table = new Table(nextContainer, valid);
        send.accept(PlayCraftingTablePackets.open(nextContainer));
        table.withOutput(send, table.menu::initialize);
        return true;
    }
    boolean tableOpen() { check(); return table != null; }

    void receiveTable(int id, byte[] body, Consumer<byte[]> send) throws ProtocolException {
        check();
        if (table == null) throw new IllegalStateException("crafting table is absent");
        if (id == PlayContainerPackets.CLOSE_ID) {
            if (PlayContainerPackets.readClose(body) == table.id && !closeTable()) {
                send.accept(PlayCraftingTablePackets.open(table.id));
                table.withOutput(send, table.menu::sendAll);
            }
            return;
        }
        if (!table.valid.getAsBoolean()) { closeInvalidTable(send); return; }
        table.withOutput(send, () -> table.binding.click(body));
    }

    void broadcastTable(Consumer<byte[]> send) throws ProtocolException {
        check();
        if (table == null) return;
        if (!table.valid.getAsBoolean()) { closeInvalidTable(send); return; }
        table.withOutput(send, table.menu::broadcast);
    }

    private void closeInvalidTable(Consumer<byte[]> send) throws ProtocolException {
        int id = table.id;
        if (closeTable()) send.accept(PlayContainerPackets.writeClientboundClose(id));
        else table.withOutput(send, table.menu::sendAll);
    }

    /** Plan every return against a detached inventory before releasing any grid stock. */
    private boolean closeTable() throws ProtocolException {
        var saved=inventory.snapshot(selected);
        var copy=PlayerInventory.restore(saved.items(),saved.equipment());
        var returning = new ArrayList<Stack>();
        if (cursor != null) returning.add(cursor);
        for (int n = 1; n <= 9; n++) if (table.grid[n] != null) returning.add(table.grid[n]);
        for (Stack stack : returning) {
            var plan = StockCursorReturn.planMenuClose(copy,selected,stack);
            if (plan.isEmpty() || !plan.orElseThrow().apply(copy, selected, stack)) return false;
        }
        commitReturnedInventory(copy);
        cursor = null;
        menu.takeCraftingTableView(table.menu);
        table = null;
        return true;
    }

    /** The table uses its own grid and maps its last 36 slots onto the live player inventory. */
    private final class Table implements InventoryMenu.World<Stack> {
        final int id;
        final BooleanSupplier valid;
        final Stack[] grid = new Stack[10];
        final InventoryMenu<Stack> menu;
        final PlayInventoryBinding<Stack> binding;
        Consumer<byte[]> output;
        Table(int id, BooleanSupplier valid) {
            this.id = id; this.valid = Objects.requireNonNull(valid);
            menu = new InventoryMenu<>(this, 0, id);
            menu.installCrafting(StockPlayerRecipes.stacks(recipe -> true, catalog,
                    StockPlayInventoryOwner.this::recipeReceipt, StockPlayInventoryOwner.this::specialRecipeReceipt), recipes, PlayerCrafting.Layout.TABLE);
            binding = new PlayInventoryBinding<>(menu, new PlayContainerPackets.Bounds(items.itemCount(), items.componentCount()));
        }
        @FunctionalInterface interface Operation { void run() throws ProtocolException; }
        void withOutput(Consumer<byte[]> sink, Operation operation) throws ProtocolException {
            if (output != null) throw new IllegalStateException("nested crafting table output");
            output = Objects.requireNonNull(sink);
            try { operation.run(); } finally { output = null; }
        }
        @Override public boolean ready() { return StockPlayInventoryOwner.this.ready.getAsBoolean() && valid.getAsBoolean(); }
        @Override public void acted() {}
        @Override public void crafted(Stack result,int counted) { countCraft(result,counted); }
        @Override public int craftingSelectedHotbar() { return selected; }
        @Override public Stack craftingTableOffhand() { return inventory.menuSlot(45); }
        @Override public void setCraftingTableOffhand(Stack stack) { inventory.setMenuSlot(45,stack); }
        @Override public Stack slot(int n) { return n >= 0 && n <= 9 ? grid[n] : n >= 10 && n < 46 ? inventory.menuSlot(n - 1) : null; }
        @Override public void setSlot(int n, Stack stack) {
            if (n >= 0 && n <= 9) grid[n] = stack;
            else if (n >= 10 && n < 46) inventory.setMenuSlot(n - 1, stack);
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
        @Override public boolean ordinaryPickup(int n) { return n >= 1 && n < 46; }
        @Override public boolean mayQuickCraft(int n, Stack stack) { return mayPlace(n, stack); }
        @Override public boolean fitsItemEntity(Stack stack) { return canThrow(); }
        @Override public boolean commitCursorThrow(Stack stack) { return throwCursor(stack); }
        @Override public boolean commitCraftingThrow(Stack stack) { return throwCursor(stack); }
        @Override public void craftingThrown(Stack stack) { countDrop(stack); }
        @Override public void cursorThrown(Stack stack) { countDrop(stack); }
        @Override public boolean commitSlotThrow(int slot,Stack before,Stack taken,Stack remainder) {
            return throwSlot(this,slot,before,taken,remainder);
        }
        @Override public int itemMaximum(Stack stack) {
            return items.effective(stack, Component.MAX_STACK_SIZE) instanceof NumberValue n ? n.value() : 1;
        }
        @Override public int slotMaximum(int n, Stack stack) { return itemMaximum(stack); }
        @Override public PlayContainerPackets.HashedStack hashVisible(Stack stack) {
            try { return StockItemData.hashVisiblePlay(stack); } catch (ProtocolException failure) { throw new UncheckedIOException(failure); }
        }
        @Override public void sendFull(int state, List<Stack> slots, Stack carried) {
            output.accept(encode(() -> PlayContainerPackets.writeContent(
                    new PlayContainerPackets.ContentUpdate<>(id, state, slots, carried), items.stockMapCodec())));
        }
        @Override public void sendSlot(int state, int n, Stack stack) {
            output.accept(encode(() -> PlayContainerPackets.writeSlot(
                    new PlayContainerPackets.SlotUpdate<>(id, state, (short)n, stack), items.stockMapCodec())));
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
                if (source < 1 || source >= 46) return InventoryMenu.ActionOutcome.UNSUPPORTED;
                if (h.button() == 40) {
                    // The offhand belongs to the player, not the crafting table's 46-slot view.
                    Stack clicked = slot(source), offhand = inventory.menuSlot(45);
                    if (clicked != null || offhand != null) {
                        inventory.setMenuSlot(45, clicked);
                        setSlot(source, offhand);
                    }
                    return InventoryMenu.ActionOutcome.DONE;
                }
                if (h.button() < 0 || h.button() > 8) return InventoryMenu.ActionOutcome.UNSUPPORTED;
                int target = 37 + h.button();
                Stack a = slot(source), b = slot(target);
                setSlot(source, b); setSlot(target, a);
                return InventoryMenu.ActionOutcome.DONE;
            }
            return null;
        }
    }

    private final class MenuWorld implements InventoryMenu.World<Stack> {
        private final Consumer<byte[]> output;
        MenuWorld(Consumer<byte[]> output) { this.output = output; }
        @Override public boolean ready() { return ready.getAsBoolean(); }
        @Override public void acted() {}
        @Override public void crafted(Stack result,int counted) { countCraft(result,counted); }
        @Override public int craftingSelectedHotbar() { return selected; }
        @Override public Stack slot(int n) { return inventory.menuSlot(n); }
        @Override public Stack carried() { return cursor; }
        @Override public void setSlot(int n, Stack stack) { inventory.setMenuSlot(n, stack); }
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
        @Override public PlayerInventory.Equipment quickMoveEquipment(Stack stack) { return StockEquipmentSlots.preferred(stack); }
        @Override public boolean fitsItemEntity(Stack stack) { return canThrow(); }
        @Override public boolean commitCursorThrow(Stack stack) { return throwCursor(stack); }
        @Override public boolean commitCraftingThrow(Stack stack) { return throwCursor(stack); }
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
