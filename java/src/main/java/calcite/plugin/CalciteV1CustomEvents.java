package calcite.plugin;

import calcite.wire.NbtCodec;
import calcite.wire.PacketReader;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static calcite.wire.NbtCodec.*;

/** Transactional plugin event definitions and synchronous event calls. */
public final class CalciteV1CustomEvents {
    private static final int BAD_ARGUMENT = -1, NOT_FOUND = -9, DENIED = -10, CONFLICT = -12;
    private static final int BUDGET_EXCEEDED = -15, MAX_BYTES = 1_048_576, MAX_EVENTS = 256;
    private static final long BASE = CalciteV1EventRegistration.PLUGIN_EVENT_BASE;
    private static final byte[] EMPTY = new byte[0];
    private CalciteV1CustomEvents() {}

    public record Field(String name, String type, boolean mutable) {
        public Field { Objects.requireNonNull(name); Objects.requireNonNull(type); }
    }
    public record Definition(String owner, String name, List<Field> fields, boolean live, boolean swapped) {
        public Definition {
            Objects.requireNonNull(owner); Objects.requireNonNull(name); fields = List.copyOf(fields);
        }
    }
    /** The list index determines the stable event ID. The host owns publication and reload lifecycle. */
    public record Snapshot(List<Definition> definitions) {
        public Snapshot { definitions = List.copyOf(definitions); }
        public static Snapshot empty() { return new Snapshot(List.of()); }
        public Map<Long,String> liveOwners() {
            var owners = new LinkedHashMap<Long,String>();
            for (int i = 0; i < definitions.size(); i++) {
                var d = definitions.get(i);
                if (d.live()) owners.put(BASE + i, d.owner());
            }
            return Map.copyOf(owners);
        }
        /** Set the owner's definitions aside when a replacement begins loading. */
        public Snapshot forReload(String owner) {
            var next = new ArrayList<Definition>(definitions.size());
            for (var d : definitions) next.add(d.owner().equals(owner)
                    ? new Definition(d.owner(), d.name(), d.fields(), false, true) : d);
            return new Snapshot(next);
        }
    }

    /** Shared load-order publication for sessions that opt in to plugin events. */
    public static final class Host {
        private final Thread owner = Thread.currentThread();
        private final Router router;
        private Snapshot snapshot = Snapshot.empty();
        private final Map<String, CalciteV1EventRegistration.Plan> plans = new LinkedHashMap<>();

        public Host(Router router) { this.router = router; }
        private void checkOwner() {
            if (Thread.currentThread() != owner) throw new IllegalStateException("custom event owner changed");
        }
        public Map<Long,String> liveOwners() { checkOwner(); return snapshot.liveOwners(); }
        public Stage stage(String plugin) { checkOwner(); return new Stage(plugin, snapshot); }
        public void accept(Stage stage, CalciteV1EventRegistration.Plan plan) {
            checkOwner();
            if (!stage.owner.equals(plan.plugin()) || plans.containsKey(plan.plugin()))
                throw new IllegalStateException("invalid custom event publication");
            snapshot = stage.snapshot();
            plans.put(plan.plugin(), plan);
        }
        public void forget(String plugin) {
            checkOwner();
            var definitions = new ArrayList<Definition>();
            for (var d : snapshot.definitions()) definitions.add(d.owner().equals(plugin)
                    ? new Definition(d.owner(), d.name(), d.fields(), false, false) : d);
            snapshot = new Snapshot(definitions);
            plans.remove(plugin);
        }
        public Fire fire() {
            checkOwner();
            var routes = new LinkedHashMap<Long,List<CalciteV1EventRegistration.Route>>();
            for (long id : snapshot.liveOwners().keySet()) {
                var ordered = new ArrayList<CalciteV1EventRegistration.Route>();
                for (var priority : CalciteV1JoinQuit.Priority.values()) {
                    int bit = 1 << priority.wire;
                    for (var plan : plans.values()) {
                        int mask = plan.eventMasks().getOrDefault(id, 0);
                        if ((mask & bit) == 0) continue;
                        long target = mask == bit ? id : ((long)(priority.wire + 1) << 32) | id;
                        ordered.add(new CalciteV1EventRegistration.Route(plan.plugin(), priority, target));
                    }
                }
                routes.put(id, List.copyOf(ordered));
            }
            return new Fire(snapshot, routes, router);
        }
    }
    record Result(int status, long id) {}

