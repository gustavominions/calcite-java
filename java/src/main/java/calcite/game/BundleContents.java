package calcite.game;

import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.*;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** Bundle weight and mutations for immutable stock stacks, from world/bundle_weight and menu. */
public final class BundleContents {
    private final ScalarItemStacks items;

    public BundleContents(ScalarItemStacks items) { this.items = Objects.requireNonNull(items); }

    /** Reduced, nonnegative int fraction. Operations detect the same int limits as bundle weights. */
    public record Weight(int numerator, int denominator) implements Comparable<Weight> {
        public static final Weight ZERO = new Weight(0, 1), ONE = new Weight(1, 1);
        public Weight {
            if (numerator < 0 || denominator <= 0) throw new IllegalArgumentException("invalid weight");
            int g = gcd(numerator, denominator);
            numerator /= g;
            denominator /= g;
        }
        private static int gcd(int a, int b) {
            while (b != 0) { int t = a % b; a = b; b = t; }
            return a;
        }
        private static Weight combine(long n, long d) {
            if (n < 0) throw new ArithmeticException("negative bundle weight");
            long a = n, b = d;
            while (b != 0) { long t = a % b; a = b; b = t; }
            return new Weight(Math.toIntExact(n / a), Math.toIntExact(d / a));
        }
        public Weight add(Weight b) {
            int g = gcd(denominator, b.denominator);
            return combine(Math.addExact((long)numerator * (b.denominator / g),
                    (long)b.numerator * (denominator / g)), (long)denominator * (b.denominator / g));
        }
        public Weight subtract(Weight b) {
            int g = gcd(denominator, b.denominator);
            return combine((long)numerator * (b.denominator / g) - (long)b.numerator * (denominator / g),
                    (long)denominator * (b.denominator / g));
        }
        public Weight times(int n) { return combine((long)numerator * n, denominator); }
        @Override public int compareTo(Weight b) {
            return Long.compare((long)numerator * b.denominator, (long)b.numerator * denominator);
        }
    }

    public boolean isBundle(Stack stack) {
        if (stack == null) return false;
        String key = items.item(stack.item()).key();
        return key.equals("minecraft:bundle") || key.startsWith("minecraft:") && key.endsWith("_bundle");
    }

    public int maximum(Stack stack) {
        return items.effective(stack, Component.MAX_STACK_SIZE) instanceof NumberValue n ? n.value() : 1;
    }

    private boolean stackable(Stack stack) {
        if (maximum(stack) <= 1) return false;
        return items.effective(stack, Component.MAX_DAMAGE) == null
                || items.effective(stack, Component.UNBREAKABLE) != null
                || !(items.effective(stack, Component.DAMAGE) instanceof NumberValue d) || d.value() <= 0;
    }

    private boolean fits(Stack stack) {
        return stack != null && !items.item(stack.item()).key().endsWith("shulker_box");
    }

    private static LinkedHashMap<Component, Value> changes(Stack stack) {
        var out = new LinkedHashMap<Component, Value>();
        for (Change c : stack.patch()) out.put(c.component(), c.value());
        return out;
    }

    private boolean same(Stack a, Stack b) {
        if (a.item() != b.item()) return false;
        for (Component c : Component.values()) if (!Objects.equals(items.effective(a, c), items.effective(b, c))) return false;
        return true;
    }

    public List<Stack> contents(Stack bundle) {
        return items.effective(bundle, Component.BUNDLE_CONTENTS) instanceof BundleValue b ? b.contents() : List.of();
    }

    /** Empty means a nested contents weight could not be represented. */
    public Optional<Weight> itemWeight(Stack stack) {
        return itemWeight(stack, 0);
    }

    private Optional<Weight> itemWeight(Stack stack, int depth) {
        if (depth > 64) return Optional.empty();
        if (items.effective(stack, Component.BUNDLE_CONTENTS) instanceof BundleValue b) {
            Optional<Weight> nested = contentWeight(b.contents(), depth + 1);
            return nested.map(w -> w.add(new Weight(1, 16)));
        }
        if (items.effective(stack, Component.BEES) instanceof HiveOccupants h && !h.bees().isEmpty()) return Optional.of(Weight.ONE);
        return Optional.of(new Weight(1, Math.max(1, maximum(stack))));
    }

    public Optional<Weight> contentWeight(List<Stack> contents) { return contentWeight(contents, 0); }

