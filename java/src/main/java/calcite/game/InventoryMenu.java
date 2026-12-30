package calcite.game;

import calcite.wire.PlayContainerPackets.HashedStack;
import calcite.wire.PlayContainerPackets.Header;
import calcite.wire.PlayContainerPackets.Input;
import calcite.wire.PlayContainerPackets.Predictions;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.Stack;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/** Player inventory menu (container zero): authoritative ordinary pickup/quick-craft and remote prediction reconciliation. */
public final class InventoryMenu<S> {
    public static final int OUTSIDE = -999;
    private static final int SIZE = PlayerInventory.MENU_SLOTS;

    public enum Outcome { UNREADY, IGNORED, DELEGATED, CANCELLED, CORRECTED, CLICKED, THREW, UNSUPPORTED }
    public enum ActionOutcome { DONE, THREW, UNSUPPORTED }
    public record Open(int id, boolean virtual) {}

    /** Immutable stack snapshots; null is empty. The owner supplies registry and special-slot rules. */
    public interface World<S> {
        default int menuSize() { return PlayerInventory.MENU_SLOTS; }
        default boolean resultSlot(int n) { return n == 0; }
        boolean ready();
        void acted();
        S slot(int n);
        S carried();
        void setSlot(int n, S stack);
        void setCarried(S stack);
        S withCount(S nonemptyStack, int count);
        int count(S nonemptyStack);
        boolean sameStack(S a, S b);
        boolean sameComponents(S a, S b);
        /** Stock owners compare item IDs; generic fixtures can use the conservative component check. */
        default boolean sameItem(S a, S b) { return sameComponents(a, b); }
        boolean mayPickup(int n);
        boolean mayPlace(int n, S stack);
        int itemMaximum(S stack);
        int slotMaximum(int n, S stack);
        /** Trusted registry computes the hash of the exact client-visible stack representation. */
        HashedStack hashVisible(S nonemptyStack);
        void sendFull(int state, List<S> slots, S cursor);
        void sendSlot(int state, int n, S stack);
        void sendCursor(S cursor);

