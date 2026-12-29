package calcite.game;

// Port of pinned Calcite world.item_entity and world.entities, distributed under MIT.
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** Item-specific state for a loose stack. The entity store owns motion, block effects and tick order. */
public final class DroppedItem {
    public static final int LIFETIME = 6000;
    public static final int INFINITE_PICKUP_DELAY = 32767;
    public static final int INFINITE_LIFETIME = -32768;

    public interface Stacks {
        int maximum(CompoundTag stack);
        boolean sameItemAndComponents(CompoundTag a, CompoundTag b);
    }

    public enum Merge { NONE, INTO_THIS, INTO_NEIGHBOR }

    private CompoundTag stack;
    private int ticks, age, pickupDelay, health;
    private final UUID owner, thrower;
    private boolean removed, stackChanged;

    /** The item stack has already passed the registry's ItemStack codec. Null means no stack. */
    public static DroppedItem read(CompoundTag entity, CompoundTag stack) {
        var fields = entity.children();
        var item = new DroppedItem(stack, EntityNumbers.shortOr(fields.get("Health"), 5), EntityNumbers.shortOr(fields.get("Age"), 0),
                EntityNumbers.shortOr(fields.get("PickupDelay"), 0), EntityUuids.read(fields.get("Owner")), EntityUuids.read(fields.get("Thrower")));
        item.stackChanged = true;
        return item;
    }

    public DroppedItem(CompoundTag stack, int health, int age, int pickupDelay, UUID owner, UUID thrower) {
        this.stack = stack == null ? new CompoundTag(Map.of()) : stack;
        this.health = health;
        this.age = age;
        this.pickupDelay = pickupDelay;
        this.owner = owner;
        this.thrower = thrower;
        this.stackChanged = !isEmpty();
    }

    /** Appends the item fields after the caller's shared entity fields, in the original save order. */
    public void saveFields(Map<String, Tag> entity) {
        entity.put("Health", new ShortTag((short) health));
        entity.put("Age", new ShortTag((short) age));
        entity.put("PickupDelay", new ShortTag((short) pickupDelay));
        if (thrower != null) entity.put("Thrower", EntityUuids.tag(thrower));
        if (owner != null) entity.put("Owner", EntityUuids.tag(owner));
        if (!isEmpty()) entity.put("Item", stack);
    }

    public CompoundTag stack() { return stack; }
    public int age() { return age; }
    public int pickupDelay() { return pickupDelay; }
    public int health() { return health; }
    public UUID owner() { return owner; }
    public UUID thrower() { return thrower; }
    public boolean removed() { return removed; }
    public boolean stackChanged() { return stackChanged; }
    public void clearStackChanged() { stackChanged = false; }

    public int count() {
        return stack.children().get("count") instanceof IntTag count ? count.value() : 1;
    }

    public boolean isEmpty() {
        return count() <= 0 || !(stack.children().get("id") instanceof StringTag id)
                || id.value().equals("minecraft:air");
    }

    /** Native item entity contents SlotAccess.set. Empty retires on the next body turn. */
    public void replaceStack(CompoundTag next) {
        stack = next == null ? new CompoundTag(Map.of()) : next;
        stackChanged = true;
    }

    public void discard() { removed = true; }

    /** Only callers who have already proved ordinary vanilla item damage,
     * no invulnerability or resistance, may apply these whole health points.
     * The item store owns all retirement and event consequences. */
    public void hurtOrdinary(int points) {
        if(points<0)throw new IllegalArgumentException("negative item damage");
        if(removed)return;
        if(points>=health){health=0;discard();}
        else health-=points;
    }

    /** Starts a scheduled item tick. False means there is no stack to move. */
    public boolean beginTick() {
        if (removed) return false;
        ticks++;
        if (isEmpty()) discard();
        return !removed;
    }

    /** After shared entity updates, and before the move and the hopper pause. */
    public void beforeMove() {
        if (pickupDelay > 0 && pickupDelay != INFINITE_PICKUP_DELAY) pickupDelay--;
    }

    /** The pre-move position is after portal travel; a block-coordinate change selects the short interval. */
    public boolean mergeDue(Vec3 before, Vec3 after, int stackMaximum) {
        boolean changedBlock = Math.floor(before.x()) != Math.floor(after.x())
                || Math.floor(before.y()) != Math.floor(after.y())
                || Math.floor(before.z()) != Math.floor(after.z());
        return ticks % (changedBlock ? 2 : 40) == 0 && canMerge(stackMaximum);
    }

    /** Called only when the item is still in the store after hopper and neighbor processing. */
    public void finishTick(Runnable afterAging) {
        if (age != INFINITE_LIFETIME) age++;
        afterAging.run();
        if (age >= LIFETIME) discard();
    }

    public boolean canPlayerPickUp(UUID player) {
        return !removed && pickupDelay == 0 && (owner == null || owner.equals(player));
    }

    public boolean canMerge(int max) {
        return !removed && pickupDelay != INFINITE_PICKUP_DELAY && age != INFINITE_LIFETIME
                && age < LIFETIME && count() < max;
    }

    /** Applies one already-discovered pair; the caller supplies candidates in entity-section order. */
    public Merge mergeWith(DroppedItem other, Stacks stacks) {
        if (other == this || !Objects.equals(owner, other.owner)) return Merge.NONE;
        int theirMax = stacks.maximum(other.stack);
        int ourCount = count(), theirCount = other.count();
        if (!canMerge(stacks.maximum(stack)) || !other.canMerge(theirMax) || theirCount + ourCount > theirMax
                || !stacks.sameItemAndComponents(stack, other.stack)) return Merge.NONE;
        if (theirCount < ourCount) {
            takeFrom(other, stacks);
            return Merge.INTO_THIS;
        }
        other.takeFrom(this, stacks);
        return Merge.INTO_NEIGHBOR;
    }

    private void takeFrom(DroppedItem source, Stacks stacks) {
        int ours = count(), theirs = source.count();
        int moving = Math.min(Math.min(stacks.maximum(stack), 64) - ours, theirs);
        setCount(ours + moving);
        stackChanged = true;
        source.setCount(theirs - moving);
        pickupDelay = Math.max(pickupDelay, source.pickupDelay);
        age = Math.min(age, source.age);
        if (source.isEmpty()) source.discard();
    }

    /** Changes the stack's existing count without marking its tracked value dirty, as shrink does. */
    public void setCount(int count) {
        var fields = new LinkedHashMap<>(stack.children());
        fields.put("count", new IntTag(count));
        stack = new CompoundTag(fields);
    }
}
