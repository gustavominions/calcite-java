package calcite.plugin;

import calcite.runtime.PreparedCohortService;
import calcite.wire.LoginConfigurationSession;
import java.io.IOException;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.LongSupplier;

/** Owner-thread moderation state for explicitly bound global command and task callbacks. */
public final class CalciteV1ModerationHost {
    /** Persist the change and disconnect a newly banned player through the server's normal path. */
    @FunctionalInterface public interface Publisher {
        void publish(UUID id, CalciteV1Moderation.Ban before, CalciteV1Moderation.Ban after) throws IOException;
    }

    private final AtomicReference<Thread> owner = new AtomicReference<>();
    private final String epoch;
    private final LongSupplier clock;
    private final Map<UUID, CalciteV1Moderation.Ban> bans = new LinkedHashMap<>();
    private final Map<UUID, CalciteV1Moderation.Change> pending = new LinkedHashMap<>();
    private volatile Map<UUID, CalciteV1Moderation.Ban> admission;
    private long revision;
    private boolean inCall;
    private volatile boolean fenced;

    /** The clock must also be safe to read from connection threads. */
    public CalciteV1ModerationHost(String epoch, LongSupplier clock, Map<UUID, CalciteV1Moderation.Ban> initial) {
        this.epoch = Objects.requireNonNull(epoch);
        this.clock = Objects.requireNonNull(clock);
        var checked = new CalciteV1Moderation.Snapshot(epoch, clock.getAsLong(), initial, Set.of());
        bans.putAll(checked.bans());
        admission = Map.copyOf(bans);
        for (var ban : bans.values()) {
            if (ban.revision() < 0) throw new IllegalArgumentException("negative ban revision");
            revision = Math.max(revision, ban.revision());
        }
    }

    private void check() {
        Thread current = Thread.currentThread();
        owner.compareAndSet(null, current);
        if (current != owner.get() || fenced) throw new IllegalStateException("moderation host unavailable");
    }

    private CalciteV1Moderation.Ban active(UUID id, long now) {
        var ban = bans.get(id);
        return ban != null && (ban.expires() == null || ban.expires() >= now) ? ban : null;
    }

    public boolean banned(UUID id) { check(); return active(Objects.requireNonNull(id), clock.getAsLong()) != null; }

    /** Check the published ban snapshot after authoritative authentication on the connection thread. */
    public LoginConfigurationSession.SessionVerifier verifier(LoginConfigurationSession.SessionVerifier next) {
        Objects.requireNonNull(next);
        return (name, digest, address) -> {
            var profile = next.verify(name, digest, address);
            if (profile.isEmpty() || fenced) return java.util.Optional.empty();
            var ban = admission.get(profile.orElseThrow().id());
            return ban != null && (ban.expires() == null || ban.expires() >= clock.getAsLong())
                    ? java.util.Optional.empty() : profile;
        };
    }