    /** A load can publish its snapshot only after the host accepts the load. */
    public static final class Stage {
        private final String owner;
        private final List<Definition> definitions;
        public Stage(String owner, Snapshot snapshot) {
            this.owner = Objects.requireNonNull(owner);
            definitions = new ArrayList<>(snapshot.definitions());
        }
        public Snapshot snapshot() { return new Snapshot(definitions); }
        String owner() { return owner; }
        Result define(String name, byte[] schema) {
            if (!PluginPermissions.validNode(name)) return new Result(BAD_ARGUMENT, 0);
            var fields = schema(schema);
            if (fields == null) return new Result(BAD_ARGUMENT, 0);
            int mine = 0;
            for (int i = 0; i < definitions.size(); i++) {
                var d = definitions.get(i);
                if (!owner.equals(d.owner())) continue;
                mine++;
                if (!name.equals(d.name())) continue;
                if (d.live() || d.swapped() && !fields.containsAll(d.fields())) return new Result(CONFLICT, 0);
                definitions.set(i, new Definition(owner, name, fields, true, false));
                return new Result(0, BASE + i);
            }
            if (mine >= MAX_EVENTS || definitions.size() >= 0xffff_ffffL - BASE) return new Result(BUDGET_EXCEEDED, 0);
            definitions.add(new Definition(owner, name, fields, true, false));
            return new Result(0, BASE + definitions.size() - 1);
        }
        Result lookup(String plugin, String name) {
            if (!validPlugin(plugin) || !PluginPermissions.validNode(name)) return new Result(BAD_ARGUMENT, 0);
            for (int i = 0; i < definitions.size(); i++) {
                var d = definitions.get(i);
                if (d.live() && d.owner().equals(plugin) && d.name().equals(name)) return new Result(0, BASE + i);
            }
            return new Result(NOT_FOUND, 0);
        }
    }
    private static boolean validPlugin(String name) {
        return name != null && name.length() <= 64 && name.matches("[a-z][a-z0-9_-]*");
    }
    private static List<Field> schema(byte[] bytes) {
        try {
            if (!(NbtCodec.readNetwork(bytes) instanceof CompoundTag root) || root.children().size() > 64) return null;
            var fields = new ArrayList<Field>();
            for (var e : root.children().entrySet()) {
                if (e.getKey().isEmpty() || e.getKey().getBytes(StandardCharsets.UTF_8).length > 128
                        || !(e.getValue() instanceof CompoundTag c)
                        || !(c.children().get("type") instanceof StringTag type)
                        || type.value().isEmpty() || type.value().getBytes(StandardCharsets.UTF_8).length > 128) return null;
                var flag = c.children().get("mutable");
                if (c.children().size() != (flag == null ? 1 : 2)
                        || flag != null && (!(flag instanceof ByteTag b) || b.value() < 0 || b.value() > 1)) return null;
                fields.add(new Field(e.getKey(), type.value(), flag instanceof ByteTag b && b.value() == 1));
            }
            fields.sort(Comparator.comparing(Field::name));
            return List.copyOf(fields);
        } catch (IOException | IllegalArgumentException malformed) { return null; }
    }
    private static boolean fits(String type, Tag value) {
        if (type.startsWith("handle:")) return value.type() == 4;
        if (type.startsWith("enum:")) return value.type() == 3;
        if (type.startsWith("list:")) return value instanceof ListTag list
                && list.elements().stream().allMatch(v -> fits(type.substring(5), v));
        return switch (type) {
            case "bool", "i8", "u8" -> value.type() == 1;
            case "i16", "u16" -> value.type() == 2;
            case "i32", "u32" -> value.type() == 3;
            case "i64", "u64" -> value.type() == 4;
            case "f32" -> value.type() == 5;
            case "f64" -> value.type() == 6;
            case "str", "String" -> value.type() == 8;
            case "item", "nbt" -> value.type() == 10;
            case "block_pos", "BlockPos" -> value instanceof IntArrayTag a && a.value().length == 3;
            case "vec3", "Vec3" -> value instanceof ListTag l && l.elements().size() == 3
                    && l.elements().stream().allMatch(v -> v.type() == 6);
            case "Place" -> placeFits(value);
            case "Uuid" -> value instanceof IntArrayTag a && a.value().length == 4;
            default -> type.startsWith("List<") && type.endsWith(">")
                    ? value instanceof ListTag l && l.elements().stream().allMatch(v -> fits(type.substring(5, type.length()-1), v)) : true;
        };
    }

    private static boolean placeFits(Tag value) {
        if (!(value instanceof CompoundTag place)
                || !(place.children().get("world") instanceof StringTag)
                || !(place.children().get("pos") instanceof ListTag pos)
                || pos.elementType() != 6 || pos.elements().size() != 3) return false;
        var rotation = place.children().get("rotation");
        return rotation == null || rotation instanceof ListTag angles
                && angles.elementType() == 5 && angles.elements().size() == 2;
    }

