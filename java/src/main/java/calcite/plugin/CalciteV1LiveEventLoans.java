package calcite.plugin;

import calcite.wire.NbtCodec;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.LongFunction;
import java.util.function.Consumer;
import static calcite.wire.NbtCodec.*;

/** Per-handler loans. The owner retains the inventory, entity and clock authority. */
final class CalciteV1LiveEventLoans {
    private CalciteV1LiveEventLoans() {}

    private static class Fields implements CalciteV1Core.EventState {
        final CalciteV1Core.EventState fields;
        Fields(CalciteV1Core.EventState fields) { this.fields = fields; }
        @Override public byte[] input() { return fields.input(); }
        @Override public int eventId() { return fields.eventId(); }
        @Override public boolean canCancel() { return fields.canCancel(); }
        @Override public boolean hasMutableField() { return fields.hasMutableField(); }
        @Override public int cancel(boolean value) { return fields.cancel(value); }
        @Override public int cancelled() { return fields.cancelled(); }
        @Override public int set(String name, byte[] memory, long ptr, long length) {
            return fields.set(name, memory, ptr, length);
        }
    }

    /** Snapshot handle is unique to the callback. Slots are immutable wire snapshots. */
    static CalciteV1LiveEvents.Lend inventory(CalciteV1InventoryClick.SnapshotSequence sequence,
                                             List<Optional<CalciteV1ItemSnapshot>> slots) {
        Objects.requireNonNull(sequence);
        if (slots.size() > 256) throw new IllegalArgumentException("too many inventory slots");
        var snapshot = List.copyOf(slots);
        return fields -> new Inventory(fields, sequence.next(), snapshot);
    }

    private static final class Inventory extends Fields implements CalciteV1Core.EventInventory {
        private final long handle;
        private final List<Optional<CalciteV1ItemSnapshot>> slots;
        Inventory(CalciteV1Core.EventState fields, long handle, List<Optional<CalciteV1ItemSnapshot>> slots) {
            super(fields);
            this.handle = handle;
            this.slots = slots;
        }
        @Override public long snapshot() { return handle; }
        @Override public int size() { return slots.size(); }
        @Override public byte[] item(int slot) {
            return slots.get(slot).map(CalciteV1ItemSnapshot::wire).orElseGet(() -> new byte[0]);
        }
        @Override public byte[] input() {
            try {
                if (!(NbtCodec.readNetwork(fields.input()) instanceof CompoundTag compound))
                    throw new IllegalArgumentException("inventory event requires a compound");
                var map = new HashMap<String, Tag>(compound.children());
                map.put("inventory", new LongTag(handle));
                return writeNetwork(new CompoundTag(map));
            } catch (IOException e) { throw new IllegalArgumentException("invalid inventory event", e); }
        }
    }

    /** The lookup must only return snapshots admitted by the owning region. */
    static CalciteV1LiveEvents.Lend entity(LongFunction<byte[]> lookup) {
        Objects.requireNonNull(lookup);
        return fields -> new Entity(fields, lookup);
    }
    private static final class Entity extends Fields implements CalciteV1Core.EventEntity {
        private final LongFunction<byte[]> lookup;
        Entity(CalciteV1Core.EventState fields, LongFunction<byte[]> lookup) {
            super(fields); this.lookup = lookup;
        }
        @Override public byte[] entitySnapshot(long raw) {
            byte[] bytes = lookup.apply(raw);
            return bytes == null ? null : bytes.clone();
        }
    }

    /**
     * Clock changes are emitted only for a successful handler. The coordinator applies them
     * at its tick barrier. A null view represents a phase without clock authority.
     */
    static CalciteV1LiveEvents.Lend clocks(CalciteV1TickClock.ClockView view,
                                           Consumer<List<CalciteV1TickClock.TimeChange>> accept) {
        Objects.requireNonNull(accept);
        return new CalciteV1LiveEvents.Lend() {
            @Override public CalciteV1Core.EventState bind(CalciteV1Core.EventState fields) {
                return new Clock(fields, view);
            }
            @Override public void finish(CalciteV1Core.EventState loan, boolean accepted) {
                var clock = (Clock)loan;
                if (accepted && !clock.changes.isEmpty()) accept.accept(List.copyOf(clock.changes));
            }
        };
    }
    private static final class Clock extends Fields implements CalciteV1Core.EventClock {
        private final CalciteV1TickClock.ClockView view;
        private final List<CalciteV1TickClock.TimeChange> changes = new ArrayList<>();
        Clock(CalciteV1Core.EventState fields, CalciteV1TickClock.ClockView view) {
            super(fields); this.view = view;
        }
        @Override public int proposeTime(long world, int ticks) {
            if (!new CalciteV1.Handle(world).isKind(CalciteV1WorldView.WORLD_KIND)) return -2;
            if (ticks < 0) return -1;
            if (view == null || view.readOnly()) return CalciteV1.WRONG_PHASE;
            Boolean supported = view.support().get(world);
            if (supported == null) return -3;
            if (!supported) return CalciteV1.UNSUPPORTED;
            if (changes.size() >= (8 * 1_048_576) / 304) return -15;
            changes.add(new CalciteV1TickClock.TimeChange(world, ticks));
            return 0;
        }
    }
}
