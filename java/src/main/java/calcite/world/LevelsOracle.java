package calcite.world;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Rig adapter for ordered level propagation; does not own any world or server state. */
public final class LevelsOracle {
    private LevelsOracle() {}

    private static final class Levels implements ChunkLevelTracker.LevelStore {
        final LongLevelMap map = new LongLevelMap();
        final int unset;
        final int keepBelow;
        final DataOutputStream out;

        Levels(int unset, int keepBelow, DataOutputStream out) {
            this.unset = unset;
            this.keepBelow = keepBelow;
            this.out = out;
        }

        @Override public int level(long chunk) { return map.getOrDefault(chunk, unset); }

        @Override public void setLevel(long chunk, int level) {
            try {
                out.writeByte(1);
                out.writeLong(chunk);
                out.writeInt(level);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            keep(chunk, level);
        }

        void keep(long chunk, int level) {
            if (level >= keepBelow) map.remove(chunk);
            else map.put(chunk, level);
        }

        void dump() {
            try {
                out.writeInt(map.size());
                map.forEach((chunk, level) -> {
                    try {
                        out.writeLong(chunk);
                        out.writeInt(level);
                    } catch (IOException e) {
                        throw new UncheckedIOException(e);
                    }
                });
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    }

    public static byte[] run(Map<String, Object> input) throws IOException {
        if (!(input.get("ops") instanceof List<?> ops)) throw new IllegalArgumentException("ops must be an array");
        var tracker = new ChunkLevelTracker(number(input.get("level_count"), "level_count"));
        int noSource = number(input.get("no_source"), "no_source");
        var buffer = new ByteArrayOutputStream();
        var out = new DataOutputStream(buffer);
        var levels = new Levels(number(input.get("unset"), "unset"), number(input.get("keep_below"), "keep_below"), out);
        var sources = new HashMap<Long, Integer>();
        for (int i = 0; i < ops.size(); i++) {
            if (!(ops.get(i) instanceof List<?> op) || op.isEmpty() || !(op.getFirst() instanceof String name)) {
                throw new IllegalArgumentException("operation " + i + " must be a non-empty array named by a string");
            }
            switch (name) {
                case "source" -> {
                    expect(op, i, 3);
                    sources.put(chunk(op, i), arg(op, i, 3));
                    out.writeByte(0);
                }
                case "unsource" -> {
                    expect(op, i, 2);
                    sources.remove(chunk(op, i));
                    out.writeByte(0);
                }
                case "set" -> {
                    expect(op, i, 3);
                    levels.keep(chunk(op, i), arg(op, i, 3));
                    out.writeByte(0);
                }
                case "update" -> {
                    expect(op, i, 4);
                    if (!(op.get(4) instanceof Boolean onlyDecreased)) {
                        throw new IllegalArgumentException("operation " + i + "'s argument 4 must be a boolean");
                    }
                    tracker.update(chunk(op, i), arg(op, i, 3), onlyDecreased, levels);
                    out.writeByte(0);
                }
                case "run" -> {
                    expect(op, i, 1);
                    int left = tracker.runUpdates(arg(op, i, 1), levels, key -> sources.getOrDefault(key, noSource));
                    out.writeByte(0);
                    out.writeInt(left);
                }
                case "dump" -> {
                    expect(op, i, 0);
                    out.writeByte(0);
                    out.writeBoolean(tracker.hasWork());
                    out.writeInt(tracker.queueSize());
                    levels.dump();
                }
                default -> throw new IllegalArgumentException("operation " + i + ": unknown operation " + name);
            }
        }
        return buffer.toByteArray();
    }

    private static int number(Object value, String label) {
        if (!(value instanceof Long n) || n < Integer.MIN_VALUE || n > Integer.MAX_VALUE) {
            throw new IllegalArgumentException(label + " must be a 32-bit integer");
        }
        return n.intValue();
    }
    private static int arg(List<?> op, int index, int at) {
        return number(op.get(at), "operation " + index + "'s argument " + at);
    }
    private static long chunk(List<?> op, int index) {
        return ChunkLevelTracker.pack(arg(op, index, 1), arg(op, index, 2));
    }
    private static void expect(List<?> op, int index, int count) {
        if (op.size() != count + 1) {
            throw new IllegalArgumentException("operation " + index + ": " + op.getFirst() + " takes " + count + " arguments");
        }
    }
}
