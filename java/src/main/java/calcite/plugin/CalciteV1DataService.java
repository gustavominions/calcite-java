package calcite.plugin;

import calcite.wire.NbtCodec;
import calcite.wire.PacketReader;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Transactional data ABI binding for global, player, world and chunk records. The host supplies live
 * handle resolution and flushes the Java snapshot store at its save boundary. Files are Java-only.
 */
public final class CalciteV1DataService implements AutoCloseable {
    public interface Owners {
        UUID player(long handle);
        String world(long handle);
        /** Resolve a host-issued chunk available to this call, or return null. */
        default CalciteV1ChunkView.Location chunk(CalciteV1.ContextToken token, long handle) { return null; }
    }

    private static final NbtCodec.Limits NBT_LIMITS = new NbtCodec.Limits(128, 1_048_576, 1_048_576, 1_048_576);
    private final Thread owner = Thread.currentThread();
    private final Path root;
    private final Owners owners;
    private final Map<String, PluginDataStore> stores = new HashMap<>();
    private Loan active;
    private boolean closed;

    /** Use a dedicated directory, with this service as its sole writer. */
    public CalciteV1DataService(Path root, Owners owners) throws IOException {
        this.root = Objects.requireNonNull(root).toAbsolutePath().normalize();
        this.owners = Objects.requireNonNull(owners);
        Files.createDirectories(this.root);
        if (Files.isSymbolicLink(this.root)) throw new IOException("data root is a symbolic link");
    }

    public Loan begin(CalciteV1.Invocation invocation, String plugin, byte[] input) throws IOException {
        idle();
        Objects.requireNonNull(invocation);
        Objects.requireNonNull(input);
        if (plugin == null || !plugin.matches("[a-z][a-z0-9_-]{0,63}")
                || plugin.equals("minecraft") || plugin.equals("calcite"))
            throw new IllegalArgumentException("invalid plugin ID");
        PluginDataStore store = stores.get(plugin);
        if (store == null) {
            Path dir = root.resolve(plugin);
            store = Files.exists(dir, LinkOption.NOFOLLOW_LINKS)
                    ? new PluginDataStore(dir, true) : new PluginDataStore(dir);
            stores.put(plugin, store);
        }
        active = new Loan(invocation, plugin, input, store);
        return active;
    }

    public void forgetPlayer(UUID player) {
        idle();
        String id = Objects.requireNonNull(player).toString();
        for (var store : stores.values()) store.forgetSession(PluginDataKey.Owner.PLAYER, id);
    }

    public void forgetChunk(String world, int x, int z) {
        idle();
        String id = PluginDataKey.chunkId(world, x, z);
        for (var store : stores.values()) store.forgetSession(PluginDataKey.Owner.CHUNK, id);
    }

    public void forgetWorld(String world) {
        idle();
        for (var store : stores.values()) store.forgetSession(PluginDataKey.Owner.WORLD, Objects.requireNonNull(world));
    }

    /** Retire transient records for one unloaded plugin. Saved records remain flushable. */
    public void forgetPlugin(String plugin) {
        idle();
        var store=stores.get(Objects.requireNonNull(plugin));
        if (store!=null) store.forgetSessions();
    }

    public void flush() throws IOException {
        idle();
        IOException failure = null;
        for (var store : stores.values()) {
            try { store.flush(); }
            catch (IOException e) {
                if (failure == null) failure = e; else failure.addSuppressed(e);
            }
        }
        if (failure != null) throw failure;
    }

    private void onOwner() {
        if (Thread.currentThread() != owner) throw new IllegalStateException("data service thread mismatch");
    }

    private void idle() {
        onOwner();
        if (closed || active != null) throw new IllegalStateException("data service closed or lent");
    }

    @Override public void close() throws IOException {
        onOwner();
        if (closed) return;
        flush();
        closed = true;
        stores.clear();
    }

    public final class Loan implements AutoCloseable {
        private final CalciteV1Core core;
        private final CalciteV1Core.SessionRecords records;
        private final PluginDataStore store;
        private final CalciteV1.ContextToken token;
        private final boolean global;
        private java.util.function.LongFunction<CalciteV1ChunkView.Location> regionalChunks;
        void bindChunks(java.util.function.LongFunction<CalciteV1ChunkView.Location> resolver) {
            live();
            if (token.scope() != CalciteV1.Scope.REGION.code() || regionalChunks != null)
                throw new IllegalStateException("invalid chunk record loan");
            regionalChunks = Objects.requireNonNull(resolver);
        }
        private final Map<PluginDataKey, Optional<byte[]>> changes = new LinkedHashMap<>();
        private int bytes;

        private Loan(CalciteV1.Invocation invocation, String plugin, byte[] input, PluginDataStore store) {
            this.store = store;
            token = invocation.token();
            global = token.scope() == CalciteV1.Scope.GLOBAL.code();
            records = new CalciteV1Core.SessionRecords() {
                @Override public CalciteV1Core.SessionRead read(long kind, long raw, long lifetime, String name) {
                    return Loan.this.read(kind, raw, lifetime, name);
                }
                @Override public int write(long kind, long raw, long lifetime, String name, byte[] memory, long ptr, long count) {
                    return Loan.this.write(kind, raw, lifetime, name, memory, ptr, count);
                }
                @Override public int remove(long kind, long raw, long lifetime, String name) {
                    return Loan.this.remove(kind, raw, lifetime, name);
                }
            };
            core = CalciteV1Core.dataLoan(invocation, plugin, input, records);
        }