        default int airNetworkId() { return 0; }
        default Open open() { return null; }
        default boolean spectator() { return false; }
        default float health() { return 20; }
        default boolean listensForClick() { return false; }
        default boolean inventoryClickCancelled(Header h, List<S> contents) { return false; }
        default void resetQuickCraft() {}
        default boolean quickCraftInProgress() { return false; }
        default void handMoving() {}
        default void markCarried() {}
        default boolean ordinaryPickup(int n) { return n >= 9; }
        /** Unlike ordinary vanilla slots, a plugin's put-only slot may accept
         * additional matching stock without permitting withdrawal. */
        default boolean occupiedPutOnly(int n){return false;}
        /** Exclude result, bundle-sensitive, or other slots whose swap requires an owner action. */
        default boolean ordinarySwapSlot(int n) { return ordinaryPickup(n); }
        /** Raw inventory write without the clicked slot's set-by-player equipment callback. */
        default void putSwapSource(int n, S stack) { setSlot(n, stack); }
        /** Swap into a limited slot and return the displaced stack to inventory or the world. */
        /** Native checks the displaced stack's entity-save depth before any
         * occupied overflow. This is a shape check, distinct from having a
         * current physical throw destination. */
        default boolean fitsSwapDisplaced(S displaced){return fitsItemEntity(displaced);}
        default ActionOutcome swapOverflow(int target, int from, S source, S displaced, int capacity) {
            return ActionOutcome.UNSUPPORTED;
        }
        /** Resolve the current Equippable preference from the registry; non-equipment uses MAINHAND. */
        default PlayerInventory.Equipment quickMoveEquipment(S stack) { return PlayerInventory.Equipment.MAINHAND; }
        /** Match item.isStackable, including the registry's damage/unbreakable component rules. */
        default boolean quickMoveStackable(S stack) { return itemMaximum(stack) > 1; }
        /** A special slot/owner may restrict otherwise matching stacks; the result slot is always excluded. */
        default boolean mayCollectIntoCursor(int n, S cursor, S donor) { return true; }
        /** Full removal is a player slot clear; a partial split must not synthesize an equipment change. */
        default void removeForPickupAll(int n, S before, S removed, S remainder) {
            if (remainder == null) setSlot(n, null);
            else putSwapSource(n, remainder);
        }
        default boolean infiniteMaterials() { return false; }
        /** Reject nonordinary slots unless the owner supplies their live placement and mutation rules. */
        default boolean mayQuickCraft(int n, S stack) { return ordinaryPickup(n); }
        default boolean fitsItemEntity(S stack) { return true; }
        default void throwFromCursor(S stack) {}
        /** Optional authoritative handoff; rejection keeps the entire cursor stack. */
        default boolean commitCursorThrow(S stack) {
            throwFromCursor(stack); // Preserve the legacy owner callback when no scoped sink is used.
            return true;
        }
        /** Queues the predicted, player-thrown stack with its owner; does not synthesize a cursor move. */
        default void throwFromSlot(int slot, S stack) { throwFromCursor(stack); }
        /**
         * Commit a slot throw and its source removal together. Owners with physical entities may
         * refuse the handoff before the slot changes.
         */
        default boolean commitSlotThrow(int slot, S before, S taken, S remainder) {
            removeForPickupAll(slot, before, taken, remainder);
            taken(slot, taken);
            throwFromSlot(slot, taken);
            return true;
        }
        /** Reserve a physical craft-result throw without mutating the crafting grid. */
        default boolean commitCraftingThrow(S stack) { return false; }
        /** Reserve and publish crafting overflow together before the grid is consumed. */
        default boolean commitCraftingOverflow(List<S> stacks) { return stacks.isEmpty(); }
        /** The craft-result throw and its grid mutation both committed. */
        default void craftingThrown(S stack) {}
        /** The physical throw and its cursor removal both committed. */
        default void cursorThrown(S stack) {}
        default void taken(int n, S stack) {}
        /** ResultSlot's item count, only after the complete craft has committed. */
        default void crafted(S result,int counted) {}
        /** Optional read-only receipt from the real crafting result owner. */
        default boolean watchesCommittedCrafts(){return false;}
        default void committedCraft(PlayerCrafting.Recipe<S> recipe,String special,List<S> grid,S shown){}
        default int craftingSelectedHotbar() { return -1; }
        default S craftingTableOffhand() { return null; }
        default void setCraftingTableOffhand(S stack) {}
        default void changed(int n) {}
        /** Called before processing predictions, including for action paths that threw. */
        default void finishClick(Header h, ActionOutcome outcome) {}
        default void suppressClickError(Header h, Predictions known) {}
        /** Only slots belonging to the player's real inventory, rather than
         * an external station or its private crafting/recipe grid. */
        default boolean playerInventoryListener(int n){return n>=5;}
        default void inventoryChanged(int n, S stack) {}
        default ActionOutcome specialClick(Header h) { return ActionOutcome.UNSUPPORTED; }
        /** Optional container-specific handling before the stock player-slot actions. */
        default ActionOutcome overrideClick(Header h) { return null; }
        /** Optional item behavior override. Null continues with ordinary pickup. */
        default ActionOutcome pickupOverride(int slot, boolean primary) { return null; }
        default void otherContainer(Header h, Predictions p) {}
        default void broadcastOpenContainer() {}
        default void closeInventory() {}
        default void closeOpenContainer() {}
    }

    private record Remote<S>(S sent, HashedStack hash) {
        static <S> Remote<S> sent(S value) { return new Remote<>(value, null); }
        static <S> Remote<S> hashed(HashedStack value) { return new Remote<>(null, Objects.requireNonNull(value)); }
    }

    private final World<S> world;
    private final int container;
    private final int size;
    @FunctionalInterface private interface PickupOverride {
        ActionOutcome apply(int slot, boolean primary);
    }
    private final PickupOverride pickupOverride;
    private final List<Remote<S>> remote;
    private final List<S> last;
    private final QuickCraft<S> quickCraft = new QuickCraft<>();
    private PlayerCrafting<S> crafting;
    private Remote<S> remoteCursor;
    private int state;
    private boolean suppressed, synced;

