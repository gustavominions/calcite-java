package calcite.plugin;

import calcite.runtime.RegionScheduler;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import static calcite.wire.NbtCodec.*;

/** Detached inventory_click rehearsal and one-call immutable inventory snapshot. */
public final class CalciteV1InventoryClick {
    private static final int EVENT = 19, INVENTORY_KIND = 5, NOT_FOUND = -9, DENIED = -10;
    private static final int MAX_STEPS = 512, MAX_SLOTS = 256, MAX_MEMORY = 4096;
    private static final long SERIAL_MASK = 0x7f_ffff_ffff_ffffL;
    private static final byte[] EMPTY = new byte[0];
    private CalciteV1InventoryClick() {}

    /** Host-owned sequence shared by rehearsals, not supplied by a plugin or tied to a connection. */
    public static final class SnapshotSequence {
        private final AtomicLong serial;
        public SnapshotSequence(long previous) { serial = new AtomicLong(previous & SERIAL_MASK); }
        long next() {
            long next = serial.updateAndGet(prior -> (prior + 1L) & SERIAL_MASK);
            return CalciteV1.Handle.make(INVENTORY_KIND, next, ((int) (next >>> 32)) | 0x80_0000).raw();
        }
    }

    public enum Action {
        PICKUP(0), QUICK_MOVE(1), SWAP(2), CLONE(3), THROW(4), QUICK_CRAFT(5), PICKUP_ALL(6);
        private final int wire;
        Action(int wire) { this.wire = wire; }
    }

    /** Trusted canonical serialized metadata, not a decoded or game-authorized inventory object. */
    public static final class Stack {
        private final CalciteV1ItemSnapshot value;
        public Stack(byte[] wire) { value = new CalciteV1ItemSnapshot(wire); }
    }

    public record Input(int slot, int button, Action action, Optional<Stack> carried, List<Optional<Stack>> slots) {
        public Input {
            Objects.requireNonNull(action);
            Objects.requireNonNull(carried);
            if (slots.size() > MAX_SLOTS) throw new IllegalArgumentException("too many snapshot slots");
            slots = List.copyOf(slots);
        }
    }

    /**
     * One inert ABI call. Only inventory snapshot and event read/cancel/readonly-probe calls
     * are allowed. A self handle can be substituted at arg 0 for snapshot functions.
     */
    public record Probe(int id, boolean selfInventory, byte[] memory, long... args) {
        public Probe {
            boolean inventory = id >= 68 && id <= 70;
            if (memory.length > MAX_MEMORY || args.length > 4 || (selfInventory && (!inventory || args.length == 0))
                    || (!inventory && id != 6 && id != 75 && id != 76 && id != 77 && id != 135))
                throw new IllegalArgumentException("inventory rehearsal probe bound or ABI");
            memory = memory.clone();
            args = args.clone();
        }
        @Override public byte[] memory() { return memory.clone(); }
        @Override public long[] args() { return args.clone(); }
    }

    public record Observation(int result, byte[] memory) {
        public Observation { memory = memory.clone(); }
        @Override public byte[] memory() { return memory.clone(); }
    }

    /** Snapshot is a diagnostic wire value; no live object or usable grant leaves this replay. */
    public record Outcome(long target, long snapshot, int status, boolean cancelled, List<Observation> observations) {
        public Outcome { observations = List.copyOf(observations); }
    }

    public static Outcome replay(RegionScheduler.Turn<?> turn, CalciteV1ChunkView.World world,
                                 CalciteV1PlayerView directory, long subject, Input original, SnapshotSequence sequence,
                                 boolean initiallyCancelled, CalciteV1EventRegistration.Plan committed,
                                 CalciteV1JoinQuit.Priority priority, CalciteV1.Invocation invocation,
                                 List<Probe> script, int returned) {
        var token = Objects.requireNonNull(invocation).token();
        if (token.raw() == 0 || token.inLoad() || token.scope() != CalciteV1.Scope.REGION.code())
            throw new IllegalArgumentException("inventory click requires a non-load region invocation");
        var region = CalciteV1AdmissionView.Region.forTurn(turn, world);
        var player = Objects.requireNonNull(directory).session(CalciteV1.Scope.REGION.code(), subject);
        if (player == null || player.departing() || !region.owns(player))
            throw new IllegalArgumentException("inventory click subject not lent by this owning region");
        if (script.size() > MAX_STEPS) throw new IllegalArgumentException("too many inventory click probes");
        script = List.copyOf(script);
        Objects.requireNonNull(original);
        long target = CalciteV1EventRegistration.target(EVENT, priority, committed.eventMasks().getOrDefault((long) EVENT, 0));
        long snapshot = Objects.requireNonNull(sequence).next();
        var stage = new State(subject, snapshot, original, initiallyCancelled, priority != CalciteV1JoinQuit.Priority.OBSERVE);
        var results = new ArrayList<Observation>(script.size());
        try (var core = new CalciteV1Core(invocation, committed.plugin(), stage.input, EMPTY, null, null, null,
                directory, new CalciteV1AdmissionView(region, null), false, stage)) {
            for (var probe : script) {
                byte[] memory = probe.memory();
                long[] args = probe.args();
                if (probe.selfInventory()) args[0] = snapshot;
                results.add(new Observation(core.dispatch(probe.id(), token, memory, args), memory));
            }
        }
        return new Outcome(target, snapshot, returned, returned < 0 ? initiallyCancelled : stage.cancelled, results);
    }

    private static final class State implements CalciteV1Core.EventInventory {
        private final long snapshot;
        private final List<Optional<Stack>> slots;
        private final byte[] input;
        private final boolean writable;
        private boolean cancelled;

        State(long subject, long snapshot, Input original, boolean initial, boolean writable) {
            this.snapshot = snapshot;
            this.slots = original.slots();
            this.input = frame(subject, snapshot, original);
            this.cancelled = initial;
            this.writable = writable;
        }

        @Override public byte[] input() { return input; }
        @Override public long snapshot() { return snapshot; }
        @Override public int size() { return slots.size(); }
        @Override public byte[] item(int slot) {
            var stack = slots.get(slot).orElse(null);
            return stack == null ? EMPTY : stack.value.wire();
        }
        @Override public boolean canCancel() { return writable; }
        @Override public int cancel(boolean requested) {
            if (!canCancel()) return DENIED;
            cancelled = requested;
            return CalciteV1.OK;
        }
        @Override public int cancelled() { return cancelled ? 1 : 0; }
        @Override public int set(String name, byte[] memory, long ptr, long length) {
            return switch (name) {
                case "player", "slot", "button", "action", "inventory", "carried" -> DENIED;
                default -> NOT_FOUND;
            };
        }
    }

    private static byte[] frame(long player, long snapshot, Input original) {
        // Pinned JavaHashMap bucket order; button precedes carried within bucket zero.
        var fields = new LinkedHashMap<String, Tag>();
        fields.put("button", new IntTag(original.button()));
        original.carried().ifPresent(item -> fields.put("carried", item.value.tag()));
        fields.put("action", new IntTag(original.action().wire));
        fields.put("slot", new IntTag(original.slot()));
        fields.put("inventory", new LongTag(snapshot));
        fields.put("player", new LongTag(player));
        try { return writeNetwork(new CompoundTag(fields)); }
        catch (IOException impossible) { throw new IllegalStateException("bounded click frame", impossible); }
    }
}