    private Optional<Weight> contentWeight(List<Stack> contents, int depth) {
        Weight total = Weight.ZERO;
        try {
            for (Stack stack : contents) {
                Optional<Weight> one = itemWeight(stack, depth);
                if (one.isEmpty()) return Optional.empty();
                total = total.add(one.get().times(stack.count()));
            }
            return Optional.of(total);
        } catch (ArithmeticException overflow) { return Optional.empty(); }
    }

    public int mostToAdd(Weight held, Weight one) {
        if (one.numerator() == 0) throw new ArithmeticException("The fraction to divide by must not be zero.");
        if (held.compareTo(Weight.ONE) >= 0) return 0;
        Weight left = Weight.ONE.subtract(held);
        return Math.toIntExact((long)left.numerator() * one.denominator() / ((long)left.denominator() * one.numerator()));
    }

    private Stack withContents(Stack bundle, List<Stack> contents) {
        var patch = changes(bundle);
        var value = new BundleValue(contents);
        if (Objects.equals(items.item(bundle.item()).defaults().get(Component.BUNDLE_CONTENTS), value)) patch.remove(Component.BUNDLE_CONTENTS);
        else patch.put(Component.BUNDLE_CONTENTS, value);
        var entries = new ArrayList<Change>();
        patch.forEach((c, v) -> entries.add(new Change(c, v)));
        return new Stack(bundle.item(), bundle.count(), entries);
    }

    /** CAL-446/768: toggle the live pick, repairing unrepresentable contents weight.
     * Selection does not create a new stack on the valid path. Strict template failure
     * occurs before changing any stock (CAL-1243).
     */
    public record Selection(Stack stack,int picked) {}
    public Optional<Selection> select(Stack stack,int previous,int requested){
        if(stack==null||!(items.effective(stack,Component.BUNDLE_CONTENTS) instanceof BundleValue value))
            return Optional.empty();
        var contents=value.contents();
        if(contentWeight(contents).isEmpty())return Optional.of(new Selection(withContents(stack,List.of()),-1));
        for(var item:contents){
            int maximum=maximum(item);
            Value damage=items.effective(item,Component.MAX_DAMAGE);
            if(maximum>1&&damage!=null)throw new IllegalArgumentException("Item cannot be both damageable and stackable");
            if(item.count()<1||item.count()>maximum)
                throw new IllegalArgumentException("Item stack with stack size of "+item.count()+" was larger than maximum: "+maximum);
            if(damage instanceof NumberValue max&&items.effective(item,Component.UNBREAKABLE)==null
                    &&items.effective(item,Component.DAMAGE) instanceof NumberValue used&&used.value()>=max.value())
                throw new IllegalArgumentException("Item stack damage "+max.value()+" was equal to or greater than maximum: "+max.value());
        }
        int picked=requested!=previous&&requested>=0&&requested<contents.size()?requested:-1;
        return Optional.of(new Selection(stack,picked));
    }

    public record Insertion(Stack bundle, Stack remainder, int moved) {}
    public record Removal(Stack bundle, Stack removed) {}

    private static Stack count(Stack stack, int count) {
        return count <= 0 ? null : new Stack(stack.item(), count, stack.patch());
    }

    /** Inserts from the front, merging with the first matching stack when it is stackable. */
    public Insertion insert(Stack bundle, Stack source) {
        if (bundle == null || source == null || !fits(source) || items.effective(bundle, Component.BUNDLE_CONTENTS) == null)
            return new Insertion(bundle, source, 0);
        List<Stack> old = contents(bundle);
        Weight held = contentWeight(old).orElse(Weight.ZERO);
        // Vanilla discards an unrepresentable contents weight when making its mutable view.
        var list = new ArrayList<>(contentWeight(old).isPresent() ? old : List.<Stack>of());
        Optional<Weight> one = itemWeight(source);
        if (one.isEmpty()) return new Insertion(bundle, source, 0);
        int moved = Math.min(source.count(), mostToAdd(held, one.get()));
        if (moved <= 0) return new Insertion(bundle, source, 0);
        Stack inserted = count(source, moved);
        if (stackable(source)) {
            for (int i = 0; i < list.size(); i++) {
                Stack existing = list.get(i);
                if (same(existing, source)) {
                    list.remove(i);
                    inserted = count(existing, existing.count() + moved);
                    break;
                }
            }
        }
        list.addFirst(inserted);
        return new Insertion(withContents(bundle, list), count(source, source.count() - moved), moved);
    }

