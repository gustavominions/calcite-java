package calcite.plugin;

import java.util.Objects;
import java.util.UUID;
import java.util.function.LongFunction;

/**
 * Permission ABI service for a trusted host. The host resolves live player handles and owns
 * invocation completion. This service does not load or execute plugins.
 */
public final class CalciteV1PermissionService {
    public record Subject(UUID uuid, int operatorLevel) {
        public Subject { Objects.requireNonNull(uuid); }
    }

    @FunctionalInterface
    public interface Provider {
        PluginHost.PermissionAnswer answer(long handle, UUID uuid, String node);
        default boolean restrictDefaults() { return false; }
        default long version() { return 0; }
    }

    private final Thread owner = Thread.currentThread();
    private PluginPermissions permissions = new PluginPermissions();
    private final LongFunction<Subject> players;
    private final Provider provider;
    private Loan active;

    /** The resolver must reject stale handles by returning null. */
    public CalciteV1PermissionService(LongFunction<Subject> players, Provider provider) {
        this.players = Objects.requireNonNull(players);
        this.provider = provider == null ? (handle, uuid, node) -> PluginHost.PermissionAnswer.DEFAULT : provider;
    }

    public Loan begin(CalciteV1.Invocation invocation, String plugin) {
        requireIdle();
        Objects.requireNonNull(invocation);
        if (plugin == null || !plugin.matches("[a-z][a-z0-9_-]{0,63}")
                || plugin.equals("minecraft") || plugin.equals("calcite"))
            throw new IllegalArgumentException("invalid plugin ID");
        active = new Loan(invocation, plugin);
        return active;
    }

    public void forgetPlugin(String plugin) {
        requireIdle();
        permissions.removeOwner(Objects.requireNonNull(plugin));
    }

    public long version() { requireOwner(); return permissions.version() + provider.version(); }

    boolean anyOpenDefaults() { requireIdle(); return permissions.anyOpenDefaults(); }

    private boolean allows(PluginPermissions nodes, long player, Subject subject, String node) {
        var answer = Objects.requireNonNull(provider.answer(player, subject.uuid(), node));
        if (answer == PluginHost.PermissionAnswer.DEFAULT && provider.restrictDefaults()
                && subject.operatorLevel() < PluginPermissions.OP_LEVEL_4) return false;
        return nodes.allows(node, subject.operatorLevel(), answer);
    }

    /** Resolve a live command sender using the same provider and defaults as permission_check. */
    public boolean allows(long player, String node) {
        requireIdle();
        if (node == null || node.isEmpty()) return node != null;
        if (!PluginPermissions.validNode(node)) return false;
        Subject subject = players.apply(player);
        return subject != null && allows(permissions, player, subject, node);
    }

    private void requireOwner() {
        if (Thread.currentThread() != owner) throw new IllegalStateException("permission service thread mismatch");
    }

    private void requireIdle() {
        requireOwner();
        if (active != null) throw new IllegalStateException("permission service is already lent");
    }

    /** A single invocation. Closing without finish(true) drops all registrations. */
    public final class Loan implements AutoCloseable {
        private final String plugin;
        private final CalciteV1Core core;
        private final CalciteV1Core.PermissionRecords records;
        private PluginPermissions staged;

        private Loan(CalciteV1.Invocation invocation, String plugin) {
            this.plugin = plugin;
            records = new CalciteV1Core.PermissionRecords() {
                @Override public int register(String name, int level, boolean namespace) {
                    return Loan.this.register(name, level, namespace);
                }
                @Override public int check(long player, String node) { return Loan.this.check(player, node); }
            };
            core = CalciteV1Core.permissionLoan(invocation, plugin, records);
        }

        CalciteV1Core.PermissionRecords records() { requireLive(); return records; }

        public int dispatch(int id, CalciteV1.ContextToken token, byte[] memory, long... args) {
            requireLive();
            return core.dispatch(id, token, memory, args);
        }

        private int register(String name, int level, boolean namespace) {
            requireLive();
            if (staged == null) staged = permissions.copy();
            return staged.register(plugin, new PluginPermissions.Registration(name, level, namespace));
        }

        private int check(long player, String node) {
            requireLive();
            Subject subject = players.apply(player);
            if (subject == null) return -3; // stale handle
            return allows(staged == null ? permissions : staged, player, subject, node) ? 1 : 0;
        }

        /** Publish only after the host has accepted the enclosing callback. */
        public void finish(boolean success) {
            requireLive();
            if (success && staged != null) permissions = staged;
            core.close();
            active = null;
        }

        private void requireLive() {
            requireOwner();
            if (active != this) throw new IllegalStateException("permission loan expired");
        }

        @Override public void close() {
            requireOwner();
            if (active == this) finish(false);
        }
    }
}
