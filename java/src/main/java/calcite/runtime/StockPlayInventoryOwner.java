package calcite.runtime;

import calcite.game.InventoryMenu;
import calcite.game.PlayerCrafting;
import calcite.game.PlayerInventory;
import calcite.game.PlayInventoryBinding;
import calcite.wire.PlayContainerPackets;
import calcite.wire.PlayCraftingTablePackets;
import calcite.wire.PlayHeldInputPackets;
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
    private final BooleanSupplier ready;
    private final PlayInventoryIngress ingress;
    private final InventoryMenu<Stack> menu;
    private final List<PlayerCrafting.Recipe<Stack>> recipes;
    private final StockCraftingRecipes catalog;
    private Table table;
    private int nextContainer;
    private Stack cursor;
    private int selected;
    private java.util.function.Supplier<LiveItemTransfers> transfers;
    void withItemTransfers(java.util.function.Supplier<LiveItemTransfers> transfers){
        check();this.transfers=Objects.requireNonNull(transfers);
    }
    private boolean canThrow(){return transfers!=null&&transfers.get()!=null;}
    private boolean throwCursor(Stack stack){return transfers!=null&&transfers.get()!=null&&transfers.get().cursor(stack);}
    private boolean throwSlot(InventoryMenu.World<Stack> menu,int slot,Stack before,Stack taken,Stack remainder){
        return transfers!=null&&transfers.get()!=null&&transfers.get().slot(menu,slot,before,taken,remainder);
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
        this.ready = Objects.requireNonNull(ready);
        this.catalog = catalog;
        this.recipes = catalog == null ? StockPlayerRecipes.recipes() : catalog.recipes();
        // Reject a stack that cannot be sent by the admitted stock codec before joining Play.
        for (var slot : inventory.snapshot(selected).items()) StockItemData.toSavedPlay(slot.stack());
        var menus = new ArrayList<InventoryMenu<Stack>>(1);
        ingress = new PlayInventoryIngress(sink -> {
            var world = new MenuWorld(sink);
            var built = new InventoryMenu<>(world, 1);
            built.installCrafting(StockPlayerRecipes.stacks(recipe -> true, catalog), recipes);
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
    /** Wear the observed tool after a successful ordinary break. */
    void wearHeld(Stack observed,int amount) {
        check();
        if(observed==null||amount<=0||!Objects.equals(held(),observed)
                ||items.effective(observed,Component.UNBREAKABLE)!=null
                ||!(items.effective(observed,Component.MAX_DAMAGE) instanceof NumberValue max))return;
        amount=StockEnchantments.wear(observed,amount);
        if(amount==0)return;
        int old=items.effective(observed,Component.DAMAGE) instanceof NumberValue n?n.value():0;
        long next=(long)old+amount;
        if(next>=max.value()){inventory.setMenuSlot(36+selected,null);return;}
        var patch=new java.util.LinkedHashMap<Component,ScalarItemStacks.Change>();
        for(var change:observed.patch())patch.put(change.component(),change);
        patch.put(Component.DAMAGE,new ScalarItemStacks.Change(Component.DAMAGE,new NumberValue((int)next)));
        inventory.changeMenuSlot(36+selected,new Stack(observed.item(),observed.count(),List.copyOf(patch.values())));
    }
    /** Detached death plan. Crafting results are derived and never counted as stock. */
    final class DeathPlan {
        private final PlayerInventory.Saved<Stack> before;
        private final List<Stack> cursorAndGrid, drops;
        private final List<PlayerInventory.Slotted<Stack>> retained;
        private final boolean keep;
        private final Table oldTable;
        private boolean committed;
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
            if(table!=null){send.accept(PlayContainerPackets.writeClose(table.id));table=null;}
            cursor=null;send.accept(contentPacket());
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
    /** The client predicts a valid hotbar selection. Invalid slots leave the owner untouched. */
    void select(byte[] body, calcite.game.AuthoritativeMovement.Snapshot motion) throws ProtocolException {
        check();
        if (!(PlayHeldInputPackets.read(body) instanceof PlayHeldInputPackets.Carried carried))
            throw new ProtocolException("expected a carried item selection");
        if (motion.loaded() && !motion.awaitingTeleport() && carried.slot() >= 0 && carried.slot() < PlayerInventory.HOTBAR_SLOTS) {
            selected = carried.slot();
            inventory.watchHand(selected);
        }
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
        var copy = PlayerInventory.restore(inventory.snapshot(selected).items(), Map.<PlayerInventory.Equipment,Stack>of());
        var transientStacks = new ArrayList<Stack>();
        if (cursor != null) transientStacks.add(cursor);
        for (int n = 1; n <= 4; n++) if (inventory.menuSlot(n) != null) transientStacks.add(inventory.menuSlot(n));
        for (var stack : transientStacks) {
            var plan = StockCursorReturn.plan(copy, selected, stack);
            if (plan.isEmpty() || !plan.orElseThrow().apply(copy, selected, stack)) return false;
        }
        for (int n = 0; n < PlayerInventory.SLOTS; n++)
            inventory.setSlot(n, selected, copy.slot(n, selected));
        for (int n = 0; n <= 4; n++) inventory.setMenuSlot(n, null);
        cursor = null;
        return true;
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
        table.withOutput(send, table.menu::sendAll);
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
        if (closeTable()) send.accept(PlayContainerPackets.writeClose(id));
        else table.withOutput(send, table.menu::sendAll);
    }

    /** Plan every return against a detached inventory before releasing any grid stock. */
    private boolean closeTable() throws ProtocolException {
        var copy = PlayerInventory.restore(inventory.snapshot(selected).items(), Map.<PlayerInventory.Equipment,Stack>of());
        var returning = new ArrayList<Stack>();
        if (cursor != null) returning.add(cursor);
        for (int n = 1; n <= 9; n++) if (table.grid[n] != null) returning.add(table.grid[n]);
        for (Stack stack : returning) {
            var plan = StockCursorReturn.plan(copy, selected, stack);
            if (plan.isEmpty() || !plan.orElseThrow().apply(copy, selected, stack)) return false;
        }
        for (int n = 0; n < PlayerInventory.SLOTS; n++) inventory.setSlot(n, selected, copy.slot(n, selected));
        cursor = null;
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
            menu = new InventoryMenu<>(this, 1, id);
            menu.installCrafting(StockPlayerRecipes.stacks(recipe -> true, catalog), recipes, PlayerCrafting.Layout.TABLE);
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
        @Override public Stack slot(int n) { return n >= 0 && n <= 9 ? grid[n] : n >= 10 && n < 46 ? inventory.menuSlot(n - 1) : null; }
        @Override public void setSlot(int n, Stack stack) {
            if (n >= 0 && n <= 9) grid[n] = stack;
            else if (n >= 10 && n < 46) inventory.setMenuSlot(n - 1, stack);
        }
        @Override public Stack carried() { return cursor; }
        @Override public void setCarried(Stack stack) { cursor = stack; }
        @Override public Stack withCount(Stack stack, int count) { return new Stack(stack.item(), count, stack.patch()); }
        @Override public int count(Stack stack) { return stack.count(); }
        @Override public boolean sameStack(Stack a, Stack b) { return Objects.equals(a, b); }
        @Override public boolean sameComponents(Stack a, Stack b) {
            return a != null && b != null && a.item() == b.item() && a.patch().equals(b.patch());
        }
        @Override public boolean mayPickup(int n) { return n >= 0 && n < 46; }
        @Override public boolean mayPlace(int n, Stack stack) { return n >= 1 && n < 46; }
        @Override public boolean ordinaryPickup(int n) { return n >= 1 && n < 46; }
        @Override public boolean mayQuickCraft(int n, Stack stack) { return mayPlace(n, stack); }
        @Override public boolean fitsItemEntity(Stack stack) { return canThrow(); }
        @Override public boolean commitCursorThrow(Stack stack) { return throwCursor(stack); }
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
        @Override public InventoryMenu.ActionOutcome overrideClick(PlayContainerPackets.Header h) {
            int source = h.slot();
            if (h.input() == PlayContainerPackets.Input.QUICK_MOVE) {
                if (source < 1 || source >= 46 || (h.button() != 0 && h.button() != 1)) return InventoryMenu.ActionOutcome.DONE;
                Stack stack = slot(source);
                if (stack == null) return InventoryMenu.ActionOutcome.DONE;
                int start = source < 10 ? 10 : source < 37 ? 37 : 10;
                int end = source < 10 ? 46 : source < 37 ? 46 : 37;
                int left = stack.count();
                for (int pass = 0; pass < 2; pass++) for (int n = start; n < end && left > 0; n++) {
                    Stack current = slot(n);
                    if (pass == 0 && (current == null || !sameComponents(current, stack))) continue;
                    if (pass == 1 && current != null) continue;
                    int present = current == null ? 0 : current.count();
                    int moved = Math.min(left, Math.max(0, itemMaximum(stack) - present));
                    if (moved > 0) { setSlot(n, withCount(current == null ? stack : current, present + moved)); left -= moved; }
                }
                setSlot(source, left == 0 ? null : withCount(stack, left));
                return InventoryMenu.ActionOutcome.DONE;
            }
            if (h.input() == PlayContainerPackets.Input.SWAP) {
                if (source < 1 || source >= 46 || h.button() < 0 || h.button() > 8) return InventoryMenu.ActionOutcome.UNSUPPORTED;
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
        @Override public Stack slot(int n) { return inventory.menuSlot(n); }
        @Override public Stack carried() { return cursor; }
        @Override public void setSlot(int n, Stack stack) { inventory.setMenuSlot(n, stack); }
        @Override public void setCarried(Stack stack) { cursor = stack; }
        @Override public Stack withCount(Stack stack, int count) { return new Stack(stack.item(), count, stack.patch()); }
        @Override public int count(Stack stack) { return stack.count(); }
        @Override public boolean sameStack(Stack a, Stack b) { return Objects.equals(a, b); }
        @Override public boolean sameComponents(Stack a, Stack b) {
            return a != null && b != null && a.item() == b.item() && a.patch().equals(b.patch());
        }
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
        @Override public InventoryMenu.ActionOutcome specialClick(PlayContainerPackets.Header header) {
            int n = header.slot();
            if (header.input() == PlayContainerPackets.Input.QUICK_MOVE && StockEquipmentSlots.armorSlot(n) != null) {
                if (!mayPickup(n) || (header.button() != 0 && header.button() != 1)) return InventoryMenu.ActionOutcome.DONE;
                Stack stack = slot(n);
                if (stack == null) return InventoryMenu.ActionOutcome.DONE;
                int left = stack.count();
                for (int pass = 0; pass < 2; pass++) for (int target = 9; target <= 44 && left > 0; target++) {
                    Stack current = slot(target);
                    if (pass == 0 && (current == null || !sameComponents(current, stack))) continue;
                    if (pass == 1 && current != null) continue;
                    int present = current == null ? 0 : current.count();
                    int moved = Math.min(left, Math.max(0, itemMaximum(stack) - present));
                    if (moved > 0) { setSlot(target, withCount(current == null ? stack : current, present + moved)); left -= moved; }
                }
                setSlot(n, left == 0 ? null : withCount(stack, left));
                return InventoryMenu.ActionOutcome.DONE;
            }
            if (header.input() != PlayContainerPackets.Input.QUICK_MOVE || n < 1 || n > 4)
                return InventoryMenu.ActionOutcome.UNSUPPORTED;
            Stack stack = slot(n);
            if (stack == null) return InventoryMenu.ActionOutcome.DONE;
            // Plan against detached ordinary slots so a full inventory cannot lose the grid stack.
            try {
                var copy = PlayerInventory.restore(inventory.snapshot(selected).items(), Map.<PlayerInventory.Equipment,Stack>of());
                var plan = StockCursorReturn.plan(copy, selected, stack);
                if (plan.isPresent() && plan.orElseThrow().apply(copy, selected, stack)) {
                    for (int i = 0; i < PlayerInventory.SLOTS; i++) inventory.setSlot(i, selected, copy.slot(i, selected));
                    setSlot(n, null);
                }
            } catch (ProtocolException failure) { throw new UncheckedIOException(failure); }
            return InventoryMenu.ActionOutcome.DONE;
        }
    }
}