    /** Check root names before compound decoding can collapse duplicate keys. */
    private static boolean payloadFits(List<Field> fields, byte[] bytes) {
        try {
            var reader = new PacketReader(bytes);
            if (reader.u8() != 10) return false;
            var seen = new HashSet<String>();
            while (true) {
                int start = reader.position();
                var entry = NbtCodec.readNamedPrefix(reader, NbtCodec.DEFAULT_LIMITS);
                if (entry.tag() == End.INSTANCE) break;
                var encoded = new ByteArrayOutputStream();
                try (var out = new DataOutputStream(encoded)) { out.writeUTF(entry.name()); }
                byte[] key = encoded.toByteArray();
                if (start + 1 + key.length > bytes.length
                        || !Arrays.equals(bytes, start + 1, start + 1 + key.length, key, 0, key.length)
                        || !seen.add(entry.name())) return false;
                var field = fields.stream().filter(f -> f.name().equals(entry.name())).findFirst().orElse(null);
                if (field == null || !fits(field.type(), entry.tag())) return false;
            }
            reader.finish();
            return seen.size() == fields.size();
        } catch (IOException | IllegalArgumentException malformed) { return false; }
    }

    /** The router lends each subscriber a separate call. A negative result discards its edits. */
    @FunctionalInterface public interface Router {
        int invoke(CalciteV1EventRegistration.Route route, Call call);
    }
    public static final class Call implements CalciteV1Core.EventState {
        private final List<Field> fields;
        private final boolean writable;
        private byte[] input;
        private boolean cancelled, changed;
        private Call(List<Field> fields, byte[] input, boolean cancelled, boolean writable) {
            this.fields = fields; this.input = input.clone(); this.cancelled = cancelled; this.writable = writable;
        }
        @Override public byte[] input() { return input.clone(); }
        @Override public boolean canCancel() { return writable; }
        @Override public boolean hasMutableField() { return writable && fields.stream().anyMatch(Field::mutable); }
        @Override public int cancel(boolean value) {
            if (!canCancel()) return DENIED;
            cancelled = value; return 0;
        }
        @Override public int cancelled() { return cancelled ? 1 : 0; }
        @Override public int set(String name, byte[] memory, long ptr, long length) {
            var field = fields.stream().filter(f -> f.name().equals(name)).findFirst().orElse(null);
            if (field == null) return NOT_FOUND;
            if (!field.mutable() || !writable) return DENIED;
            if (length == 0 || length > MAX_BYTES) return BAD_ARGUMENT;
            try {
                var value = NbtCodec.readNetwork(Arrays.copyOfRange(memory, (int)ptr, (int)(ptr+length)));
                if (!fits(field.type(), value)) return BAD_ARGUMENT;
                var root = (CompoundTag)NbtCodec.readNetwork(input);
                var next = new LinkedHashMap<>(root.children());
                if (next.get(name).type() != value.type()) return BAD_ARGUMENT;
                next.put(name, value);
                var framed = NbtCodec.writeNetwork(new CompoundTag(next));
                if (framed.length > MAX_BYTES) return BAD_ARGUMENT;
                input = framed; changed = true; return 0;
            } catch (IOException | IllegalArgumentException malformed) { return -14; }
        }
    }
    /** Invocation-bound fire service. The router and subscriptions are supplied by the host. */
    public record Fire(Snapshot snapshot, Map<Long,List<CalciteV1EventRegistration.Route>> routes, Router router) {
        public Fire { Objects.requireNonNull(snapshot); routes = Map.copyOf(routes); }
        byte[] fire(String owner, long id, byte[] payload, int[] status) {
            status[0] = NOT_FOUND;
            if (id < BASE || id - BASE >= snapshot.definitions().size()) return EMPTY;
            var d = snapshot.definitions().get((int)(id - BASE));
            if (!d.live()) return EMPTY;
            if (!d.owner().equals(owner)) { status[0] = DENIED; return EMPTY; }
            byte[] framed = payload.length == 0 ? new byte[] {10, 0} : payload;
            if (!payloadFits(d.fields(), framed)) { status[0] = BAD_ARGUMENT; return EMPTY; }
            if (router == null) { status[0] = DENIED; return EMPTY; }
            boolean cancelled = false, changed = false;
            for (var route : routes.getOrDefault(id, List.of())) {
                if (owner.equals(route.plugin())) continue;
                var call = new Call(d.fields(), framed, cancelled, route.priority() != CalciteV1JoinQuit.Priority.OBSERVE);
                if (router.invoke(route, call) < 0) continue;
                cancelled = call.cancelled;
                if (call.changed) { framed = call.input; changed = true; }
            }
            var result = new byte[1 + (changed ? framed.length : payload.length == 0 ? 2 : payload.length)];
            result[0] = (byte)(cancelled ? 1 : 0);
            byte[] answer = changed ? framed : payload.length == 0 ? framed : payload;
            System.arraycopy(answer, 0, result, 1, answer.length);
            status[0] = 0; return result;
        }
    }
}
