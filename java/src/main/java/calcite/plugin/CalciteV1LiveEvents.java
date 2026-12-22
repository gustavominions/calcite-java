package calcite.plugin;

import calcite.wire.NbtCodec;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import static calcite.wire.NbtCodec.*;

/** Synchronous built-in event delivery. The game supplies the frame at the event's owner phase. */
final class CalciteV1LiveEvents {
    private static final int MAX_PAYLOAD = 1_048_576, EFFECT_BYTES = 8 * MAX_PAYLOAD, OVERHEAD = 256;
    private static final int BAD_ARGUMENT = -1, WRONG_PHASE = -6, NOT_FOUND = -9, DENIED = -10,
            BAD_LAYOUT = -14, BUDGET = -15;

    enum End { RETURNED, SKIPPED, FAULT, FAULT_DISABLED }
    record Return(End end, int status) {
        Return { Objects.requireNonNull(end); }
    }
    @FunctionalInterface
    interface Backend {
        Return invoke(CalciteV1EventRegistration.Route route, CalciteV1.Scope scope,
                      byte[] input, CalciteV1Core.EventState state);
    }

    /** Registry-dependent conversions are supplied by the server. A negative status refuses the value. */
    record Converted(int status, NbtCodec.Tag value) {}
    @FunctionalInterface
    interface Values {
        Converted normalize(int event, CalciteV1Catalog.Field field, NbtCodec.Tag value);
    }

    /** Allows the owner to lend an inventory, entity or clock alongside the ordinary event fields. */
    @FunctionalInterface
    interface Lend {
        CalciteV1Core.EventState bind(CalciteV1Core.EventState fields);
        default void finish(CalciteV1Core.EventState loan, boolean accepted) {}
    }
    record Outcome(boolean cancelled, boolean skipped, boolean disabled, byte[] input, Set<String> touched) {
        Outcome { input = input.clone(); touched = Set.copyOf(touched); }
        @Override public byte[] input() { return input.clone(); }
    }

    private final Backend backend;
    private final Values values;
    private CalciteV1EventRegistration.ActiveBuiltIns hooks;

    CalciteV1LiveEvents(Backend backend, Values values, CalciteV1EventRegistration.ActiveBuiltIns hooks) {
        this.backend = Objects.requireNonNull(backend);
        this.values = Objects.requireNonNull(values);
        this.hooks = Objects.requireNonNull(hooks);
    }

    void updateHooks(CalciteV1EventRegistration.ActiveBuiltIns hooks) {
        this.hooks = Objects.requireNonNull(hooks);
    }

    /** Safe default for registry-independent fields. Rich text and item conversion require a server codec. */
    static Values basicValues() {
        return (event, field, value) -> {
            if (field.type().equals("text")) {
                if (value instanceof StringTag text) return new Converted(0, text);
                if (value instanceof CompoundTag c && c.children().size() == 1
                        && c.children().get("text") instanceof StringTag text) return new Converted(0, text);
                return new Converted(BAD_ARGUMENT, null);
            }
            if (field.type().equals("item") || field.type().equals("list:item")
                    && !(value instanceof ListTag list && list.elements().isEmpty()))
                return new Converted(WRONG_PHASE, null);
            // A respawn world must be checked against the live world registry by the server.
            if (event == 9 && field.name().equals("world")) {
                if (!(value instanceof LongTag raw) || !new CalciteV1.Handle(raw.value()).isKind(3))
                    return new Converted(-2, null);
                return new Converted(-3, null);
            }
            return new Converted(0, value);
        };
    }

    Outcome dispatch(int event, CalciteV1.Scope scope, byte[] input) {
        return dispatch(event, scope, input, false, true, Set.of(), state -> state);
    }

    /**
     * `cancellable` can be false for a late break after the action has begun. `fixed`
     * names fields whose effects have already occurred. No game effects are applied here.
     */
    Outcome dispatch(int event, CalciteV1.Scope scope, byte[] input, boolean initiallyCancelled,
                     boolean cancellable, Set<String> fixed, Lend lend) {
        return dispatch(event, scope, input, initiallyCancelled, cancellable, fixed, lend, false);
    }

    /** clientBudget is true only for a client action, excluding connection lifecycle events. */
    Outcome dispatch(int event, CalciteV1.Scope scope, byte[] input, boolean initiallyCancelled,
                     boolean cancellable, Set<String> fixed, Lend lend, boolean clientBudget) {
        var info = CalciteV1Catalog.event(event);
        if (info == null || (info.scopesMask() & scope.bit()) == 0)
            return new Outcome(initiallyCancelled, false, false, input, Set.of());
        var routes = hooks.routes(event);
        if (routes.isEmpty()) return new Outcome(initiallyCancelled, false, false, input, Set.of());
        Objects.requireNonNull(lend);
        fixed = Set.copyOf(fixed);
        byte[] current = input.clone();
        boolean cancelled = initiallyCancelled, skipped = false, disabled = false, unjudged = false;
        var disabledPlugins = new HashSet<String>();
        var touched = new HashSet<String>();
        for (var route : routes) {
            if (disabledPlugins.contains(route.plugin())) continue;
            boolean writable = route.priority() != CalciteV1JoinQuit.Priority.OBSERVE;
            var frame = new Frame(info, current, cancelled, writable, info.cancellable() && cancellable, fixed);
            var loan = lend.bind(frame);
            var answer = backend.invoke(route, scope, current.clone(), loan);
            boolean accepted = answer.end() == End.RETURNED && answer.status() >= 0;
            lend.finish(loan, accepted);
            if (answer.end() == End.SKIPPED) {
                skipped = true;
                // Client-originated events must fail closed if a writable handler was skipped.
                unjudged |= clientBudget && info.cancellable() && cancellable && writable;
            } else if (answer.end() == End.FAULT_DISABLED) {
                disabled = true;
                disabledPlugins.add(route.plugin());
            } else if (answer.end() == End.RETURNED && answer.status() >= 0) {
                cancelled = frame.cancelled;
                current = frame.input;
                touched.addAll(frame.touched);
            }
        }
        return new Outcome(cancelled || unjudged, skipped, disabled, current, touched);
    }

