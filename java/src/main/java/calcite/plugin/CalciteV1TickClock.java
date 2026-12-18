package calcite.plugin;

import calcite.runtime.RegionLayout;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import static calcite.wire.NbtCodec.*;

/** Detached global tick_start rehearsal and ordered, unapplied world-clock proposals. */
public final class CalciteV1TickClock {
    private static final int EVENT = 39, BAD_ARGUMENT = -1, BAD_HANDLE = -2, STALE_HANDLE = -3;
    private static final int DENIED = -10, NOT_FOUND = -9, BUDGET_EXCEEDED = -15;
    private static final int MAX_STEPS = 512, MAX_WORLDS = 1024, MAX_FIELD = 64;
    private static final int EFFECT_BYTES = 8 * 1_048_576, CLOCK_CHARGE = 256 + 48;
    private static final byte[] EMPTY = new byte[0];
    private CalciteV1TickClock() {}

    /**
     * Trusted world-border publication plus whether each listed world has a clock.
     * A listed false value covers a missing or false clock flag; an unlisted world is stale.
     */
    public record ClockView(Map<Long, Boolean> support, boolean readOnly) {
        public ClockView {
            if (support.size() > MAX_WORLDS) throw new IllegalArgumentException("too many tick-world snapshots");
            support = Map.copyOf(support);
            for (long raw : support.keySet())
                if (!new CalciteV1.Handle(raw).isKind(CalciteV1WorldView.WORLD_KIND))
                    throw new IllegalArgumentException("not a world handle");
        }
    }

    /**
     * The trusted coordinator lends these observations during its callback. This helper
     * checks thread and lifetime; it does not install or determine a live scheduler phase.
     */
    public static final class Loan implements AutoCloseable {
        private final Thread owner = Thread.currentThread();
        private final RegionLayout.Snapshot layout;
        private final long gameTime;
        private final ClockView clocks;
        private boolean active = true;

        public Loan(RegionLayout.Snapshot layout, long gameTime, ClockView clocks) {
            this.layout = Objects.requireNonNull(layout);
            this.gameTime = gameTime;
            this.clocks = clocks;
        }

        public RegionLayout.Snapshot layout() { requireActive(); return layout; }
        private void requireActive() {
            if (Thread.currentThread() != owner || !active)
                throw new IllegalStateException("tick loan outside the owning callback");
        }
        @Override public void close() {
            if (Thread.currentThread() != owner) throw new IllegalStateException("tick loan owned by another thread");
            active = false;
        }
    }

    public sealed interface Step permits ReadInput, ReadCancelled, SetCancelled, ProbeImmutableField, SetTime {}
    public record ReadInput() implements Step {}
    public record ReadCancelled() implements Step {}
    public record SetCancelled(long raw) implements Step {}
    public record ProbeImmutableField(String field) implements Step {
        public ProbeImmutableField {
            if (Objects.requireNonNull(field).length() > MAX_FIELD
                    || field.getBytes(StandardCharsets.UTF_8).length > MAX_FIELD)
                throw new IllegalArgumentException("tick field name too large");
        }
    }
    /** ABI 196 wraps the bits to a signed 32-bit tick argument; it does not take world game time. */
    public record SetTime(long world, long wireTicks) implements Step {}
    public record TimeChange(long world, int ticks) {}
    public record Observation(int result, byte[] input) {
        public Observation { input = input.clone(); }
        @Override public byte[] input() { return input.clone(); }
    }

    public record Outcome(long target, int status, List<TimeChange> proposals, int reservedBytes,
                          List<Observation> observations) {
        public Outcome {
            proposals = List.copyOf(proposals);
            observations = List.copyOf(observations);
        }
    }

    public static Outcome replay(Loan loan, CalciteV1EventRegistration.Plan plan,
                                 CalciteV1JoinQuit.Priority priority, CalciteV1.Invocation invocation,
                                 List<Step> script, int returned) {
        Objects.requireNonNull(loan).requireActive();
        var token = Objects.requireNonNull(invocation).token();
        if (token.raw() == 0 || token.inLoad() || token.scope() != CalciteV1.Scope.GLOBAL.code())
            throw new IllegalArgumentException("tick_start rehearsal requires a non-load GLOBAL invocation");
        if (script.size() > MAX_STEPS) throw new IllegalArgumentException("too many tick steps");
        script = List.copyOf(script);
        long target = CalciteV1EventRegistration.target(EVENT, priority, plan.eventMasks().getOrDefault((long) EVENT, 0));

        var stage = new State(loan.gameTime, loan.clocks);
        var results = new ArrayList<Observation>(script.size());
        try (var core = new CalciteV1Core(invocation, plan.plugin(), stage.input, EMPTY, null, null, null,
                null, null, false, stage)) {
            for (Step step : script) results.add(dispatch(core, token, step, stage.input.length));
        }
        return new Outcome(target, returned, returned < 0 ? List.of() : stage.proposals,
                returned < 0 ? 0 : stage.reserved, results);
    }

    private static Observation dispatch(CalciteV1Core core, CalciteV1.ContextToken token, Step step, int inputLength) {
        byte[] bytes = EMPTY;
        int result = switch (step) {
            case ReadInput ignored -> {
                bytes = new byte[inputLength];
                yield core.dispatch(6, token, bytes, 0, inputLength);
            }
            case ReadCancelled ignored -> core.dispatch(76, token, EMPTY);
            case SetCancelled cancel -> core.dispatch(75, token, EMPTY, cancel.raw());
            case ProbeImmutableField write -> {
                var name = write.field().getBytes(StandardCharsets.UTF_8);
                yield core.dispatch(77, token, name, 0, name.length, 0, 0);
            }
            case SetTime change -> core.dispatch(196, token, EMPTY, change.world(), change.wireTicks());
        };
        return new Observation(result, result < 0 ? EMPTY : bytes);
    }

    private static final class State implements CalciteV1Core.EventClock {
        private final byte[] input;
        private final ClockView view;
        private final List<TimeChange> proposals = new ArrayList<>();
        private int reserved;

        State(long gameTime, ClockView view) {
            this.view = view;
            try { input = writeNetwork(new CompoundTag(Map.of("tick", new LongTag(gameTime)))); }
            catch (IOException impossible) { throw new IllegalStateException("fixed tick frame", impossible); }
        }

        @Override public byte[] input() { return input; }
        @Override public int set(String name, byte[] memory, long ptr, long length) {
            return "tick".equals(name) ? DENIED : NOT_FOUND;
        }

        @Override public int proposeTime(long world, int ticks) {
            if (!new CalciteV1.Handle(world).isKind(CalciteV1WorldView.WORLD_KIND)) return BAD_HANDLE;
            if (ticks < 0) return BAD_ARGUMENT;
            if (view == null || view.readOnly()) return CalciteV1.WRONG_PHASE;
            var supported = view.support().get(world);
            if (supported == null) return STALE_HANDLE;
            if (!supported) return CalciteV1.UNSUPPORTED;
            if (reserved > EFFECT_BYTES - CLOCK_CHARGE) return BUDGET_EXCEEDED;
            reserved += CLOCK_CHARGE;
            // Separate from EventCall mutation: OBSERVE cannot edit tick, but capability can stage this intent.
            proposals.add(new TimeChange(world, ticks));
            return CalciteV1.OK;
        }
    }
}