    public InventoryMenu(World<S> world, int initialState) {
        this(world, initialState, 0, null);
    }
    public InventoryMenu(World<S> world, int initialState, int container) { this(world, initialState, container, null); }

    private InventoryMenu(World<S> world, int initialState, int container, PickupOverride pickupOverride) {
        this.world = Objects.requireNonNull(world);
        this.size = world.menuSize();
        if (size < 1 || size > 128) throw new IllegalArgumentException("invalid menu size");
        remote = new ArrayList<>(Collections.nCopies(size, null));
        last = new ArrayList<>(Collections.nCopies(size, null));
        if (container < 0 || container > 100) throw new IllegalArgumentException("invalid container id");
        this.container = container;
        this.pickupOverride = pickupOverride;
        if ((initialState & 32767) != initialState) throw new IllegalArgumentException("state must be 15 bits");
        state = initialState;
    }

    /** Creates a stock menu with bundle pickup behavior on the ordinary click path. */
    public static InventoryMenu<Stack> stock(World<Stack> world, int initialState,
                                              ScalarItemStacks items, BundleContents.Interaction selection) {
        var bundles = new BundleContents(items);
        Objects.requireNonNull(selection);
        return new InventoryMenu<>(world, initialState, 0, (slot, primary) -> bundles.pickup(world, selection, slot, primary));
    }

    public World<S> world() { return world; }
    /** Bind the admitted recipe manager before the first inventory synchronization. */
    public void installCrafting(PlayerCrafting.Stacks<S> stacks, List<PlayerCrafting.Recipe<S>> recipes) {
        installCrafting(stacks, recipes, PlayerCrafting.Layout.PLAYER);
    }
    public void installCrafting(PlayerCrafting.Stacks<S> stacks, List<PlayerCrafting.Recipe<S>> recipes, PlayerCrafting.Layout layout) {
        installCrafting(stacks,new PlayerCrafting.Catalog<>(recipes),layout);
    }
    public void installCrafting(PlayerCrafting.Stacks<S> stacks,PlayerCrafting.Catalog<S> recipes){
        installCrafting(stacks,recipes,PlayerCrafting.Layout.PLAYER);
    }
    public void installCrafting(PlayerCrafting.Stacks<S> stacks,PlayerCrafting.Catalog<S> recipes,PlayerCrafting.Layout layout) {
        if (synced || crafting != null) throw new IllegalStateException("crafting must be bound before inventory sync");
        crafting = new PlayerCrafting<>(world, stacks, recipes, layout);
        crafting.refresh();
    }
    public int state() { return state; }
    public boolean remoteSuppressed() { return suppressed; }
    QuickCraft.State quickCraftSnapshot() { return quickCraft.snapshot(); }

    /** Client creative slot edits are predictions, not roster or inventory authority. */
    void rememberCreativePrediction(int slot, S stack) {
        if (slot < 1 || slot >= size) throw new IllegalArgumentException("creative slot outside inventory");
        remote.set(slot, Remote.sent(stack));
    }

    /** A physical equipment update sent outside this player's active container. */
    public void equipmentSent(int slot,S stack){
        if(container!=0||slot!=45&&(slot<5||slot>8))throw new IllegalArgumentException("not player equipment");
        remote.set(slot,Remote.sent(stack));
    }

    /** Call at the beginning of the serverbound click branch, before the registry payload is read. */
    public boolean beginClick() {
        world.acted();
        return world.ready();
    }

    /** Serverbound close only checks the named ID for an open virtual menu. */
    public boolean close(int namedId) {
        Open open = world.open();
        if (open != null) {
            if (open.virtual() && open.id() != namedId) return false;
            world.closeOpenContainer();
        } else world.closeInventory();
        return true;
    }

