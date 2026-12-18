package calcite.game;

import java.util.ArrayDeque;
import java.util.Objects;
import java.util.function.Consumer;

/** Bounded-generation FIFO for plugin effects from world/level_queue.calx. Owner-thread only. */
public final class LevelQueue<T> {
    public static final int MAX_GENERATION = 512;
    public enum Kind { CALLBACK, BLOCK_ENTITY_TICK, SET_BLOCK, ENTITY }
    public record Entry<T>(int generation, Kind kind, T payload) {}
    public record Skipped(long other, long setBlocks) {}

    private final ArrayDeque<Entry<T>> entries = new ArrayDeque<>();
    private int generation;
    private int skipped, skippedSets;
    private boolean draining;

    public boolean add(Kind kind, T payload) {
        Objects.requireNonNull(kind);
        Objects.requireNonNull(payload);
        if (generation > MAX_GENERATION) {
            if (kind == Kind.SET_BLOCK) skippedSets++;
            else skipped++;
            return false;
        }
        entries.addLast(new Entry<>(generation, kind, payload));
        return true;
    }

    /** Work added by a handler goes to the end at its parent's generation plus one. */
    public void drain(Consumer<Entry<T>> handler) {
        Objects.requireNonNull(handler);
        if (draining) throw new IllegalStateException("Recursive drain would change generation order");
        draining = true;
        try {
            Entry<T> entry;
            while ((entry = entries.pollFirst()) != null) {
                generation = entry.generation() + 1;
                handler.accept(entry);
            }
        } finally {
            generation = 0;
            draining = false;
        }
    }

    public int size() { return entries.size(); }
    public boolean waiting() { return !entries.isEmpty() || skipped != 0 || skippedSets != 0; }

    public Skipped takeSkipped() {
        var result = new Skipped(Integer.toUnsignedLong(skipped), Integer.toUnsignedLong(skippedSets));
        skipped = skippedSets = 0;
        return result;
    }
}
