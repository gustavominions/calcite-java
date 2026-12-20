package calcite.plugin;

import calcite.wire.NbtCodec;
import calcite.wire.PacketReader;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * An owner-thread, append-only registry for ABI data entries. The host supplies the
 * authoritative stock names in runtime ID order. Typed game registries need their own
 * validation and world bindings and are deliberately outside this adapter.
 */
public final class CalciteV1Registry {
    private static final int BAD_ARGUMENT = -1, BAD_HANDLE = -2, WRONG_PHASE = -6;
    private static final int CONFLICT = -12, BUDGET = -15;
    private static final int MAX_DEFINITION = 2 * 1024 * 1024, LOAD_BUDGET = 8 * 1024 * 1024;
    private static final Set<Integer> DATA_REGISTRIES = Set.of(5, 6, 10, 13, 16, 17, 18, 19, 20, 21, 22, 23, 24);
    private final Thread owner = Thread.currentThread();
    private final Map<Integer, List<String>> stock;
    private final Map<Integer, List<Entry>> entries = new HashMap<>();
    private Stage active;
    private boolean frozen;

    public record Result(int status, long handle) {}
    public record Entry(int registry, String name, long handle, String plugin, byte[] definition) {
        public Entry { definition = definition.clone(); }
        @Override public byte[] definition() { return definition.clone(); }
    }

    /** Stock lists must contain the complete ID space, including any non-minecraft names. */
    public CalciteV1Registry(Map<Integer, List<String>> stock) {
        var copy = new HashMap<Integer, List<String>>();
        for (var table : stock.entrySet()) {
            int registry = table.getKey();
            if (!DATA_REGISTRIES.contains(registry)) throw new IllegalArgumentException("typed registry is unsupported");
            var names = List.copyOf(table.getValue());
            var unique = new java.util.HashSet<String>();
            for (String name : names)
                if (!validId(name) || !unique.add(name)) throw new IllegalArgumentException("invalid stock registry entry");
            copy.put(registry, names);
        }
        this.stock = Map.copyOf(copy);
    }

    /** Fixed built-in data registries whose full ID tables ship with the server. */
    public static CalciteV1Registry builtinData() {
        var tables = new HashMap<Integer, List<String>>();
        for (int registry : List.of(13, 17, 18, 19, 24)) {
            var table = CalciteV1StockRegistries.table(registry);
            if (table != null) tables.put(registry, table.names());
        }
        return new CalciteV1Registry(tables);
    }

    public Stage begin(String plugin) {
        checkOwner();
        if (frozen || active != null) throw new IllegalStateException("registry is frozen or already lent");
        if (plugin == null || !plugin.matches("[a-z][a-z0-9_-]{0,63}")
                || plugin.equals("minecraft") || plugin.equals("calcite"))
            throw new IllegalArgumentException("invalid plugin namespace");
        active = new Stage(plugin);
        return active;
    }

    public void freeze() {
        checkOwner();
        if (active != null) throw new IllegalStateException("registry is lent");
        frozen = true;
    }

    public List<Entry> entries(int registry) {
        checkOwner();
        return List.copyOf(entries.getOrDefault(registry, List.of()));
    }

    private void checkOwner() {
        if (Thread.currentThread() != owner) throw new IllegalStateException("registry owner changed");
    }

    private static boolean validId(String name) {
        return name != null && name.length() <= 32767 && name.matches("[a-z0-9_.-]+:[a-z0-9_/.-]+");
    }

    /** Load-local changes become visible to later plugins only after finish(true). */
    public final class Stage implements AutoCloseable {
        private final String plugin;
        private final Map<Integer, List<Entry>> pending = new HashMap<>();
        private int remaining = LOAD_BUDGET;
        private Stage(String plugin) { this.plugin = plugin; }

        public Result register(int registry, String name, byte[] definition) {
            checkOwner();
            if (active != this || frozen) return new Result(WRONG_PHASE, 0);
            if (!DATA_REGISTRIES.contains(registry) || !stock.containsKey(registry))
                return new Result(CalciteV1.UNSUPPORTED, 0);
            if (name == null || definition == null) return new Result(BAD_ARGUMENT, 0);
            String full = name.indexOf(':') < 0 ? plugin + ":" + name : name;
            if (!validId(full) || !full.startsWith(plugin + ":")) return new Result(BAD_ARGUMENT, 0);
            if (stock.get(registry).contains(full)) return new Result(BAD_ARGUMENT, 0);
            if (resolve(registry, full) != null) return new Result(CONFLICT, 0);
            if (definition.length > MAX_DEFINITION) return new Result(BAD_ARGUMENT, 0);
            byte[] canonical = definition;
            try {
                if (definition.length == 0) canonical = NbtCodec.writeNetwork(new NbtCodec.CompoundTag(Map.of()));
                var reader = new PacketReader(canonical);
                var tag = NbtCodec.readNetwork(reader, new NbtCodec.Limits(128, 65_536, MAX_DEFINITION, 1_048_576));
                reader.finish();
                if (!(tag instanceof NbtCodec.CompoundTag)) return new Result(BAD_ARGUMENT, 0);
            } catch (IOException invalid) { return new Result(BAD_ARGUMENT, 0); }
            long cost = 2560L + 2L * full.length() + 4L * canonical.length;
            if (cost > remaining) return new Result(BUDGET, 0);
            var staged = pending.computeIfAbsent(registry, ignored -> new ArrayList<>());
            long index = (long) stock.get(registry).size() + entries.getOrDefault(registry, List.of()).size() + staged.size();
            if (index > 0xffff_ffffL) return new Result(BUDGET, 0);
            long handle = CalciteV1.Handle.make(6, index, registry + 1).raw();
            staged.add(new Entry(registry, full, handle, plugin, canonical));
            remaining -= (int) cost;
            return new Result(0, handle);
        }

        /** Resolves only custom entries. A null result leaves stock lookup to the host. */
        public Long resolve(int registry, String name) {
            checkOwner();
            if (name == null) return null;
            String full = name.indexOf(':') < 0 ? "minecraft:" + name : name;
            if (active == this) for (var e : pending.getOrDefault(registry, List.of()))
                if (e.name().equals(full)) return e.handle();
            for (var e : entries.getOrDefault(registry, List.of())) if (e.name().equals(full)) return e.handle();
            return null;
        }

        /** Returns a custom name, or null for an unknown or stock handle. */
        public String name(long raw) {
            checkOwner();
            var handle = new CalciteV1.Handle(raw);
            int registry = handle.generation() - 1;
            if (!handle.isKind(6) || !stock.containsKey(registry)) return null;
            long offset = handle.index() - stock.get(registry).size();
            var committed = entries.getOrDefault(registry, List.of());
            if (offset < 0) return null;
            if (offset < committed.size()) return committed.get((int) offset).name();
            offset -= committed.size();
            var staged = active == this ? pending.getOrDefault(registry, List.of()) : List.<Entry>of();
            return offset < staged.size() ? staged.get((int) offset).name() : null;
        }

        /** Block state numbering requires the typed block registry. */
        public int blockStates(long block, byte[] properties) { checkOwner(); return CalciteV1.UNSUPPORTED; }

        public void finish(boolean success) {
            checkOwner();
            if (active != this) throw new IllegalStateException("registry stage expired");
            if (success) for (var row : pending.entrySet())
                entries.computeIfAbsent(row.getKey(), ignored -> new ArrayList<>()).addAll(row.getValue());
            pending.clear();
            active = null;
        }

        @Override public void close() { checkOwner(); if (active == this) finish(false); }
    }
}