        CalciteV1Core.SessionRecords records() { live(); return records; }

        private void live() {
            onOwner();
            if (active != this) throw new IllegalStateException("data loan expired");
        }

        public int dispatch(int id, CalciteV1.ContextToken token, byte[] memory, long... args) {
            live();
            return core.dispatch(id, token, memory, args);
        }

        private PluginDataKey key(long kind, long raw, long lifetime, String name) {
            var life = lifetime == 0 ? PluginDataKey.Lifetime.SAVED : PluginDataKey.Lifetime.SESSION;
            if (kind == 0) return raw == 0 ? PluginDataKey.global(life, name) : null;
            int expected = switch ((int) kind) { case 1 -> 1; case 2 -> 2; case 3 -> 4; case 4 -> 3; default -> 0; };
            if (expected == 0 || !new CalciteV1.Handle(raw).isKind(expected)) return null;
            if (kind == 1) {
                UUID id = owners.player(raw);
                return id == null ? null : PluginDataKey.player(id, life, name);
            }
            if (kind == 3) {
                var chunk = regionalChunks == null ? owners.chunk(token,raw) : regionalChunks.apply(raw);
                return chunk == null ? null : PluginDataKey.chunk(chunk.world(), chunk.position().x(),
                        chunk.position().z(), life, name);
            }
            if (kind == 4) {
                String id = owners.world(raw);
                return id == null ? null : PluginDataKey.world(id, life, name);
            }
            return null;
        }

        private int invalid(long kind, long raw, String name) {
            if (name.isEmpty() || name.getBytes(StandardCharsets.UTF_8).length > 256 || name.indexOf('\0') >= 0
                    || kind == 0 && raw != 0) return -1;
            int expected = switch ((int) kind) { case 1 -> 1; case 2 -> 2; case 3 -> 4; case 4 -> 3; default -> 0; };
            return expected != 0 && !new CalciteV1.Handle(raw).isKind(expected) ? -2 : -3;
        }

        private Optional<byte[]> visible(PluginDataKey key) {
            var staged = changes.get(key);
            return staged == null ? store.get(key) : staged.map(byte[]::clone);
        }

        private CalciteV1Core.SessionRead read(long kind, long raw, long lifetime, String name) {
            live();
            PluginDataKey key;
            try { key = key(kind, raw, lifetime, name); }
            catch (IllegalArgumentException badName) { return new CalciteV1Core.SessionRead(-1, new byte[0]); }
            if (key == null) return new CalciteV1Core.SessionRead(invalid(kind, raw, name), new byte[0]);
            return new CalciteV1Core.SessionRead(0, visible(key).orElseGet(() -> new byte[0]));
        }

        private int write(long kind, long raw, long lifetime, String name, byte[] memory, long ptr, long count) {
            live();
            PluginDataKey key;
            try { key = key(kind, raw, lifetime, name); }
            catch (IllegalArgumentException badName) { return -1; }
            if (key == null) return invalid(kind, raw, name);
            if (count > PluginDataStore.MAX_RECORD_BYTES) return -1;
            if (count == 0) return -14;
            try {
                var reader = new PacketReader(Arrays.copyOfRange(memory, (int) ptr, (int) (ptr + count)));
                var tag = NbtCodec.readNetwork(reader, NBT_LIMITS);
                reader.finish();
                if (!(tag instanceof NbtCodec.CompoundTag)) return -14;
                byte[] canonical = NbtCodec.writeNetwork(tag);
                if (canonical.length > PluginDataStore.MAX_RECORD_BYTES) return -14;
                return stage(key, Optional.of(canonical));
            } catch (IOException malformed) { return -14; }
        }

        private int remove(long kind, long raw, long lifetime, String name) {
            live();
            PluginDataKey key;
            try { key = key(kind, raw, lifetime, name); }
            catch (IllegalArgumentException badName) { return -1; }
            if (key == null) return invalid(kind, raw, name);
            if (global && visible(key).isEmpty()) return -9;
            return stage(key, Optional.empty());
        }

        private int stage(PluginDataKey key, Optional<byte[]> value) {
            var previous = changes.get(key);
            int next = bytes + value.map(v -> v.length).orElse(0)
                    - (previous == null ? 0 : previous.map(v -> v.length).orElse(0));
            if (next > 8 * 1_048_576 || previous == null && changes.size() >= 1024) return -15;
            changes.put(key, value);
            bytes = next;
            return 0;
        }

        /** Commit accepted effects to memory. Call flush at the host's save boundary. */
        public void finish(boolean success) {
            live();
            try { if (success) store.apply(changes); }
            finally { core.close(); active = null; }
        }

        @Override public void close() { onOwner(); if (active == this) finish(false); }
    }
}