    public Outcome click(Header h, Predictions predictions) {
        if (world.open() != null) {
            world.otherContainer(h, predictions);
            return Outcome.DELEGATED;
        }
        if (h.container() != container) return Outcome.IGNORED;
        if (world.spectator() || !(world.health() > 0)) {
            sendAll();
            return Outcome.CORRECTED;
        }
        int slot = h.slot();
        if (slot >= size) return Outcome.IGNORED;
        boolean full = h.state() != state;
        if (world.listensForClick()) {
            boolean cancelled = world.inventoryClickCancelled(h, contents());
            if (world.open() != null) return Outcome.IGNORED;
            if (cancelled) {
                resetQuickCraft();
                sendAll();
                return Outcome.CANCELLED;
            }
        }
        if (h.input() == Input.SWAP) world.handMoving();
        world.markCarried();
        if (!world.ready()) return Outcome.UNREADY;
        boolean previousSuppression = suppressed;
        suppressed = true;
        ActionOutcome action = doClick(h);
        world.finishClick(h, action);
        if (action == ActionOutcome.THREW) {
            world.suppressClickError(h, predictions);
            return Outcome.THREW; // Native leaves remote updates suppressed until a later completed click.
        }
        if (action == ActionOutcome.UNSUPPORTED) {
            suppressed = previousSuppression;
            sendAll(); // A not-yet-ported action asserts no predictions as authoritative.
            return Outcome.UNSUPPORTED;
        }
        for (var e : predictions.slots().entrySet()) {
            int n = e.getKey();
            if (n >= 0 && n < size) remote.set(n, Remote.hashed(e.getValue()));
        }
        remoteCursor = Remote.hashed(predictions.carried());
        suppressed = false;
        if (full) {
            listenAll();
            sendAll();
            return Outcome.CORRECTED;
        }
        if (world.open() != null) world.broadcastOpenContainer();
        else broadcast();
        return Outcome.CLICKED;
    }

    /** An owner vetoed a complete client prediction before committing any slot action. */
    public void cancelledClick(){resetQuickCraft();sendAll();}

    public void initialize() {
        Collections.fill(last, null);
        listenAll();
        sendAll();
    }

    /** Seed the remote snapshot when the initial content is carried by the join packet. */
    public void seedInitialContent() {
        if (synced) throw new IllegalStateException("inventory is already synchronized");
        if (crafting != null) crafting.refresh();
        listenAll();
        for (int n = 0; n < size; n++) remote.set(n, Remote.sent(world.slot(n)));
        remoteCursor = Remote.sent(world.carried());
        synced = true;
    }

    /** The verified peer already received its initial inventory bootstrap.
     * Seed only the listener snapshots after its initial advancement pass. */
    public void rememberCurrentListeners(){
        for(int n=0;n<size;n++)last.set(n,world.slot(n));
    }

    /** Restore the shared storage view when the player's crafting table closes. */
    public void takeCraftingTableView(InventoryMenu<S> table) {
        if (container != 0 || table.container == 0)
            throw new IllegalStateException("crafting table view belongs to the player inventory");
        for(int slot=9;slot<45;slot++){
            last.set(slot,table.last.get(slot+1));
            if(table.synced)remote.set(slot,table.remote.get(slot+1));
        }
    }
    /** Restore the common player slots after closing an arbitrary container screen. */
    public void takeSharedInventoryView(InventoryMenu<S> other,int playerStart) {
        if(container!=0||other.container==0||playerStart<0||playerStart+36>other.size)
            throw new IllegalArgumentException("invalid shared inventory view");
        for(int n=0;n<36;n++) {
            last.set(9+n,other.last.get(playerStart+n));
            if(other.synced)remote.set(9+n,other.remote.get(playerStart+n));
        }
    }

    /** A client prediction is not a sent stack: the normal pass must reconcile it. */
    boolean still(int slot, S current) {
        if (slot < 0 || slot >= size || !world.sameStack(last.get(slot), current)) return false;
        if (suppressed || !synced) return true;
        var known = remote.get(slot);
        return known != null && known.hash() == null && world.sameStack(known.sent(), current);
    }

    /** For an open menu whose authoritative storage has not changed. The cursor remains independent. */
    public boolean broadcastIfStill() {
        if (!world.ready()) return true;
        if (crafting != null) return false;
        for (int n = 0; n < size; n++) if (!still(n, world.slot(n))) return false;
        syncCursor();
        return true;
    }

