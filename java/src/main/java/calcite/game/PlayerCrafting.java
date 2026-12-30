package calcite.game;

import calcite.game.InventoryMenu.ActionOutcome;
import calcite.game.InventoryMenu.World;
import calcite.wire.PlayContainerPackets.Input;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.function.Predicate;
import java.util.function.Consumer;

/** Ordinary crafting on a positioned grid. Recipe order is the loaded recipe manager's order. */
public final class PlayerCrafting<S> {
    /** Slot zero is the result, followed by the grid and the ordinary inventory slots. */
    public record Layout(int width, int height, int inventoryStart, int slotCount) {
        public static final Layout PLAYER = new Layout(2, 2, 9, PlayerInventory.MENU_SLOTS);
        public static final Layout TABLE = new Layout(3, 3, 10, 46);
        public Layout {
            if (width < 1 || width > 3 || height < 1 || height > 3 || inventoryStart < 1 + width * height
                    || slotCount <= inventoryStart || slotCount > 64)
                throw new IllegalArgumentException("invalid crafting layout");
        }
        int cells() { return width * height; }
    }
    public record Ingredient<S>(Predicate<S> accepts) {
        public static <S> Ingredient<S> empty() { return new Ingredient<>(null); }
        public boolean matches(S stack) { return accepts == null ? stack == null : stack != null && accepts.test(stack); }
    }
    public record Recipe<S>(int width, int height, List<Ingredient<S>> ingredients, boolean shapeless, S result) {
        public Recipe {
            ingredients = List.copyOf(ingredients);
            Objects.requireNonNull(result);
            if (width < 1 || width > 3 || height < 1 || height > 3
                    || (shapeless ? ingredients.isEmpty() || ingredients.size() > 9 : ingredients.size() != width * height)
                    || ingredients.stream().allMatch(i -> i.accepts() == null))
                throw new IllegalArgumentException("invalid player crafting recipe");
            if (shapeless && ingredients.stream().anyMatch(i -> i.accepts() == null))
                throw new IllegalArgumentException("shapeless recipes cannot contain empty ingredients");
        }
    }
    public record Computed<S>(S result,String specialRecipe) {}

    /** Registry-owned stack operations and the crafting remainder of one consumed item. */
    public interface Stacks<S> {
        S remainder(S stack);
        boolean enabled(Recipe<S> recipe);
        /** Native setRecipeUsed checks book usability only after finding the recipe.
         * An unknown first match must not fall through to a different matching recipe. */
        default boolean usable(Recipe<S> recipe) { return true; }
        default boolean usable(Computed<S> recipe) { return true; }
        /** Optional recipes whose result is computed from the occupied grid cells. */
        default S special(List<S> grid, int width, int height) { return null; }
        /** A verified special may carry the resource key of the same matched result. */
        default Computed<S> computed(List<S> grid, int width, int height) {
            S result = special(grid,width,height);
            return result == null ? null : new Computed<>(result,null);
        }
        default Consumer<List<S>> specialReceipt(String recipe) { return null; }
        /** A special recipe may return its source item to the grid. */
        default S specialRemainder(S stack, List<S> grid) { return remainder(stack); }
        /** Resolve world-owned post-processing once a result has passed the take checks. */
        default S craftedResult(S result) { return result; }
        /** Optional owner receipt for a registered recipe, invoked only after a successful take. */
        default Consumer<List<S>> recipeReceipt(Recipe<S> recipe) { return null; }
    }
    /** A registry-ordered candidate plan shared by every menu that has this
     * immutable recipe catalog. Geometry excludes only provably impossible
     * matches, never a recipe's current owner/book/feature gate. */
    public static final class Catalog<S> {
        private final List<List<Candidate<S>>> buckets;
        public Catalog(List<Recipe<S>> recipes){
            var byGrid=new ArrayList<List<Candidate<S>>>(90);
            for(int i=0;i<90;i++)byGrid.add(new ArrayList<>());
            for(var recipe:List.copyOf(recipes)){
                if(recipe.shapeless()){
                    var entry=new Candidate<>(recipe,true);
                    int n=recipe.ingredients().size();
                    for(int w=1;w<=3;w++)for(int h=1;h<=3;h++)if(n<=w*h)
                        byGrid.get(key(w,h,n)).add(entry);
                    continue;
                }
                int n=0,left=recipe.width()-1,right=0,top=recipe.height()-1,bottom=0;
                for(int y=0;y<recipe.height();y++)for(int x=0;x<recipe.width();x++){
                    if(recipe.ingredients().get(y*recipe.width()+x).accepts()==null)continue;
                    n++;left=Math.min(left,x);right=Math.max(right,x);top=Math.min(top,y);bottom=Math.max(bottom,y);
                }
                int width=right-left+1,height=bottom-top+1;
                // Pinned native patterns are already trimmed. Keep the legacy
                // generic caller's padded shape semantics on a separate slow path.
                var entry=new Candidate<>(recipe,width==recipe.width()&&height==recipe.height());
                byGrid.get(key(width,height,n)).add(entry);
            }
            buckets=byGrid.stream().map(List::copyOf).toList();
        }
        private static int key(int width,int height,int count){return ((width-1)*3+height-1)*10+count;}
        private List<Candidate<S>> candidates(Grid board){return buckets.get(key(board.width(),board.height(),board.count()));}
        /** Existing native positioned ordinary scan, without a player/result slot owner. */
        public Recipe<S> firstOrdinaryTable(List<S> cells){
            if(cells.size()!=9)throw new IllegalArgumentException("crafting grid size");
            var slots=new ArrayList<S>(10);slots.add(null);slots.addAll(cells);
            var board=grid(slots,Layout.TABLE);
            return board.count()==0?null:firstOrdinary(this,slots,Layout.TABLE,board,null);
        }
    }
    private record Candidate<S>(Recipe<S> recipe,boolean trimmed){}
    /** Native CraftingInput.ofPositioned: the smallest occupied bounding box
     * and the original grid mask, computed exactly once for this scan. */
    private record Grid(int occupied,int count,int left,int top,int width,int height){}
    private final World<S> world;
    private final Stacks<S> stacks;
    private final Catalog<S> catalog;
    private final Layout layout;

