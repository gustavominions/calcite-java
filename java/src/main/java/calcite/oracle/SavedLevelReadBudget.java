package calcite.oracle;

import calcite.wire.NbtCodec.*;

import java.util.List;

/** Heap charges of the bounded NBT reread in the final level.dat migration. */
final class SavedLevelReadBudget {
    private static final long QUOTA = 2L << 20;
    private long used;

    static void check(CompoundTag root) {
        new SavedLevelReadBudget().read(root);
    }

    private void charge(long size) {
        if (used + size > QUOTA)
            throw new FileFixReadFailure("net.minecraft.nbt.NbtAccounterException: Tried to read NBT tag that was too big"
                    + "; tried to allocate: " + used + " + " + size + " bytes where max allowed: " + QUOTA, List.of());
        used += size;
    }

    private void read(Tag tag) {
        switch (tag) {
            case End ignored -> charge(8);
            case ByteTag ignored -> charge(9);
            case ShortTag ignored -> charge(10);
            case IntTag ignored -> charge(12);
            case LongTag ignored -> charge(16);
            case FloatTag ignored -> charge(12);
            case DoubleTag ignored -> charge(16);
            case ByteArrayTag bytes -> { charge(24); charge(bytes.value().length); }
            case IntArrayTag ints -> { charge(24); charge(4L * ints.value().length); }
            case LongArrayTag longs -> { charge(24); charge(8L * longs.value().length); }
            case StringTag text -> { charge(36); charge(2L * text.value().length()); }
            case ListTag list -> {
                charge(36);
                charge(4L * list.elements().size());
                list.elements().forEach(this::read);
            }
            case CompoundTag compound -> {
                charge(48);
                WorldFolderPlayers.fresh(compound.children()).forEach((name, value) -> {
                    charge(28);
                    charge(2L * name.length());
                    read(value);
                    charge(36);
                });
            }
        }
    }
}
