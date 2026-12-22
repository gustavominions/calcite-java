package calcite.plugin;

import calcite.runtime.RegionScheduler;
import calcite.world.BlockPos;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import static calcite.wire.NbtCodec.*;

/** Detached single-return rehearsals for ordinary block interaction and item consumption. */
public final class CalciteV1ItemUse {
    static final int CONSUMED = 18;
    private static final int INTERACT_BLOCK = 12, NOT_FOUND = -9, DENIED = -10, MAX_STEPS = 512;
    private static final int MAX_FIELD = 64;
    private static final byte[] EMPTY = new byte[0];
    private CalciteV1ItemUse() {}

    public enum Hand {
        MAIN(0), OFF(1);
        final int wire;
        Hand(int wire) { this.wire = wire; }
    }

    public enum Face {
        DOWN(0), UP(1), NORTH(2), SOUTH(3), WEST(4), EAST(5);
        final int wire;
        Face(int wire) { this.wire = wire; }
    }

    public sealed interface Input permits Interaction, Consumption {}

    /** Owner already normalized the hand and face; the hand may be empty. */
    public record Interaction(BlockPos pos, Face face, Hand hand, Optional<CalciteV1ItemSnapshot> item) implements Input {
        public Interaction {
            Objects.requireNonNull(pos);
            Objects.requireNonNull(face);
            Objects.requireNonNull(hand);
            Objects.requireNonNull(item);
        }
    }

    /** A consumption snapshot has a required item, but carries no hand, face or block position. */
    public record Consumption(CalciteV1ItemSnapshot item) implements Input {
        public Consumption { Objects.requireNonNull(item); }
    }

    /** The settled event decision and the original hand's stack after its owner was returned. */
    public record ConsumptionReturn(boolean cancelled, Optional<CalciteV1ItemSnapshot> held) {
        public ConsumptionReturn { Objects.requireNonNull(held); }
    }

    /**
     * Final guard for prepared consumption; an empty return means no listeners or no owner loan.
     * The caller is responsible for settling callbacks and reading the same hand before asking.
     */
    public static boolean allowConsumption(Consumption prepared, Optional<ConsumptionReturn> returned) {
        Objects.requireNonNull(prepared);
        if (returned.isEmpty()) return true;
        var after = returned.get();
        return !after.cancelled() && CalciteV1HeldStack.matches(prepared.item().tag(),
                after.held().map(CalciteV1ItemSnapshot::tag).orElse(null));
    }

    public sealed interface Step permits ReadInput, ReadCancelled, SetCancelled, ProbeImmutableField {}
    public record ReadInput() implements Step {}
    public record ReadCancelled() implements Step {}
    public record SetCancelled(long raw) implements Step {}
    public record ProbeImmutableField(String field) implements Step {
        public ProbeImmutableField {
            if (Objects.requireNonNull(field).length() > MAX_FIELD
                    || field.getBytes(StandardCharsets.UTF_8).length > MAX_FIELD)
                throw new IllegalArgumentException("item-event field name too large");
        }
    }
    public record Observation(int result, byte[] input) {
        public Observation { input = input.clone(); }
        @Override public byte[] input() { return input.clone(); }
    }

    /** A single handler decision only. Gameplay settles handlers and prepares the held-stack recheck. */
    public record Outcome(long target, int status, boolean cancelled, List<Observation> observations) {
        public Outcome { observations = List.copyOf(observations); }
    }