    /** Removes the selected entry, or the first when the selection is absent or stale. */
    public Removal remove(Stack bundle, int selected) {
        List<Stack> old = contents(bundle);
        if (contentWeight(old).isEmpty()) return new Removal(withContents(bundle, List.of()), null);
        if (old.isEmpty()) return new Removal(bundle, null);
        var list = new ArrayList<>(old);
        Stack removed = list.remove(selected >= 0 && selected < list.size() ? selected : 0);
        return new Removal(withContents(bundle, list), removed);
    }

    /** Ephemeral selections travel with stacks through the inventory owner. */
    public interface Interaction {
        int cursorSelection();
        int slotSelection(int slot);
        void clearCursorSelection();
        void clearSlotSelection(int slot);
        default void sound(String event, boolean audible) {}
        default boolean fitsContainerItems(Stack stack, int slot) { return true; }
        /** A virtual directional slot handles its bundle as a whole item, never as a mutable contents owner. */
        default boolean slotContentsOpen(int slot) { return true; }
        /** A shut empty slot must not remove/reinsert a selected carried item and reorder the bundle. */
        default boolean cursorContentsMayEnter(int slot) { return true; }
    }

    /**
     * Handles a pickup override. Null asks the menu to continue with ordinary pickup.
     * The caller supplies the same slot permissions and selection state used by the menu.
     */
    public InventoryMenu.ActionOutcome pickup(InventoryMenu.World<Stack> world, Interaction interaction,
                                               int slot, boolean primary) {
        Stack here = world.slot(slot), cursor = world.carried();
        if (isBundle(cursor) && (primary && here != null || !primary && here == null)) {
            if (primary) {
                if (!fits(here) || !interaction.fitsContainerItems(here, slot)) {
                    interaction.sound("item.bundle.insert_fail", false);
                    return InventoryMenu.ActionOutcome.DONE;
                }
                if (!world.mayPickup(slot)) return InventoryMenu.ActionOutcome.DONE;
                Insertion result = insert(cursor, here);
                if (result.moved() > 0) {
                    world.setSlot(slot, result.remainder());
                    world.taken(slot, count(here, result.moved()));
                }
                world.setCarried(result.bundle());
                interaction.sound(result.moved() > 0 ? "item.bundle.insert" : "item.bundle.insert_fail", result.moved() > 0);
            } else {
                if (!interaction.cursorContentsMayEnter(slot)) return null;
                Removal result = remove(cursor, interaction.cursorSelection());
                Stack removed = result.removed();
                Stack kept = result.bundle();
                if (removed != null) {
                    int moved = world.mayPlace(slot, removed)
                            ? Math.min(removed.count(), Math.min(maximum(removed), world.slotMaximum(slot, removed))) : 0;
                    if (moved > 0) world.setSlot(slot, count(removed, moved));
                    if (moved < removed.count()) kept = insert(kept, count(removed, removed.count() - moved)).bundle();
                    else interaction.sound("item.bundle.remove_one", true);
                    interaction.clearCursorSelection();
                }
                world.setCarried(kept);
            }
            world.changed(slot);
            return InventoryMenu.ActionOutcome.DONE;
        }
        if (!isBundle(here) || !interaction.slotContentsOpen(slot)) return null;
        if (primary && cursor == null || !primary && cursor != null) {
            interaction.clearSlotSelection(slot);
            return null;
        }
        boolean allowed = world.mayPickup(slot) && world.mayPlace(slot, here);
        if (primary) {
            int moved = 0;
            if (allowed && interaction.fitsContainerItems(cursor, slot)) {
                Insertion result = insert(here, cursor);
                moved = result.moved();
                world.setSlot(slot, result.bundle());
                if (moved > 0) world.setCarried(result.remainder());
            }
            interaction.sound(moved > 0 ? "item.bundle.insert" : "item.bundle.insert_fail", moved > 0);
        } else if (allowed) {
            Removal result = remove(here, interaction.slotSelection(slot));
            if (result.removed() != null) {
                world.setCarried(result.removed());
                interaction.clearSlotSelection(slot);
                interaction.sound("item.bundle.remove_one", true);
            }
            world.setSlot(slot, result.bundle());
        }
        world.changed(slot);
        return InventoryMenu.ActionOutcome.DONE;
    }
}
