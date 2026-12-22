package calcite.plugin;

import calcite.runtime.RegionScheduler;
import calcite.wire.PacketReader;
import calcite.world.BlockPos;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.regex.Pattern;
import static calcite.wire.NbtCodec.*;

/** Detached single-call block_break rehearsal for a bounded, registryless simple spill snapshot. */
public final class CalciteV1BlockBreak {
    private static final int EVENT = 14, BAD_ARGUMENT = -1, NOT_FOUND = -9, DENIED = -10, BAD_LAYOUT = -14;
    private static final int MAX_STEPS = 512, MAX_BYTES = 4096, MAX_DROPS = 32, MAX_KEY = 64;
    private static final Limits PROBE_LIMITS = new Limits(32, 512, MAX_BYTES, 512);
    private static final Pattern ITEM_NAME = Pattern.compile("[a-z0-9_.-]+:[a-z0-9_/.-]+");
    private CalciteV1BlockBreak() {}

    public enum Phase {
        PROJECTED(true, false, false), LATE(false, false, false),
        LATE_DROPS_FIXED(false, true, false), LATE_XP_FIXED(false, false, true), LATE_BOTH_FIXED(false, true, true);

        final boolean cancellable, fixedDrops, fixedXp;
        Phase(boolean cancellable, boolean fixedDrops, boolean fixedXp) {
            this.cancellable = cancellable;
            this.fixedDrops = fixedDrops;
            this.fixedXp = fixedXp;
        }
    }

    /** A trusted pre-existing stack snapshot; deliberately no data components or registry actions. */
    public record Stack(String id, int count) {
        public Stack {
            if (Objects.requireNonNull(id).length() > 128 || !ITEM_NAME.matcher(id).matches() || count < 1)
                throw new IllegalArgumentException("simple stack snapshot");
        }
    }

    /** Nonnegative original XP, exact state bits and the already prepared in-game spill. */
    public record Input(BlockPos pos, long state, int xp, List<Stack> drops) {
        public Input {
            Objects.requireNonNull(pos);
            if ((state & ~0xffff_ffffL) != 0 || xp < 0 || drops.size() > MAX_DROPS)
                throw new IllegalArgumentException("block break snapshot");
            drops = List.copyOf(drops);
        }
    }

    public sealed interface Step permits ReadInput, ReadCancelled, SetCancelled, SetField {}
    public record ReadInput() implements Step {}
    public record ReadCancelled() implements Step {}
    public record SetCancelled(long raw) implements Step {}
    public record SetField(String field, byte[] value) implements Step {
        public SetField {
            if (Objects.requireNonNull(field).length() > MAX_KEY
                    || field.getBytes(StandardCharsets.UTF_8).length > MAX_KEY || value.length > MAX_BYTES)
                throw new IllegalArgumentException("block break rehearsal field bound");
            value = value.clone();
        }
        @Override public byte[] value() { return value.clone(); }
    }
    public record Observation(int result, byte[] input) {
        public Observation { input = input.clone(); }
        @Override public byte[] input() { return input.clone(); }
    }

    /** PRESERVE means explicitly written back, not respawned; CLEAR requests an empty list. */
    public enum Drops { NONE, PRESERVE, CLEAR }

    /** Negative proposed XP remains a signed ABI value until owner settlement. */
    public record Outcome(long target, int status, boolean cancelled, OptionalInt xp,
                          Drops drops, List<Observation> observations) {
        public Outcome { observations = List.copyOf(observations); }
    }

    /** Apply only these changes to the projected rewards; all other spill records stay intact. */
    public record RewardEdits(OptionalInt xp, boolean clearSpills) {
        public RewardEdits { Objects.requireNonNull(xp); }
    }

