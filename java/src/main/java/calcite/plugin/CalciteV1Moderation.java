package calcite.plugin;

import calcite.wire.NbtCodec;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Synced moderation ABI 202–204. The trusted host supplies a command/task snapshot, attaches the
 * transaction to the matching core with {@link CalciteV1Core#bindModeration}, and calls
 * {@link Transaction#finish(boolean)} with the callback's success result. Reads see the original snapshot.
 * Successful changes are proposals that the host must revalidate against its live epoch, pending
 * changes and revisions before applying them to its access store. No files or player sessions are
 * changed here. The host must only bind command or task invocations.
 *
 * <p>This adapter bounds snapshots to 65,536 bans and pending IDs, a transaction to 1,024 changes
 * and 8 MiB of effect charges, and text inputs to 4 KiB. The extra bounds can reject requests the
 * upstream host accepts. Names, expiry rounding and entry comparisons follow the pinned source.
 */
public final class CalciteV1Moderation {
    private static final int MAX_BANS = 65_536, MAX_CHANGES = 1024, EFFECT_BYTES = 8 * 1_048_576,
            EFFECT_OVERHEAD = 256, MAX_REASON = 4096;
    private static final long LAST_EXPIRY = 253_402_300_799_000L;
    private CalciteV1Moderation() {}

    /** Nullable expiry and reason represent a permanent ban and the default reason. */
    public record Ban(String name, String source, long created, Long expires, String reason, long revision) {
        public Ban {
            Objects.requireNonNull(name); Objects.requireNonNull(source);
            if (name.getBytes(StandardCharsets.UTF_8).length > MAX_REASON
                    || source.getBytes(StandardCharsets.UTF_8).length > MAX_REASON
                    || reason != null && reason.getBytes(StandardCharsets.UTF_8).length > MAX_REASON)
                throw new IllegalArgumentException("ban snapshot exceeds text bounds");
        }
    }

    /** Pending IDs are writes from previously accepted calls awaiting the host barrier. */
    public record Snapshot(String epoch, long nowMillis, Map<UUID, Ban> bans, Set<UUID> pending) {
        public Snapshot {
            Objects.requireNonNull(epoch);
            if (epoch.isEmpty() || epoch.getBytes(StandardCharsets.UTF_8).length > 128 || nowMillis < 0
                    || bans.size() > MAX_BANS || pending.size() > MAX_BANS)
                throw new IllegalArgumentException("invalid moderation snapshot");
            bans = Map.copyOf(bans); pending = Set.copyOf(pending);
        }
    }

    public sealed interface Change permits Create, Pardon { UUID id(); }
    /** The authoritative access store assigns a fresh revision when it accepts the creation. */
    public record Create(UUID id, String name, String source, long created, Long expires,
                         String reason, boolean allowLoginOnExpiry) implements Change {}
    /** The host must compare this revision and epoch against its current access store. */
    public record Pardon(UUID id, long revision) implements Change {}

    /** Bind one non-load GLOBAL command or task. Closing without finish(true) discards proposals. */
    public static Transaction begin(Snapshot snapshot, CalciteV1.Invocation invocation, String plugin) {
        return begin(snapshot,Objects.requireNonNull(invocation).token(),plugin);
    }

    public static Transaction begin(Snapshot snapshot, CalciteV1.ContextToken token, String plugin) {
        Objects.requireNonNull(snapshot); Objects.requireNonNull(token); Objects.requireNonNull(plugin);
        if (token.raw() == 0 || token.inLoad() || token.scope() != CalciteV1.Scope.GLOBAL.code()
                || !plugin.matches("[a-z][a-z0-9_-]{0,63}") || plugin.equals("minecraft") || plugin.equals("calcite"))
            throw new IllegalArgumentException("moderation requires a global command or task binding");
        return new Transaction(snapshot, token, plugin);
    }

    public static final class Transaction implements AutoCloseable {
        private final Thread owner = Thread.currentThread();
        private final Snapshot snapshot;
        private final CalciteV1.ContextToken token;
        private final String plugin;
        private final Map<UUID, Change> changes = new LinkedHashMap<>();
        private int remaining = EFFECT_BYTES;
        private boolean live = true, attached;

        private Transaction(Snapshot snapshot, CalciteV1.ContextToken token, String plugin) {
            this.snapshot = snapshot; this.token = token; this.plugin = plugin;
        }

        void attach(CalciteV1.ContextToken offered, byte[] pluginId) {
            live();
            if (attached || !token.equals(offered) || !Arrays.equals(plugin.getBytes(StandardCharsets.UTF_8), pluginId))
                throw new IllegalArgumentException("moderation transaction does not match this invocation");
            attached = true;
        }

        private void live() {
            if (Thread.currentThread() != owner || !live) throw new IllegalStateException("moderation transaction expired");
        }

        private Ban active(UUID id) {
            var ban = snapshot.bans().get(id);
            return ban != null && (ban.expires() == null || ban.expires() >= snapshot.nowMillis()) ? ban : null;
        }

        private String entry(UUID id, Ban ban) {
            return snapshot.epoch() + ":" + id + ":" + Long.toUnsignedString(ban.revision());
        }

        private boolean conflict(UUID id) { return snapshot.pending().contains(id) || changes.containsKey(id); }

        private int stage(Change change, int bytes) {
            if (changes.size() >= MAX_CHANGES || bytes > remaining - EFFECT_OVERHEAD) return -15;
            remaining -= EFFECT_OVERHEAD + bytes;
            changes.put(change.id(), change);
            return 0;
        }

        int create(UUID id, String name, long expires, String reason) {
            live();
            if (name.isEmpty() || name.length() > 16 || name.chars().anyMatch(c -> c <= 32 || c >= 127)
                    || reason.getBytes(StandardCharsets.UTF_8).length > MAX_REASON) return -1;
            if (conflict(id)) return -12;
            long now = snapshot.nowMillis();
            if (expires != 0 && (expires <= now || expires < 0 || expires > LAST_EXPIRY)) return -1;
            if (active(id) != null) return -12;
            if (!snapshot.bans().containsKey(id) && snapshot.bans().size() + snapshot.pending().size() + changes.size() >= MAX_BANS)
                return -15;
            Long deadline = expires == 0 ? null : ((expires + 999) / 1000) * 1000;
            return stage(new Create(id, name, plugin, (now / 1000) * 1000, deadline,
                    reason.isEmpty() ? null : reason, expires != 0),
                    name.getBytes(StandardCharsets.UTF_8).length + reason.getBytes(StandardCharsets.UTF_8).length);
        }

        record Read(int status, byte[] bytes) {}

        Read read(UUID id) {
            live();
            var ban = active(id);
            if (ban == null) return new Read(-9, new byte[0]);
            var fields = new LinkedHashMap<String, NbtCodec.Tag>();
            fields.put("entry", new NbtCodec.StringTag(entry(id, ban)));
            fields.put("name", new NbtCodec.StringTag(ban.name()));
            fields.put("source", new NbtCodec.StringTag(ban.source()));
            fields.put("created", new NbtCodec.LongTag(ban.created()));
            if (ban.expires() != null) fields.put("expires", new NbtCodec.LongTag(ban.expires()));
            if (ban.reason() != null) fields.put("reason", new NbtCodec.StringTag(ban.reason()));
            try { return new Read(0, NbtCodec.writeNetwork(new NbtCodec.CompoundTag(fields))); }
            catch (IOException e) { return new Read(-14, new byte[0]); }
        }

        int pardon(UUID id, String entry) {
            live();
            if (conflict(id)) return -12;
            var ban = active(id);
            if (ban == null) return -9;
            if (!entry(id, ban).equals(entry)) return -12;
            return stage(new Pardon(id, ban.revision()), 0);
        }

        /** Return proposals only on success. The host must revalidate against its live epoch and revisions. */
        public List<Change> finish(boolean success) {
            live();
            var result = success ? List.copyOf(new ArrayList<>(changes.values())) : List.<Change>of();
            changes.clear(); live = false;
            return result;
        }

        @Override public void close() {
            if (Thread.currentThread() != owner) throw new IllegalStateException("moderation transaction owner mismatch");
            if (live) finish(false);
        }
    }
}