    private final class Frame implements CalciteV1Core.EventState {
        private final CalciteV1Catalog.Event info;
        private final boolean writable, cancellable;
        private final Set<String> fixed;
        private final Set<String> touched = new HashSet<>();
        private byte[] input;
        private boolean cancelled;
        private int budget = EFFECT_BYTES;

        Frame(CalciteV1Catalog.Event info, byte[] input, boolean cancelled, boolean writable,
              boolean cancellable, Set<String> fixed) {
            this.info = info; this.input = input.clone(); this.cancelled = cancelled;
            this.writable = writable; this.cancellable = cancellable; this.fixed = fixed;
        }
        @Override public byte[] input() { return input.clone(); }
        @Override public int eventId() { return info.id(); }
        @Override public int cancelled() { return cancelled ? 1 : 0; }
        @Override public boolean canCancel() { return writable && cancellable; }
        @Override public boolean hasMutableField() { return writable && info.fields().stream().anyMatch(f -> f.mutable() && !fixed.contains(f.name())); }
        @Override public int cancel(boolean value) {
            if (!canCancel()) return DENIED;
            cancelled = value;
            return 0;
        }
        @Override public int set(String name, byte[] memory, long ptr, long length) {
            var field = CalciteV1EventMapping.field(info, name).orElse(null);
            if (field == null) return NOT_FOUND;
            if (!field.mutable() || !writable || fixed.contains(name)) return DENIED;
            if (length < 0 || length > MAX_PAYLOAD || (length == 0 && !field.optional())) return BAD_ARGUMENT;
            NbtCodec.Tag value = null;
            if (length != 0) {
                if (ptr < 0 || ptr > memory.length || length > memory.length - ptr) return BAD_ARGUMENT;
                try {
                    value = NbtCodec.readNetwork(java.util.Arrays.copyOfRange(memory, (int)ptr, (int)(ptr + length)));
                } catch (IOException | IllegalArgumentException e) { return BAD_LAYOUT; }
                if (!fits(field.type(), value) && !field.type().equals("text")) return BAD_ARGUMENT;
                if (info.id() == 9 && name.equals("at") && !spawnable(value)) return BAD_ARGUMENT;
                var converted = values.normalize(info.id(), field, value);
                if (converted.status() < 0) return converted.status();
                value = converted.value();
                if (value == null) return BAD_ARGUMENT;
            }
            final byte[] next;
            try {
                var fields = new HashMap<String, Tag>();
                if (input.length != 0) {
                    if (!(NbtCodec.readNetwork(input) instanceof CompoundTag compound)) return BAD_LAYOUT;
                    fields.putAll(compound.children());
                }
                if (value == null) fields.remove(name); else fields.put(name, value);
                next = NbtCodec.writeNetwork(new CompoundTag(fields));
                if (next.length > MAX_PAYLOAD) return BAD_ARGUMENT;
                NbtCodec.readNetwork(next);
            } catch (IOException | IllegalArgumentException e) { return BAD_ARGUMENT; }
            long charge = OVERHEAD + name.getBytes(StandardCharsets.UTF_8).length + Math.max(length, next.length);
            if (charge > budget) return BUDGET;
            budget -= (int)charge;
            input = next;
            touched.add(name);
            return 0;
        }
    }

    private static boolean fits(String type, NbtCodec.Tag value) {
        if (type.startsWith("handle:")) return value instanceof LongTag;
        if (type.startsWith("enum:")) return value instanceof IntTag;
        if (type.startsWith("list:")) {
            if (!(value instanceof ListTag list)) return false;
            return list.elements().stream().allMatch(item -> fits(type.substring(5), item));
        }
        return switch (type) {
            case "bool", "i8", "u8" -> value instanceof ByteTag;
            case "i16", "u16" -> value instanceof ShortTag;
            case "i32", "u32" -> value instanceof IntTag;
            case "i64", "u64" -> value instanceof LongTag;
            case "f32" -> value instanceof FloatTag;
            case "f64" -> value instanceof DoubleTag;
            case "str" -> value instanceof StringTag;
            case "item", "nbt" -> value instanceof CompoundTag;
            case "block_pos" -> value instanceof IntArrayTag pos && pos.value().length == 3;
            case "vec3" -> value instanceof ListTag vec && vec.elements().size() == 3
                    && vec.elements().stream().allMatch(DoubleTag.class::isInstance);
            default -> false;
        };
    }

    private static boolean spawnable(Tag value) {
        if (!(value instanceof ListTag vec) || vec.elements().size() != 3) return false;
        var p = vec.elements();
        return p.get(0) instanceof DoubleTag x && p.get(1) instanceof DoubleTag y && p.get(2) instanceof DoubleTag z
                && new CalciteV1Teleport.Point(x.value(), y.value(), z.value()).spawnable();
    }
}
