package calcite.world;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.CRC32C;

/** Record selection for one ordinary saver journal. The owner advances it only after a durable append. */
final class StockRescueJournalBatch {
    record Entry(String key, long tick, byte[] payload, long generation, boolean force) {
        Entry { payload = payload.clone(); }
        @Override public byte[] payload() { return payload.clone(); }
    }

    private record Last(int size, long checksum, long generation) {}

    static final class Pending {
        private final StockRescueJournalBatch owner;
        private final long sequence;
        private final byte[] bytes;
        private final Map<String, Last> selected;

        private Pending(StockRescueJournalBatch owner, long sequence, byte[] bytes, Map<String, Last> selected) {
            this.owner = owner;
            this.sequence = sequence;
            this.bytes = bytes;
            this.selected = selected;
        }

        byte[] bytes() { return bytes.clone(); }
    }

    private final Map<String, Last> written = new LinkedHashMap<>();
    private long sequence;
    private Pending pending;

    Pending prepare(long tick, List<Entry> records) {
        if (pending != null) throw new IllegalStateException("journal append already prepared");
        var changes = new LinkedHashMap<String, Last>();
        var keep = new ArrayList<RescueJournalFrames.Record>();
        var crc = new CRC32C();
        for (Entry entry : records) {
            crc.reset();
            crc.update(entry.payload, 0, entry.payload.length);
            var candidate = new Last(entry.payload.length, crc.getValue(), entry.generation);
            var previous = changes.get(entry.key);
            if (previous == null) previous = written.get(entry.key);
            if (previous != null && !entry.force && previous.size == candidate.size
                    && previous.checksum == candidate.checksum
                    && Long.compareUnsigned(previous.generation, candidate.generation) >= 0
                    && !RescueJournalPlan.entityRecord(entry.key)) continue;
            changes.put(entry.key, candidate);
            keep.add(new RescueJournalFrames.Record(1, entry.tick, entry.key, entry.payload));
        }
        if (keep.isEmpty()) return null;
        if (sequence == -1L) throw new IllegalStateException("journal sequence exhausted");
        long next = sequence + 1;
        var bytes = RescueJournalFrames.frame(new RescueJournalFrames.Batch(next, tick, keep));
        pending = new Pending(this, next, bytes, changes);
        return pending;
    }

    void appended(Pending batch) {
        requirePending(batch);
        written.putAll(batch.selected);
        sequence = batch.sequence;
        pending = null;
    }

    /** Discard preparation only. A partial write still needs the owner's recovery procedure. */
    void discard(Pending batch) {
        requirePending(batch);
        pending = null;
    }

    private void requirePending(Pending batch) {
        if (batch == null || pending != batch || batch.owner != this)
            throw new IllegalArgumentException("not the pending journal batch");
    }
}