    /** Native personal crafting SlotAccess command: two result publications, then the normal diff. */
    public boolean commandGridReady() {
        return container==0&&crafting!=null&&synced&&!suppressed&&world.ready()&&world.open()==null;
    }
    public void commandGridChanged() {
        if(!commandGridReady())throw new IllegalStateException("personal command grid is unavailable");
        crafting.refreshCommandResult();
        S result=world.slot(0);
        // CAL-1201: setItem tells the grid once, and SlotAccess.set tells it again.
        // Both carry the same result, with separate container-zero state increments.
        remote.set(0,Remote.sent(result));world.sendSlot(nextState(),0,result);
        remote.set(0,Remote.sent(result));world.sendSlot(nextState(),0,result);
        broadcastCurrent();
    }
    /** Inventory's broadcastChanges: listener, repair for every changed slot, then cursor repair. */
    public void broadcast() {
        if (!world.ready()) return;
        if (crafting != null) crafting.refresh();
        broadcastCurrent();
    }
    private void broadcastCurrent() {
        for (int n = 0; n < size; n++) {
            S current = world.slot(n);
            listen(n, current);
            if (suppressed || !synced) continue;
            Remote<S> known = remote.get(n);
            boolean same = matches(known, current);
            if (!same || known.hash() != null) remote.set(n, Remote.sent(current));
            if (!same) world.sendSlot(nextState(), n, current);
        }
        syncCursor();
    }

    private void syncCursor() {
        if (suppressed || !synced) return;
        S carried = world.carried();
        boolean same = matches(remoteCursor, carried);
        if (!same || remoteCursor.hash() != null) remoteCursor = Remote.sent(carried);
        if (!same) world.sendCursor(carried);
    }

    public void sendAll() {
        if (crafting != null) crafting.refresh();
        int next = nextState();
        List<S> contents = contents();
        S carried = world.carried();
        for (int n = 0; n < size; n++) remote.set(n, Remote.sent(contents.get(n)));
        remoteCursor = Remote.sent(carried);
        synced = true;
        world.sendFull(next, contents, carried);
    }

    private boolean matches(Remote<S> known, S current) {
        if (known == null) return false;
        if (known.hash() == null) return world.sameStack(known.sent(), current);
        HashedStack hash = known.hash();
        if (hash.item() == null) return current == null;
        if (current == null) return hash.item() == world.airNetworkId() && hash.count() == 0
                && hash.added().isEmpty() && hash.removed().isEmpty();
        return hash.equals(world.hashVisible(current));
    }

    private int nextState() { state = (state + 1) & 32767; return state; }

    private List<S> contents() {
        List<S> copy = new ArrayList<>(size);
        for (int n = 0; n < size; n++) copy.add(world.slot(n));
        return Collections.unmodifiableList(copy);
    }

    private void listenAll() {
        if (!world.ready()) return;
        for (int n = 0; n < size; n++) listen(n, world.slot(n));
    }

    private void listen(int n, S current) {
        if (world.sameStack(last.get(n), current)) return;
        last.set(n, current);
        if (world.playerInventoryListener(n)) world.inventoryChanged(n, current);
    }

    private void resetQuickCraft() {
        quickCraft.reset();
        world.resetQuickCraft();
    }