    public PlayerCrafting(World<S> world, Stacks<S> stacks, List<Recipe<S>> recipes) {
        this(world, stacks, recipes, Layout.PLAYER);
    }

    public PlayerCrafting(World<S> world, Stacks<S> stacks, List<Recipe<S>> recipes, Layout layout) {
        this(world,stacks,new Catalog<>(recipes),layout);
    }
    public PlayerCrafting(World<S> world,Stacks<S> stacks,Catalog<S> catalog,Layout layout){
        this.world=Objects.requireNonNull(world);
        this.stacks=Objects.requireNonNull(stacks);
        this.catalog=Objects.requireNonNull(catalog);
        this.layout=Objects.requireNonNull(layout);
    }

    private record Match<S>(S result,int used,Recipe<S> ordinary,String specialRecipe){
        boolean special(){return ordinary==null;}
    }

    private static <S> Grid grid(List<S> slots,Layout layout){
        int mask=0,left=layout.width()-1,right=0,top=layout.height()-1,bottom=0;
        for(int y=0;y<layout.height();y++)for(int x=0;x<layout.width();x++){
            int slot=y*layout.width()+x;
            if(slots.get(slot+1)==null)continue;
            mask|=1<<slot;left=Math.min(left,x);right=Math.max(right,x);top=Math.min(top,y);bottom=Math.max(bottom,y);
        }
        return mask==0?new Grid(0,0,0,0,0,0):new Grid(mask,Integer.bitCount(mask),left,top,right-left+1,bottom-top+1);
    }