    /** Apply proposals after the peer turn and reject banned sessions on the next turn. */
    public PreparedCohortService.AfterTick cohort(PreparedCohortService.AfterTick next, Publisher publisher) {
        Objects.requireNonNull(next); Objects.requireNonNull(publisher);
        return new PreparedCohortService.AfterTick() {
            @Override public void worldOpened(PreparedCohortService.TicketedWorld world) throws IOException {
                next.worldOpened(world);
            }
            @Override public void beforeTick(long tick) throws IOException { next.beforeTick(tick); }
            @Override public boolean allowPlayer(UUID id) { return !banned(id) && next.allowPlayer(id); }
            @Override public int operatorLevel(UUID id) { return next.operatorLevel(id); }
            @Override public PreparedCohortService.PlacementDecision blockPlacement(
                    PreparedCohortService.BlockPlacement event)throws IOException { return next.blockPlacement(event); }
            @Override public boolean listensForStockMenuDrop(){return next.listensForStockMenuDrop();}
    @Override public PreparedCohortService.StockMenuDropDecision stockMenuDrop(PreparedCohortService.StockMenuDrop event)throws IOException{return next.stockMenuDrop(event);}
    @Override public boolean listensForInventoryClick(){return next.listensForInventoryClick();}
            @Override public boolean inventoryClick(PreparedCohortService.InventoryClick event)throws IOException{
                return next.inventoryClick(event);
            }
            @Override public PreparedCohortService.BreakDecision blockBreak(
                    PreparedCohortService.BlockBreak event)throws IOException { return next.blockBreak(event); }
            @Override public boolean allowProjectileHit(String dimension,calcite.runtime.LiveItemEntities.ProjectileImpact impact)
                    throws IOException { return next.allowProjectileHit(dimension,impact); }
            @Override public boolean allowNaturalSpawn(String dimension,calcite.runtime.LiveItemEntities.NaturalSpawn spawn)
                    throws IOException { return next.allowNaturalSpawn(dimension,spawn); }
            @Override public boolean allowBreedingSpawn(String dimension,calcite.runtime.LiveItemEntities.NaturalSpawn spawn)
                    throws IOException { return next.allowBreedingSpawn(dimension,spawn); }
            @Override public calcite.wire.PlayCommandSuggestions.Response suggestions(PreparedCohortService.Player player,
                    calcite.wire.PlayCommandSuggestions.Request request)throws IOException {
                return next.suggestions(player,request);
            }
            @Override public calcite.wire.PlayCommandSuggestions.Response suggestions(PreparedCohortService.Player player,
                    calcite.wire.PlayCommandSuggestions.Request request,
                    java.util.function.Supplier<java.util.List<PreparedCohortService.Player>> roster)throws IOException {
                return next.suggestions(player,request,roster);
            }
            @Override public java.util.Optional<String> preprocessCommand(PreparedCohortService.Player player,String command)throws IOException{
                return next.preprocessCommand(player,command);
            }
            @Override public java.util.Optional<java.util.List<byte[]>> command(PreparedCohortService.Player player,
                    String command) throws IOException { return next.command(player, command); }
            @Override public java.util.Optional<java.util.List<byte[]>> command(PreparedCohortService.Player player,
                    String command,List<PreparedCohortService.Player> players,
                    PreparedCohortService.CommandAccess access)throws IOException {
                return next.command(player,command,players,access);
            }
            @Override public calcite.wire.CommandTreePacket.Tree commandTree(PreparedCohortService.Player player,
                    calcite.wire.CommandTreePacket.Tree stock) { return next.commandTree(player, stock); }
            @Override public java.util.List<PreparedCohortService.Transfer> transfers(long tick,
                    List<PreparedCohortService.Player> players) throws IOException { return next.transfers(tick, players); }
            @Override public void transferred(PreparedCohortService.TransferResult result) throws IOException {
                next.transferred(result);
            }
            @Override public void interacted(PreparedCohortService.Interaction interaction) throws IOException {
                next.interacted(interaction);
            }
            @Override public boolean allowResidentInteraction(PreparedCohortService.ResidentInteraction interaction)throws IOException {
                return next.allowResidentInteraction(interaction);
            }
            @Override public boolean allowInteraction(PreparedCohortService.Interaction interaction)throws IOException {
                return next.allowInteraction(interaction);
            }
            @Override public boolean continuePlaying(long tick, List<PreparedCohortService.Player> players) throws IOException {
                barrier(publisher);
                return next.continuePlaying(tick, players);
            }
            @Override public int locatorTeamColor(String profile){return next.locatorTeamColor(profile);}
            @Override public calcite.runtime.StockSignedMessageCommands.Names shutdownNames(List<PreparedCohortService.Player> players) {
                return next.shutdownNames(players);
            }

            @Override public void stopped() throws IOException {
                try { barrier(publisher); } finally { next.stopped(); }
            }
        };
    }

    /** Wrap only command/task hooks authorized to use moderation. Other hooks remain unbound. */
    public CalciteV1EndpointSession.Hook wrap(String plugin, CalciteV1EndpointSession.Hook hook) {
        Objects.requireNonNull(plugin); Objects.requireNonNull(hook);
        return (call, core) -> {
            if (call.phase() != CalciteV1EndpointSession.Phase.CALL) return hook.invoke(call, core);
            check();
            if (inCall) throw new IllegalStateException("moderation callback re-entry");
            var snapshot = new CalciteV1Moderation.Snapshot(epoch, clock.getAsLong(), bans, pending.keySet());
            try (var transaction = CalciteV1Moderation.begin(snapshot, call.token(), plugin)) {
                core.bindModeration(transaction);
                inCall = true;
                int status;
                try { status = hook.invoke(call, core); }
                finally { inCall = false; }
                for (var change : transaction.finish(status >= 0)) pending.put(change.id(), change);
                return status;
            }
        };
    }

    /** Apply accepted calls at the server barrier. A failed publication fences further operations. */
    public void barrier(Publisher publisher) throws IOException {
        check(); Objects.requireNonNull(publisher);
        if (inCall) throw new IllegalStateException("cannot publish during a moderation callback");
        long now = clock.getAsLong();
        var changes = java.util.List.copyOf(pending.values());
        for (var change : changes) {
            var before = active(change.id(), now);
            CalciteV1Moderation.Ban after;
            if (change instanceof CalciteV1Moderation.Create create) {
                if (before != null) { pending.remove(change.id()); continue; }
                if (revision == Long.MAX_VALUE) { fenced = true; throw new IOException("ban revision exhausted"); }
                after = new CalciteV1Moderation.Ban(create.name(), create.source(), create.created(), create.expires(),
                        create.reason(), ++revision);
            } else {
                var pardon = (CalciteV1Moderation.Pardon) change;
                if (before == null || before.revision() != pardon.revision()) { pending.remove(change.id()); continue; }
                after = null;
            }
            try { publisher.publish(change.id(), before, after); }
            catch (IOException | RuntimeException failure) { fenced = true; throw failure; }
            if (after == null) bans.remove(change.id()); else bans.put(change.id(), after);
            admission = Map.copyOf(bans);
            pending.remove(change.id());
        }
    }
}