    /**
     * Settles the final callback verdict for the bounded simple-spill lane, without modifying
     * the world. A cancelled break has no edits; the caller still owns the abort itself.
     */
    public static Optional<RewardEdits> settleRewards(Input projected, boolean dropsEnabled, boolean cancelled,
                                                     OptionalInt proposedXp, Drops proposedDrops) {
        Objects.requireNonNull(projected);
        Objects.requireNonNull(proposedXp);
        Objects.requireNonNull(proposedDrops);
        if (cancelled) return Optional.empty();
        var xp = OptionalInt.empty();
        if (proposedXp.isPresent() && (dropsEnabled || projected.xp() > 0)) {
            int count = Math.max(0, proposedXp.getAsInt());
            if (count != projected.xp()) xp = OptionalInt.of(count);
        }
        // This lane admits only a write-back or empty list. Neither creates a suppressed spill.
        boolean clear = proposedDrops == Drops.CLEAR && !projected.drops().isEmpty();
        return xp.isPresent() || clear ? Optional.of(new RewardEdits(xp, clear)) : Optional.empty();
    }

    public static Outcome replay(RegionScheduler.Turn<?> turn, CalciteV1ChunkView.World world,
                                 CalciteV1PlayerView directory, long subject, Input original, Phase phase,
                                 boolean initiallyCancelled, CalciteV1EventRegistration.Plan committed,
                                 CalciteV1JoinQuit.Priority priority, CalciteV1.Invocation invocation,
                                 List<Step> script, int returned) {
        Objects.requireNonNull(original);
        Objects.requireNonNull(phase);
        var token = Objects.requireNonNull(invocation).token();
        if (token.raw() == 0 || token.inLoad() || token.scope() != CalciteV1.Scope.REGION.code())
            throw new IllegalArgumentException("block break requires a non-load region invocation");
        if (!phase.cancellable && initiallyCancelled) throw new IllegalArgumentException("late break cannot start cancelled");
        var region = CalciteV1AdmissionView.Region.forTurn(turn, world);
        var player = Objects.requireNonNull(directory).session(CalciteV1.Scope.REGION.code(), subject);
        if (player == null || player.departing() || !region.owns(player))
            throw new IllegalArgumentException("block break subject not lent by this owning region");
        if (script.size() > MAX_STEPS) throw new IllegalArgumentException("too many block break steps");
        script = List.copyOf(script);
        long target = CalciteV1EventRegistration.target(EVENT, priority, committed.eventMasks().getOrDefault((long) EVENT, 0));

        var stage = new State(subject, original, phase, initiallyCancelled, priority != CalciteV1JoinQuit.Priority.OBSERVE);
        var results = new ArrayList<Observation>(script.size());
        try (var core = new CalciteV1Core(invocation, committed.plugin(), stage.input, new byte[0], null, null, null,
                directory, new CalciteV1AdmissionView(region, null), false, stage)) {
            for (Step step : script) results.add(dispatch(core, token, step, stage.input.length));
        }
        return new Outcome(target, returned, returned < 0 ? initiallyCancelled : stage.cancelled,
                returned >= 0 && stage.xpTouched ? OptionalInt.of(stage.xp) : OptionalInt.empty(),
                returned >= 0 ? stage.dropEdit : Drops.NONE, results);
    }

    private static Observation dispatch(CalciteV1Core core, CalciteV1.ContextToken token, Step step, int inputLength) {
        byte[] bytes = new byte[0];
        int result = switch (step) {
            case ReadInput ignored -> {
                bytes = new byte[inputLength];
                yield core.dispatch(6, token, bytes, 0, inputLength);
            }
            case ReadCancelled ignored -> core.dispatch(76, token, bytes);
            case SetCancelled cancel -> core.dispatch(75, token, bytes, cancel.raw());
            case SetField write -> {
                byte[] key = write.field().getBytes(StandardCharsets.UTF_8);
                var mem = Arrays.copyOf(key, key.length + write.value.length);
                System.arraycopy(write.value, 0, mem, key.length, write.value.length);
                yield core.dispatch(77, token, mem, 0, key.length, key.length, write.value.length);
            }
        };
        return new Observation(result, result < 0 ? new byte[0] : bytes);
    }

    static final class State implements CalciteV1Core.EventState {
        private final long subject;
        private final Input original;
        private final Phase phase;
        private final boolean mutable;
        private final boolean allowXp;
        private boolean cancelled;
        private boolean xpTouched;
        private int xp;
        private ListTag currentDrops;
        private Drops dropEdit = Drops.NONE;
        private byte[] input;

