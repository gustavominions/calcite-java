package calcite.plugin;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Load-time ownership and selection for the permissions provider. Other provider kinds are unbound. */
public final class CalciteV1Providers {
    private static final int BAD_ARGUMENT = -1, BAD_HANDLE = -2, WRONG_PHASE = -6, CONFLICT = -12;
    private static final int PERMISSIONS = 12, REPLACE = 1;
    private final Thread owner = Thread.currentThread();
    private final List<Claim> claims = new ArrayList<>();
    private Stage active;
    private boolean frozen, answering;
    private long nextPluginIndex;

    public record Result(int status, long handle) {}
    public record Claim(String plugin, long handle, int priority) {}

    /** Host callback must enter the selected plugin in a fresh REGION provider invocation. */
    @FunctionalInterface public interface Invoker {
        Reply call(Claim claim, byte[] input);
    }
    public record Reply(int status, byte[] output) {
        public Reply { output = output.clone(); }
        @Override public byte[] output() { return output.clone(); }
    }

    public Stage begin(String plugin, long pluginIndex) {
        checkOwner();
        if (frozen || active != null) throw new IllegalStateException("providers are frozen or already lent");
        if (plugin == null || !plugin.matches("[a-z][a-z0-9_-]{0,63}") || pluginIndex < 0 || pluginIndex > 0xffff_ffffL)
            throw new IllegalArgumentException("invalid plugin identity");
        for (var claim : claims)
            if (claim.plugin().equals(plugin) || new CalciteV1.Handle(claim.handle()).index() == pluginIndex)
                throw new IllegalArgumentException("duplicate plugin identity");
        active = new Stage(plugin, pluginIndex);
        return active;
    }

    /** Allocate a stable index in attempted load order. Failed loads leave a gap. */
    public Stage begin(String plugin) {
        checkOwner();
        if (nextPluginIndex > 0xffff_ffffL) throw new IllegalStateException("plugin indices exhausted");
        return begin(plugin, nextPluginIndex++);
    }

    public void freeze() {
        checkOwner();
        if (active != null) throw new IllegalStateException("providers are lent");
        frozen = true;
    }

    /** Remove a disabled provider from subsequent selections. */
    public void forget(String plugin) {
        checkOwner();
        if (active != null) throw new IllegalStateException("providers are lent");
        claims.removeIf(claim -> claim.plugin().equals(plugin));
    }

    /** Higher priority wins, with the earliest committed load winning ties. */
    public Claim select(String operatorOverride) {
        checkOwner();
        Claim winner = null;
        for (var claim : claims) {
            if (claim.plugin().equals(operatorOverride)) return claim;
            if (winner == null || claim.priority() > winner.priority()) winner = claim;
        }
        return winner;
    }

    /** Supply this bridge to the permission service after all load stages have settled. */
    public CalciteV1PermissionService.Provider permissions(String operatorOverride, Invoker invoker) {
        Objects.requireNonNull(invoker);
        return (player, uuid, node) -> {
            checkOwner();
            var winner = select(operatorOverride);
            if (winner == null || answering || !PluginPermissions.validNode(node)) return PluginHost.PermissionAnswer.DEFAULT;
            byte[] text = node.getBytes(StandardCharsets.UTF_8);
            byte[] input = ByteBuffer.allocate(12 + text.length).order(ByteOrder.LITTLE_ENDIAN)
                    .putInt(0).putLong(player).put(text).array();
            answering = true;
            try {
                Reply reply = invoker.call(winner, input);
                if (reply == null || reply.status() < 0) return PluginHost.PermissionAnswer.DENIED;
                if (reply.output().length != 1) return PluginHost.PermissionAnswer.DEFAULT;
                return switch (reply.output()[0]) {
                    case 0 -> PluginHost.PermissionAnswer.DENIED;
                    case 1 -> PluginHost.PermissionAnswer.GRANTED;
                    default -> PluginHost.PermissionAnswer.DEFAULT;
                };
            } catch (RuntimeException failure) {
                return PluginHost.PermissionAnswer.DENIED;
            } finally { answering = false; }
        };
    }

    private void checkOwner() {
        if (Thread.currentThread() != owner) throw new IllegalStateException("provider owner changed");
    }

    public final class Stage implements AutoCloseable {
        private final String plugin;
        private final long pluginIndex;
        private Claim pending;
        private Stage(String plugin, long pluginIndex) { this.plugin = plugin; this.pluginIndex = pluginIndex; }

        public Result claim(int kind, String target, int mode, int priority) {
            checkOwner();
            if (active != this || frozen) return new Result(WRONG_PHASE, 0);
            if (kind != PERMISSIONS) return new Result(CalciteV1.UNSUPPORTED, 0);
            if (target == null || (!target.isEmpty() && !target.equals("*")) || mode != REPLACE)
                return new Result(BAD_ARGUMENT, 0);
            if (pending != null) return new Result(CONFLICT, 0);
            long handle = CalciteV1.Handle.make(15, pluginIndex, 1).raw();
            pending = new Claim(plugin, handle, priority);
            return new Result(0, handle);
        }

        /** The permissions provider has no named operation mask. */
        public int limit(long raw, int ops) {
            checkOwner();
            return new CalciteV1.Handle(raw).isKind(15) ? CalciteV1.UNSUPPORTED : BAD_HANDLE;
        }

        public void finish(boolean success) {
            checkOwner();
            if (active != this) throw new IllegalStateException("provider stage expired");
            if (success && pending != null) claims.add(pending);
            pending = null;
            active = null;
        }

        @Override public void close() { checkOwner(); if (active == this) finish(false); }
    }
}