    private Match<S> match(List<S> slots){
        var board=grid(slots,layout);
        if(board.count()==0)return null;
        var ordinary=firstOrdinary(catalog,slots,layout,board,stacks);
        if(ordinary!=null)return stacks.usable(ordinary)?new Match<>(ordinary.result(),board.occupied(),ordinary,null):null;
        var cells=new ArrayList<S>(layout.cells());
        for(int i=0;i<layout.cells();i++)cells.add(slots.get(i+1));
        var found=stacks.computed(Collections.unmodifiableList(cells),layout.width(),layout.height());
        return found==null||!stacks.usable(found)?null:new Match<>(found.result(),board.occupied(),null,found.specialRecipe());
    }
    private static <S> Recipe<S> firstOrdinary(Catalog<S> catalog,List<S> slots,Layout layout,Grid board,Stacks<S> stacks){
        ShapelessScratch scratch=null;
        for(var candidate:catalog.candidates(board)){
            var recipe=candidate.recipe();
            if(stacks!=null&&!stacks.enabled(recipe))continue;
            boolean matches;
            if(recipe.shapeless()){
                if(board.count()==1)matches=recipe.ingredients().getFirst().matches(
                        slots.get(1+Integer.numberOfTrailingZeros(board.occupied())));
                else{
                    if(scratch==null)scratch=new ShapelessScratch();
                    matches=shapeless(recipe,slots,board.occupied(),scratch);
                }
            }else if(candidate.trimmed()){
                // Native shaped_as checks the already-positioned pattern,
                // mirror first, and then ordinary. The occupied mask is the
                // complete used set whichever overlap matches.
                matches=shaped(recipe,slots,layout,board.left(),board.top(),true)||
                        recipe.width()>1&&shaped(recipe,slots,layout,board.left(),board.top(),false);
            }else{
                matches=false;
                outer:for(int y=0;y<=layout.height()-recipe.height();y++)
                    for(int x=0;x<=layout.width()-recipe.width();x++){
                        if(shapedPadded(recipe,slots,layout,x,y,true)||shapedPadded(recipe,slots,layout,x,y,false)){
                            matches=true;break outer;
                        }
                    }
            }
            if(matches)return recipe;
        }
        return null;
    }
    private static <S> boolean shaped(Recipe<S> recipe,List<S> slots,Layout layout,int left,int top,boolean mirror){
        for(int y=0;y<recipe.height();y++)for(int x=0;x<recipe.width();x++){
            int index=y*recipe.width()+(mirror?recipe.width()-1-x:x);
            if(!recipe.ingredients().get(index).matches(slots.get(1+(top+y)*layout.width()+left+x)))return false;
        }
        return true;
    }
    private static <S> boolean shapedPadded(Recipe<S> recipe,List<S> slots,Layout layout,int left,int top,boolean mirror){
        for(int gy=0;gy<layout.height();gy++)for(int gx=0;gx<layout.width();gx++){
            int x=gx-left,y=gy-top;
            S held=slots.get(1+gy*layout.width()+gx);
            if(x<0||x>=recipe.width()||y<0||y>=recipe.height()){
                if(held!=null)return false;
            }else if(!recipe.ingredients().get(y*recipe.width()+(mirror?recipe.width()-1-x:x)).matches(held))return false;
        }
        return true;
    }
    private static final class ShapelessScratch {
        final int[] masks=new int[9],owner=new int[9];
        int seen;
        // Native Kuhn augmenting paths. Seen is per assigned ingredient;
        // a slot can only be considered once in that path.
        boolean assign(int ingredient){
            int available=masks[ingredient]&~seen;
            while(available!=0){
                int bit=available&-available;available^=bit;
                if((seen&bit)!=0)continue;
                seen|=bit;int slot=Integer.numberOfTrailingZeros(bit),previous=owner[slot];
                if(previous<0||assign(previous)){owner[slot]=ingredient;return true;}
            }
            return false;
        }
    }
    private static <S> boolean shapeless(Recipe<S> recipe,List<S> slots,int occupied,ShapelessScratch scratch){
        int n=recipe.ingredients().size();
        // Each pair of item/ingredient is tested at most once. The native
        // assignment uses only those edges, never factorial backtracking.
        for(int i=0;i<n;i++){
            var ingredient=recipe.ingredients().get(i);int choices=0;
            for(int remain=occupied;remain!=0;remain&=remain-1){
                int bit=remain&-remain;
                if(ingredient.matches(slots.get(1+Integer.numberOfTrailingZeros(bit))))choices|=bit;
            }
            if(choices==0)return false;
            scratch.masks[i]=choices;
        }
        java.util.Arrays.fill(scratch.owner,-1);
        for(int i=0;i<n;i++){
            scratch.seen=0;
            if(!scratch.assign(i))return false;
        }
        return true;
    }
    private List<S> snapshot() {
        var slots = new ArrayList<S>(layout.slotCount());
        for (int i = 0; i < layout.slotCount(); i++) slots.add(world.slot(i));
        return slots;
    }
    /** Recompute the result after any grid edit and before broadcasting menu contents. */
    public void refresh() { refresh(false); }
    // Native InventoryMenu.slotsChanged replaces the result even when its visible
    // stack compares equal. In particular, an ephemeral result pick must not survive.
    void refreshCommandResult() { refresh(true); }
    private void refresh(boolean replace) {
        // Preview needs the existing grid only; the full inventory snapshot
        // is still mandatory for transactional take/overflow operations.
        var cells=new ArrayList<S>(1+layout.cells());
        for(int i=0;i<=layout.cells();i++)cells.add(world.slot(i));
        var found = match(cells);
        S result = found == null ? null : found.result();
        if (replace || !world.sameStack(world.slot(0), result)) {
            world.setSlot(0, result);
            world.changed(0);
        }
    }
    private S size(S stack, int count) { return count <= 0 ? null : world.withCount(stack, count); }
    private int count(S stack) { return stack == null ? 0 : world.count(stack); }

    static boolean resultHotkey(int button) { return button >= 0 && button < PlayerInventory.HOTBAR_SLOTS; }