    private ActionOutcome doClick(Header h) {
        if (h.input() == Input.QUICK_CRAFT) {
            return quickCraft.click(world, h.slot(), h.button(), (slot, button) ->
                    doClick(new Header(h.container(), h.state(), (short) slot, (byte) button, Input.PICKUP.ordinal())));
        }
        if (quickCraft.active() || world.quickCraftInProgress()) {
            resetQuickCraft();
            return ActionOutcome.DONE;
        }
        // Native ends an active drag before any other input or menu-specific callback can act.
        if (crafting != null && h.slot() == 0
                && (h.input() == Input.PICKUP || h.input() == Input.QUICK_MOVE || h.input() == Input.THROW
                    || h.input() == Input.SWAP && PlayerCrafting.resultHotkey(h.button())))
            return crafting.take(h.input(), h.button());
        ActionOutcome specific = world.overrideClick(h);
        if (specific != null) return specific;
        boolean placement = h.input() == Input.PICKUP || h.input() == Input.QUICK_MOVE;
        if (placement && (h.button() == 0 || h.button() == 1) && h.slot() < 0) {
            if (h.slot() == OUTSIDE) {
                S carried = world.carried();
                if (carried != null && world.fitsItemEntity(carried)) {
                    boolean all = h.button() == 0;
                    S thrown = all ? carried : size(carried, 1);
                    if (world.commitCursorThrow(thrown)) {
                        world.setCarried(all ? null : size(carried, amount(carried) - 1));
                        world.cursorThrown(thrown);
                    }
                }
            }
            return ActionOutcome.DONE;
        }
        if (h.input() == Input.QUICK_MOVE) {
            ActionOutcome move = ShiftTransfer.execute(world, h.slot(), h.button());
            return move == ActionOutcome.UNSUPPORTED ? world.specialClick(h) : move;
        }
        if (h.input() == Input.SWAP) {
            ActionOutcome swap = HotbarSwap.execute(world, h.slot(), h.button());
            return swap == ActionOutcome.UNSUPPORTED ? world.specialClick(h) : swap;
        }
        if (h.input() == Input.THROW) {
            ActionOutcome thrown = InventoryThrow.execute(world, h.slot(), h.button());
            return thrown == ActionOutcome.UNSUPPORTED ? world.specialClick(h) : thrown;
        }
        if (h.input() == Input.PICKUP_ALL) {
            PickupAll.execute(world, h.slot(), h.button());
            return ActionOutcome.DONE;
        }
        if (h.input() != Input.PICKUP) return world.specialClick(h);
        if (h.button() != 0 && h.button() != 1) return ActionOutcome.DONE;
        ActionOutcome override = pickupOverride == null ? null : pickupOverride.apply(h.slot(), h.button() == 0);
        if (override == null) override = world.pickupOverride(h.slot(), h.button() == 0);
        if (override != null) return override;
        if (!world.ordinaryPickup(h.slot())) return world.specialClick(h);
        pickup(h.slot(), h.button() == 0);
        return ActionOutcome.DONE;
    }

    private void pickup(int n, boolean primary) {
        S here = world.slot(n), carried = world.carried();
        if (here == null) {
            if (carried != null && world.mayPlace(n, carried)) insert(n, null, carried, primary);
        } else if (world.mayPickup(n)) {
            if (carried == null) {
                int count = amount(here);
                int taken = primary ? count : (count + 1) / 2;
                if (taken > 0) {
                    S split = size(here, taken);
                    world.setSlot(n, size(here, count - taken));
                    world.setCarried(split);
                    world.taken(n, split);
                }
            } else if (world.mayPlace(n, carried)) {
                if (world.sameComponents(here, carried)) insert(n, here, carried, primary);
                else if (amount(carried) <= limit(n, carried)) {
                    world.setCarried(here);
                    world.setSlot(n, carried);
                }
            } else if (world.sameComponents(here, carried)) {
                int room = world.itemMaximum(carried) - amount(carried);
                int inSlot = amount(here);
                if (room > 0 && (world.mayPlace(n, here) || room >= inSlot)) {
                    int taken = Math.min(room, inSlot);
                    if (taken > 0) {
                        world.setSlot(n, size(here, inSlot - taken));
                        world.setCarried(size(carried, amount(carried) + taken));
                        world.taken(n, size(here, taken));
                    }
                }
            }
        }else if(carried!=null&&world.occupiedPutOnly(n)&&world.mayPlace(n,carried)&&world.sameComponents(here,carried)){
            insert(n,here,carried,primary);
        }
        world.changed(n);
    }

    private void insert(int n, S here, S carried, boolean primary) {
        int moved = Math.min(primary ? amount(carried) : 1, Math.min(amount(carried), limit(n, carried) - amount(here)));
        if (moved <= 0) return;
        world.setSlot(n, size(here == null ? carried : here, amount(here) + moved));
        world.setCarried(size(carried, amount(carried) - moved));
    }

    private int amount(S s) { return s == null ? 0 : world.count(s); }
    private S size(S s, int count) { return count <= 0 ? null : world.withCount(s, count); }
    private int limit(int n, S s) { return Math.min(world.itemMaximum(s), world.slotMaximum(n, s)); }
}
