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
                EntityNumbers.shortOr(fields.get("PickupDelay"), 0), uuid(fields.get("Owner")), uuid(fields.get("Thrower")));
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
        if (thrower != null) entity.put("Thrower", uuidTag(thrower));
        if (owner != null) entity.put("Owner", uuidTag(owner));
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

    public void discard() { removed = true; }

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

    private static UUID uuid(Tag tag) {
        var values = new int[4];
        switch (tag) {
            case IntArrayTag array -> {
                int[] ints = array.value();
                if (ints.length < 4) return null;
                System.arraycopy(ints, 0, values, 0, 4);
            }
            case ByteArrayTag array -> {
                byte[] bytes = array.value();
                if (bytes.length < 4) return null;
                for (int i = 0; i < 4; i++) values[i] = bytes[i];
            }
            case LongArrayTag array -> {
                long[] longs = array.value();
                if (longs.length < 4) return null;
                for (int i = 0; i < 4; i++) values[i] = (int) longs[i];
            }
            case ListTag list -> {
                if (list.elements().size() < 4) return null;
                int i = 0;
                for (Tag child : list.elements()) {
                    if (child instanceof CompoundTag compound && compound.children().size() == 1
                            && compound.children().containsKey("")) child = compound.children().get("");
                    Integer value = switch (child) {
                        case ByteTag v -> (int) v.value();
                        case ShortTag v -> (int) v.value();
                        case IntTag v -> v.value();
                        case LongTag v -> (int) v.value();
                        case FloatTag v -> (int) v.value();
                        case DoubleTag v -> (int) v.value();
                        default -> null;
                    };
                    if (value == null) return null;
                    if (i < 4) values[i++] = value;
                }
            }
            case null, default -> { return null; }
        }
        return new UUID(pair(values[0], values[1]), pair(values[2], values[3]));
    }

    private static long pair(int high, int low) {
        return (long) high << 32 | Integer.toUnsignedLong(low);
    }

    private static IntArrayTag uuidTag(UUID uuid) {
        long high = uuid.getMostSignificantBits(), low = uuid.getLeastSignificantBits();
        return new IntArrayTag(new int[]{(int) (high >> 32), (int) high, (int) (low >> 32), (int) low});
    }
}
