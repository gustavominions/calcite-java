package calcite.plugin;

import calcite.wire.PacketReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;
import static calcite.wire.NbtCodec.*;

/** Narrow, detached GLOBAL/plugin-global session-data transaction. No actual storage. */
public final class CalciteV1SessionData {
    private static final int BAD_ARGUMENT = -1, NOT_FOUND = -9, BAD_LAYOUT = -14;
    private static final int MAX_STEPS = 256, MAX_MEMORY = 8192, MAX_RECORD = 4096, MAX_NAME = 256, MAX_RECORDS = 256;
    private static final Pattern PLUGIN_ID = Pattern.compile("[a-z][a-z0-9_-]{0,63}");
    private static final Limits RECORD_LIMITS = new Limits(32, 512, MAX_RECORD, MAX_RECORD);
    private static final byte[] EMPTY = new byte[0];
    private CalciteV1SessionData() {}

    /** Canonical flat scalar/primitive-array NBT guaranteed by the bounded decoder. */
    public static final class Value {
        private final byte[] wire;
        public Value(byte[] wire) {
            if (wire.length == 0 || wire.length > MAX_RECORD) throw new IllegalArgumentException("session record size");
            try {
                var compound = compound(wire.clone());
                if (!flat(compound)) throw new IllegalArgumentException("session snapshot is not a flat record");
                this.wire = canonical(compound);
            } catch (IOException ex) {
                throw new IllegalArgumentException("invalid session snapshot", ex);
            }
        }
        private Value(CompoundTag verifiedFlat) throws IOException { wire = canonical(verifiedFlat); }
        public byte[] wire() { return wire.clone(); }
    }

    /** The trusted caller lends only one plugin's session namespace and no other owner. */
    public record Snapshot(String plugin, Map<String, Value> records) {
        public Snapshot {
            if (!PLUGIN_ID.matcher(Objects.requireNonNull(plugin)).matches() || records.size() > MAX_RECORDS)
                throw new IllegalArgumentException("invalid session namespace snapshot");
            records = Map.copyOf(records);
            for (var name : records.keySet())
                if (!validName(name)) throw new IllegalArgumentException("invalid session record name");
        }
    }

    /** Inert wire probes; no engine or unreviewed callback can call this adapter. */
    public record Probe(int id, byte[] memory, long... args) {
        public Probe {
            if (memory.length > MAX_MEMORY || args.length > 7 || (id != 85 && id != 86 && id != 87 && id != 135))
                throw new IllegalArgumentException("session rehearsal probe bound or ABI");
            memory = memory.clone();
            args = args.clone();
        }
        @Override public byte[] memory() { return memory.clone(); }
        @Override public long[] args() { return args.clone(); }
    }

    public record Observation(int status, byte[] memory) {
        public Observation { memory = memory.clone(); }
        @Override public byte[] memory() { return memory.clone(); }
    }

    /** Empty replacement is a proposal to remove this record, not a persisted removal. */
    public record Change(String name, Optional<Value> replacement) {}
    public record Outcome(String plugin, int status, List<Change> changes, List<Observation> observations) {
        public Outcome {
            changes = List.copyOf(changes);
            observations = List.copyOf(observations);
        }
    }

    public static Outcome replay(Snapshot original, CalciteV1.Invocation invocation, List<Probe> script, int returned) {
        var token = Objects.requireNonNull(invocation).token();
        if (token.raw() == 0 || token.inLoad() || token.scope() != CalciteV1.Scope.GLOBAL.code())
            throw new IllegalArgumentException("session rehearsal requires a non-load GLOBAL invocation");
        if (script.size() > MAX_STEPS) throw new IllegalArgumentException("too many session data probes");
        script = List.copyOf(script);
        var stage = new State(Objects.requireNonNull(original));
        var results = new ArrayList<Observation>(script.size());
        try (var core = new CalciteV1Core(invocation, original.plugin(), stage)) {
            for (Probe probe : script) {
                byte[] mem = probe.memory();
                int status = core.dispatch(probe.id(), token, mem, probe.args());
                results.add(new Observation(status, mem));
            }
        }
        var output = new ArrayList<Change>();
        if (returned >= 0) stage.pending.forEach((name, replacement) -> output.add(new Change(name, replacement)));
        return new Outcome(original.plugin(), returned, output, results);
    }

    private static final class State implements CalciteV1Core.SessionRecords {
        private final Snapshot original;
        private final LinkedHashMap<String, Optional<Value>> pending = new LinkedHashMap<>();

        State(Snapshot original) { this.original = original; }

        @Override public CalciteV1Core.SessionRead read(long owner, long key, long lifetime, String name) {
            int admitted = check(owner, key, lifetime);
            if (admitted != CalciteV1.OK) return new CalciteV1Core.SessionRead(admitted, EMPTY);
            var existing = visible(name);
            return new CalciteV1Core.SessionRead(CalciteV1.OK, existing == null ? EMPTY : existing.wire);
        }

        @Override public int write(long owner, long key, long lifetime, String name, byte[] memory, long pointer, long count) {
            int admitted = check(owner, key, lifetime);
            if (admitted != CalciteV1.OK) return admitted;
            if (!validName(name)) return BAD_ARGUMENT;
            if (count > MAX_RECORD) return CalciteV1.UNSUPPORTED;
            if (count == 0) return BAD_LAYOUT; // a zero-length memory range has no guaranteed pointer
            try {
                var data = compound(Arrays.copyOfRange(memory, (int) pointer, (int) (pointer + count)));
                if (!flat(data)) return CalciteV1.UNSUPPORTED;
                pending.put(name, Optional.of(new Value(data)));
                return CalciteV1.OK;
            } catch (IOException ex) {
                return BAD_LAYOUT;
            }
        }

        @Override public int remove(long owner, long key, long lifetime, String name) {
            int admitted = check(owner, key, lifetime);
            if (admitted != CalciteV1.OK) return admitted;
            if (visible(name) == null) return NOT_FOUND;
            pending.put(name, Optional.empty());
            return CalciteV1.OK;
        }

        private Value visible(String name) {
            var staged = pending.get(name);
            return staged == null ? original.records().get(name) : staged.orElse(null);
        }
    }

    private static int check(long owner, long key, long lifetime) {
        if (owner == 0 && key != 0) return BAD_ARGUMENT;
        return owner == 0 && lifetime == 1 ? CalciteV1.OK : CalciteV1.UNSUPPORTED;
    }

    private static boolean validName(String name) {
        return !name.isEmpty() && name.length() <= MAX_NAME && name.getBytes(StandardCharsets.UTF_8).length <= MAX_NAME;
    }

    private static CompoundTag compound(byte[] wire) throws IOException {
        var reader = new PacketReader(wire);
        var tag = readNetwork(reader, RECORD_LIMITS);
        reader.finish();
        if (!(tag instanceof CompoundTag compound)) throw new IOException("session data is not a compound");
        return compound;
    }

    private static boolean flat(CompoundTag value) {
        for (Tag tag : value.children().values())
            if (tag instanceof ListTag || tag instanceof CompoundTag) return false;
        return true;
    }

    private static byte[] canonical(CompoundTag value) throws IOException {
        byte[] bytes = writeNetwork(value);
        if (bytes.length > MAX_RECORD) throw new IOException("canonical session data exceeds rehearsal bound");
        return bytes;
    }
}