        State(long subject, Input original, Phase phase, boolean initial, boolean mutable) {
            this(subject,original,phase,initial,mutable,null,true);
        }
        State(long subject, Input original, Phase phase, boolean initial, boolean mutable,ListTag suppliedDrops,boolean allowXp) {
            this.subject = subject;
            this.original = original;
            this.phase = phase;
            this.cancelled = initial;
            this.mutable = mutable;
            this.allowXp=allowXp;
            xp = original.xp();
            var entries = new ArrayList<Tag>(original.drops().size());
            for (Stack item : original.drops()) {
                var fields = new LinkedHashMap<String, Tag>();
                fields.put("count", new IntTag(item.count()));
                fields.put("id", new StringTag(item.id()));
                entries.add(new CompoundTag(fields));
            }
            currentDrops = suppliedDrops==null?new ListTag(entries.isEmpty() ? 0 : 10, entries):suppliedDrops;
            input = frame(subject, original, xp, currentDrops);
            if (input.length > (suppliedDrops==null?MAX_BYTES:65_536))
                throw new IllegalArgumentException("break frame too large");
        }

        @Override public byte[] input() { return input; }
        boolean dropsCleared(){return dropEdit==Drops.CLEAR;}
        @Override public boolean canCancel() { return mutable && phase.cancellable; }
        @Override public boolean hasMutableField() { return mutable && (!phase.fixedDrops || (allowXp && !phase.fixedXp)); }
        @Override public int cancel(boolean requested) {
            if (!canCancel()) return DENIED;
            cancelled = requested;
            return CalciteV1.OK;
        }
        @Override public int cancelled() { return cancelled ? 1 : 0; }

        @Override public int set(String name, byte[] memory, long ptr, long length) {
            if (!"xp".equals(name) && !"drops".equals(name))
                return switch (name) { case "player", "pos", "state" -> DENIED; default -> NOT_FOUND; };
            boolean editsXp = "xp".equals(name);
            if(editsXp&&!allowXp)return DENIED;
            if (!mutable || (editsXp ? phase.fixedXp : phase.fixedDrops)) return DENIED;
            if (length == 0 || length > MAX_BYTES) return BAD_ARGUMENT;
            final Tag decoded;
            try {
                var reader = new PacketReader(Arrays.copyOfRange(memory, (int) ptr, (int) (ptr + length)));
                decoded = readNetwork(reader, PROBE_LIMITS);
                reader.finish();
            } catch (IOException ex) {
                return BAD_LAYOUT;
            }
            if (editsXp) {
                if (!(decoded instanceof IntTag amount)) return BAD_ARGUMENT;
                xp = amount.value();
                xpTouched = true;
            } else {
                if (!(decoded instanceof ListTag list)) return BAD_ARGUMENT;
                // Original unchanged spill keeps its exact bytes and bypasses the item codec.
                // List element type has no meaning when empty in the pinned native Tag model.
                if (currentDrops.elements().equals(list.elements())) {
                    if (dropEdit == Drops.NONE) dropEdit = Drops.PRESERVE;
                    return CalciteV1.OK;
                }
                // Bindings.empty has no item/text registry codec; changed nonempty lists are refused.
                if (!list.elements().isEmpty()) return CalciteV1.WRONG_PHASE;
                currentDrops = new ListTag(0, List.of());
                dropEdit = Drops.CLEAR;
            }
            input = frame(subject, original, xp, currentDrops);
            // Maximum frame and replay count bound cumulative effect charge below native 8 MiB.
            return CalciteV1.OK;
        }
    }

    private static byte[] frame(long player, Input original, int xp, ListTag drops) {
        // Pinned JavaHashMap bucket order.
        var fields = new LinkedHashMap<String, Tag>();
        fields.put("drops", drops);
        var p = original.pos();
        fields.put("pos", new IntArrayTag(new int[]{p.x(), p.y(), p.z()}));
        fields.put("xp", new IntTag(xp));
        fields.put("state", new IntTag((int) original.state()));
        fields.put("player", new LongTag(player));
        try { return writeNetwork(new CompoundTag(fields)); }
        catch (IOException impossible) { throw new IllegalStateException("bounded break frame", impossible); }
    }
}
