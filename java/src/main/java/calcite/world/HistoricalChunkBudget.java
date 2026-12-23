package calcite.world;

// Defensive legacy save admission limits from Calcite D2646 (MIT).
import calcite.wire.NbtCodec.*;

/** Bound the work of historical transforms before producing expanded save records. */
final class HistoricalChunkBudget {
    private HistoricalChunkBudget() {}

    static void before(CompoundTag root, int from, int to) {
        if (from >= 2832 || to <= from) return;
        if (!(root.children().get("Level") instanceof CompoundTag level)) return;
        if (!(level.children().get("Sections") instanceof ListTag sections)) return;
        require(sections.elements().size(), 256, "legacy chunk sections");
        if (from >= 1125) return;
        long beds = 0;
        for (int i = 0; i < sections.elements().size(); i++) {
            if (!(ChunkSidecarNbt.item(sections,i) instanceof CompoundTag section)) continue;
            Tag blocks = section.children().get("Blocks");
            if (blocks instanceof ByteArrayTag bytes) {
                for (byte block : bytes.value()) if ((block & 255) == 26) beds++;
            } else if (blocks instanceof ListTag list) {
                for (int j = 0; j < list.elements().size(); j++) {
                    Number n = ChunkSidecarNbt.number(ChunkSidecarNbt.item(list,j));
                    if (n != null && (n.intValue() & 255) == 26) beds++;
                }
            } else if (blocks instanceof IntArrayTag ints) {
                for (int block : ints.value()) if ((block & 255) == 26) beds++;
            } else if (blocks instanceof LongArrayTag longs) {
                for (long block : longs.value()) if ((block & 255) == 26) beds++;
            }
            require(beds,65536,"legacy chunk beds");
        }
    }

    static void beforeHeight(CompoundTag root) {
        if (!(root.children().get("Level") instanceof CompoundTag level)) return;
        if (level.children().get("CarvingMasks") instanceof CompoundTag masks)
            require(masks.children().size(),16,"legacy chunk carving masks");
        if (!(level.children().get("Sections") instanceof ListTag sections)) return;
        long extra = 0;
        for (int i = 0; i < sections.elements().size(); i++) {
            if (!(ChunkSidecarNbt.item(sections,i) instanceof CompoundTag section)) continue;
            if (!(section.children().get("Palette") instanceof ListTag palette)) continue;
            int entries = palette.elements().size();
            if (entries == 1) continue;
            int words = countWords(section.children().get("BlockStates"));
            require(words,1024,"legacy section storage");
            int estimated = words / 64;
            int expected = entries <= 1 ? 0 : 32 - Integer.numberOfLeadingZeros(entries - 1);
            if (estimated > expected) {
                extra += (1L << (estimated - 1)) + 1 - entries;
                require(extra,524288,"legacy chunk palette expansion");
            }
        }
    }

    private static int countWords(Tag tag) {
        return switch (tag) {
            case ByteArrayTag bytes -> bytes.value().length;
            case IntArrayTag ints -> ints.value().length;
            case LongArrayTag longs -> longs.value().length;
            case ListTag list -> numericListSize(list);
            case null, default -> 0;
        };
    }

    private static int numericListSize(ListTag list) {
        for (int i = 0; i < list.elements().size(); i++)
            if (ChunkSidecarNbt.number(ChunkSidecarNbt.item(list,i)) == null) return 0;
        return list.elements().size();
    }

    private static void require(long size, long limit, String subject) {
        if (size > limit) throw new HistoricalChunkLoadFailure(subject + " exceeds migration budget");
    }
}
