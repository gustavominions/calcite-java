package calcite.game;

import calcite.wire.NbtCodec.*;
import java.util.UUID;

/** UUIDUtil's four-integer entity reference, including partial reads of longer arrays. */
public final class EntityUuids {
    private EntityUuids() {}

    public static UUID read(Tag tag) {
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

    static IntArrayTag tag(UUID uuid) {
        long high = uuid.getMostSignificantBits(), low = uuid.getLeastSignificantBits();
        return new IntArrayTag(new int[]{(int) (high >> 32), (int) high, (int) (low >> 32), (int) low});
    }
}