    public static Outcome replay(RegionScheduler.Turn<?> turn, CalciteV1ChunkView.World world,
                                 CalciteV1PlayerView directory, long subject, Input original,
                                 boolean initiallyCancelled, CalciteV1EventRegistration.Plan committed,
                                 CalciteV1JoinQuit.Priority priority, CalciteV1.Invocation invocation,
                                 List<Step> script, int returned) {
        var token = Objects.requireNonNull(invocation).token();
        if (token.raw() == 0 || token.inLoad() || token.scope() != CalciteV1.Scope.REGION.code())
            throw new IllegalArgumentException("item-use event requires a non-load region invocation");
        var region = CalciteV1AdmissionView.Region.forTurn(turn, world);
        var player = Objects.requireNonNull(directory).session(CalciteV1.Scope.REGION.code(), subject);
        if (player == null || player.departing() || !region.owns(player))
            throw new IllegalArgumentException("item-use subject not lent by this owning region");
        if (script.size() > MAX_STEPS) throw new IllegalArgumentException("too many item-use steps");
        script = List.copyOf(script);
        Objects.requireNonNull(original);
        boolean interaction = original instanceof Interaction;
        int event = interaction ? INTERACT_BLOCK : CONSUMED;
        long target = CalciteV1EventRegistration.target(event, priority, committed.eventMasks().getOrDefault((long) event, 0));
        var stage = new State(frame(subject, original), interaction, initiallyCancelled, priority != CalciteV1JoinQuit.Priority.OBSERVE);
        var results = new ArrayList<Observation>(script.size());
        try (var core = new CalciteV1Core(invocation, committed.plugin(), stage.input, EMPTY, null, null, null,
                directory, new CalciteV1AdmissionView(region, null), false, stage)) {
            for (Step step : script) results.add(dispatch(core, token, step, stage.input.length));
        }
        return new Outcome(target, returned, returned < 0 ? initiallyCancelled : stage.cancelled, results);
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
                var key = write.field().getBytes(StandardCharsets.UTF_8);
                yield core.dispatch(77, token, key, 0, key.length, 0, 0);
            }
        };
        return new Observation(result, result < 0 ? EMPTY : bytes);
    }

    static final class State implements CalciteV1Core.EventState {
        private final byte[] input;
        private final boolean interaction;
        private final boolean writable;
        private boolean cancelled;

        State(byte[] input, boolean interaction, boolean initial, boolean writable) {
            this.input = input;
            this.interaction = interaction;
            this.writable = writable;
            this.cancelled = initial;
        }

        @Override public byte[] input() { return input; }
        @Override public boolean canCancel() { return writable; }
        @Override public int cancel(boolean requested) {
            if (!canCancel()) return DENIED;
            cancelled = requested;
            return CalciteV1.OK;
        }
        @Override public int cancelled() { return cancelled ? 1 : 0; }
        @Override public int set(String name, byte[] memory, long ptr, long length) {
            return switch (name) {
                case "player", "item" -> DENIED;
                case "pos", "face", "hand" -> interaction ? DENIED : NOT_FOUND;
                default -> NOT_FOUND;
            };
        }
    }

    static byte[] consumptionFrame(long player,CompoundTag item)throws IOException {
        var fields=new LinkedHashMap<String,Tag>();
        consumptionFields(fields,player,item);
        return writeNetwork(new CompoundTag(fields));
    }

    private static void consumptionFields(LinkedHashMap<String,Tag> fields,long player,CompoundTag item){
        fields.put("item",item);
        fields.put("player",new LongTag(player));
    }

    private static byte[] frame(long player, Input original) {
        // Pinned JavaHashMap bucket order, then insertion within a bucket.
        var fields = new LinkedHashMap<String, Tag>();
        switch (original) {
            case Interaction click -> {
                fields.put("face", new IntTag(click.face().wire));
                click.item().ifPresent(item -> fields.put("item", item.tag()));
                var p = click.pos();
                fields.put("pos", new IntArrayTag(new int[]{p.x(), p.y(), p.z()}));
                fields.put("player", new LongTag(player));
                fields.put("hand", new IntTag(click.hand().wire));
            }
            case Consumption consumed -> consumptionFields(fields,player,consumed.item().tag());
        }
        try { return writeNetwork(new CompoundTag(fields)); }
        catch (IOException impossible) { throw new IllegalStateException("bounded item-use frame", impossible); }
    }
}