    /**
     * Take a complete result and consume one item per matched cell. Quick move and ctrl+q
     * repeat for the same item. Each iteration plans the mutation before changing live slots.
     */
    public ActionOutcome take(Input input, int button) {
        int hotbar = -1, throwAmount = 0;
        boolean throwing = input == Input.THROW;
        if (throwing) {
            if ((button!=0&&button!=1)||!stockLayout()) return ActionOutcome.UNSUPPORTED;
            if (world.carried() != null) return ActionOutcome.DONE;
        } else if (input == Input.SWAP) {
            if (!resultHotkey(button)) return ActionOutcome.UNSUPPORTED;
            if (!stockLayout()) return ActionOutcome.UNSUPPORTED;
            hotbar = stockMenuSlot(button);
            if (!world.ordinarySwapSlot(hotbar)) return ActionOutcome.UNSUPPORTED;
        } else if ((input != Input.PICKUP && input != Input.QUICK_MOVE) || (button != 0 && button != 1)) {
            return ActionOutcome.UNSUPPORTED;
        }
        int iterations = throwing ? 99 : 64;
        for (int iteration = 0; iteration < iterations; iteration++) {
            var next = snapshot();
            var match = match(next);
            if (match == null || !world.mayPickup(0)) break;
            boolean table = layout.equals(Layout.TABLE);
            S offhand = table ? world.craftingTableOffhand() : null;
            if (table) next.add(offhand);
            S result = match.result(), cursor = world.carried();
            var overflow = new ArrayList<S>();
            int counted = count(result);
            // ResultContainer takes the whole result; removeCount sees the requested half.
            if (input == Input.PICKUP && button == 1 && cursor == null)
                counted = counted / 2 + counted % 2;
            if (throwing) {
                if (!world.sameStack(next.get(0), result) || !world.fitsItemEntity(result)) break;
                // result slot gives its whole stack but counts no more than the original request.
                if (iteration == 0) throwAmount = button == 0 ? 1 : counted;
                counted = Math.min(throwAmount, counted);
            } else if (hotbar >= 0) {
                // A result cannot swap out a resident hotbar stack or be taken before it is shown.
                if (next.get(hotbar) != null || !world.sameStack(next.get(0), result)
                        || !world.mayPlace(hotbar, result)
                        || count(result) > Math.min(world.itemMaximum(result), world.slotMaximum(hotbar, result))) break;
                next.set(hotbar, result);
            } else if (input == Input.PICKUP) {
                if (cursor != null && !world.sameComponents(cursor, result)) break;
                if ((long)count(cursor) + count(result) > world.itemMaximum(result)) break;
                cursor = size(result, count(cursor) + count(result));
            } else {
                int left = insert(next, result, true);
                if (left == count(result)) break;
                if (left > 0) overflow.add(size(result, left));
            }
            var receipt = match.special()
                    ? match.specialRecipe() == null ? null : stacks.specialReceipt(match.specialRecipe())
                    : stacks.recipeReceipt(match.ordinary());
            boolean observe=world.watchesCommittedCrafts();
            S shown=result;
            List<S> usedGrid = receipt == null&&!observe ? List.of()
                    : Collections.unmodifiableList(new ArrayList<>(next.subList(1, 1 + layout.cells())));
            List<S> grid = match.special() ? new ArrayList<>(next.subList(1, 1 + layout.cells())) : List.of();
            for (int i = 0; i < layout.cells(); i++) if ((match.used()&(1<<i))!=0) {
                int n = i + 1;
                S before = next.get(n), remainder = match.special() ? stacks.specialRemainder(before, grid) : stacks.remainder(before);
                next.set(n, size(before, count(before) - 1));
                if (remainder != null) {
                    S left = next.get(n);
                    if (left == null && world.mayPlace(n, remainder)) next.set(n, remainder);
                    else if (left != null && world.sameComponents(left, remainder)
                            && count(left) + count(remainder) <= Math.min(world.itemMaximum(left), world.slotMaximum(n, left)))
                        next.set(n, size(left, count(left) + count(remainder)));
                    else {
                        int remaining = match.special() || !stockLayout()
                                ? insert(next, remainder, false) : insertRemainder(next, remainder, table);
                        if (remaining > 0) overflow.add(size(remainder, remaining));
                    }
                }
            }
            S processed = stacks.craftedResult(result);
            if (processed != result) {
                for (int n = 1; n < next.size(); n++) {
                    S value = next.get(n);
                    if (value != null && world.sameComponents(value, result)) next.set(n, size(processed, count(value)));
                }
                if (cursor != null && world.sameComponents(cursor, result)) cursor = size(processed, count(cursor));
                for (int n = 0; n < overflow.size(); n++) {
                    S value = overflow.get(n);
                    if (world.sameComponents(value, result)) overflow.set(n, size(processed, count(value)));
                }
                result = processed;
            }
            if (throwing && !overflow.isEmpty()) overflow.add(result);
            if (!overflow.isEmpty()) {
                if (!world.commitCraftingOverflow(overflow)) break;
            } else if (throwing && !world.commitCraftingThrow(result)) break;
            for (int n = 1; n < layout.slotCount(); n++) {
                if (!world.sameStack(world.slot(n), next.get(n))) {
                    world.setSlot(n, next.get(n));
                    world.changed(n);
                }
            }
            if (table && !world.sameStack(offhand, next.get(layout.slotCount())))
                world.setCraftingTableOffhand(next.get(layout.slotCount()));
            if (!world.sameStack(world.carried(), cursor)) world.setCarried(cursor);
            world.crafted(result,counted);
            if (receipt != null) receipt.accept(usedGrid);
            if(observe)world.committedCraft(match.ordinary(),match.specialRecipe(),usedGrid,shown);
            refresh();
            if (throwing) world.craftingThrown(result);
            if (input != Input.QUICK_MOVE && !(throwing && button == 1)) break;
            // repeat only for the same item, even if the patch changes.
            S preview = world.slot(0);
            if (preview == null || !world.sameItem(preview, result)) break;
        }
        return ActionOutcome.DONE;
    }
    private boolean stockLayout() { return layout.equals(Layout.PLAYER) || layout.equals(Layout.TABLE); }

    private int stockMenuSlot(int physical) {
        if (physical < PlayerInventory.HOTBAR_SLOTS)
            return layout.inventoryStart() + PlayerInventory.SLOTS - PlayerInventory.HOTBAR_SLOTS + physical;
        return layout.inventoryStart() + physical - PlayerInventory.HOTBAR_SLOTS;
    }

    // Inventory.add for plain crafting remainders that could not stay in the grid.
    private int insertRemainder(List<S> next, S stack, boolean table) {
        int pending = count(stack);
        int selected = world.craftingSelectedHotbar();
        if (resultHotkey(selected))
            pending = mergeRemainder(next, stockMenuSlot(selected), stack, pending);
        int offhand = table ? layout.slotCount() : PlayerInventory.MENU_SLOTS - 1;
        pending = mergeRemainder(next, offhand, stack, pending);
        for (int i = 0; i < PlayerInventory.SLOTS && pending > 0; i++)
            pending = mergeRemainder(next, stockMenuSlot(i), stack, pending);
        for (int i = 0; i < PlayerInventory.SLOTS && pending > 0; i++) {
            int slot = stockMenuSlot(i);
            if (next.get(slot) != null || !world.mayPlace(slot, stack)) continue;
            int moved = Math.min(pending, Math.min(world.itemMaximum(stack), world.slotMaximum(slot, stack)));
            if (moved > 0) {
                next.set(slot, size(stack, moved));
                pending -= moved;
            }
        }
        return pending;
    }

    private int mergeRemainder(List<S> next, int slot, S incoming, int pending) {
        if (pending == 0) return 0;
        S current = next.get(slot);
        if (current == null || !world.sameComponents(current, incoming) || !world.quickMoveStackable(current))
            return pending;
        int moved = Math.min(pending, world.itemMaximum(current) - count(current));
        if (moved <= 0) return pending;
        next.set(slot, size(current, count(current) + moved));
        return pending - moved;
    }

    /** Insert into ordinary inventory, returning the number that did not fit. */
    private int insert(List<S> slots, S stack, boolean reverse) {
        var planned = slots;
        int left = count(stack);
        int end = layout.equals(Layout.PLAYER) ? layout.slotCount() - 1 : layout.slotCount();
        for (int pass = 0; pass < 2; pass++) for (int i = 0; i < end - layout.inventoryStart() && left > 0; i++) {
            int n = reverse ? end - 1 - i : layout.inventoryStart() + i;
            S current = planned.get(n);
            if (pass == 0 && (current == null || !world.sameComponents(current, stack))) continue;
            if (pass == 1 && current != null) continue;
            if (!world.mayPlace(n, stack)) continue;
            int room = Math.min(world.itemMaximum(stack), world.slotMaximum(n, stack)) - count(current);
            int moved = Math.min(left, Math.max(0, room));
            if (moved > 0) {
                planned.set(n, size(current == null ? stack : current, count(current) + moved));
                left -= moved;
            }
        }
        return left;
    }
}
