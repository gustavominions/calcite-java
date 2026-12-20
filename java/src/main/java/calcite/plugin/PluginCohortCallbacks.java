package calcite.plugin;

import calcite.runtime.PreparedCohortService;
import calcite.wire.PlayPeerInteraction;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Adapts paired cohort interactions to the trusted Java plugin SPI. A cancelled event suppresses
 * the downstream interaction callback. The cohort currently provides notification after pairing;
 * it does not use this decision to undo gameplay or network effects.
 */
public final class PluginCohortCallbacks implements PreparedCohortService.AfterTick {
    private final PluginHost plugins;
    private final PreparedCohortService.AfterTick next;
    private final Map<UUID, PreparedCohortService.Player> online = new LinkedHashMap<>();

    public PluginCohortCallbacks(PluginHost plugins, PreparedCohortService.AfterTick next) {
        this.plugins = Objects.requireNonNull(plugins);
        this.next = Objects.requireNonNull(next);
    }

    @Override public void worldOpened(PreparedCohortService.TicketedWorld world) throws IOException {
        next.worldOpened(world);
    }

    @Override public void beforeTick(long tick) throws IOException {
        plugins.advanceTick(tick);
        next.beforeTick(tick);
    }

    @Override public boolean allowPlayer(UUID id) { return next.allowPlayer(id); }

    @Override public boolean allowConsumption(PreparedCohortService.Player player,calcite.wire.ScalarItemStacks.Stack item)
            throws IOException {
        return next.allowConsumption(player,item);
    }

    @Override public boolean allowHeldSelection(PreparedCohortService.Player player,int oldSlot,int requested)throws IOException {
        return next.allowHeldSelection(player,oldSlot,requested);
    }

    @Override public List<PreparedCohortService.Transfer> transfers(long tick,
            List<PreparedCohortService.Player> players) throws IOException {
        return next.transfers(tick, players);
    }

    @Override public void transferred(PreparedCohortService.TransferResult result) throws IOException {
        next.transferred(result);
    }

    @Override public void changedWorld(PreparedCohortService.Player player,String from)throws IOException {
        next.changedWorld(player,from);
    }

    @Override public Optional<List<byte[]>> command(PreparedCohortService.Player player, String command) throws IOException {
        return next.command(player, command);
    }
    @Override public int operatorLevel(UUID id) { return next.operatorLevel(id); }
    @Override public PreparedCohortService.PlacementDecision blockPlacement(PreparedCohortService.BlockPlacement event)throws IOException {
        return next.blockPlacement(event);
    }
    @Override public PreparedCohortService.BreakDecision blockBreak(PreparedCohortService.BlockBreak event)throws IOException {
        return next.blockBreak(event);
    }
    @Override public boolean allowProjectileHit(String dimension,calcite.runtime.LiveItemEntities.ProjectileImpact impact)throws IOException {
        return next.allowProjectileHit(dimension,impact);
    }
    @Override public boolean allowNaturalSpawn(String dimension,calcite.runtime.LiveItemEntities.NaturalSpawn spawn)throws IOException {
        return next.allowNaturalSpawn(dimension,spawn);
    }
    @Override public boolean allowBreedingSpawn(String dimension,calcite.runtime.LiveItemEntities.NaturalSpawn spawn)throws IOException {
        return next.allowBreedingSpawn(dimension,spawn);
    }
    @Override public Optional<List<byte[]>> command(PreparedCohortService.Player player,String command,
            List<PreparedCohortService.Player> players,PreparedCohortService.CommandAccess access)throws IOException {
        return next.command(player,command,players,access);
    }
    @Override public calcite.wire.CommandTreePacket.Tree commandTree(PreparedCohortService.Player player,
            calcite.wire.CommandTreePacket.Tree stock) { return next.commandTree(player, stock); }

    @Override public boolean continuePlaying(long tick, List<PreparedCohortService.Player> players) throws IOException {
        var current = new LinkedHashMap<UUID, PreparedCohortService.Player>();
        for (var player : players) current.put(player.id(), player);
        for (var id : List.copyOf(online.keySet())) {
            if (!current.containsKey(id)) {
                online.remove(id);
                presence("player_quit", id);
            }
        }
        for (var player : current.values()) {
            if (online.put(player.id(), player) == null) presence("player_join", player.id());
        }
        return next.continuePlaying(tick, players);
    }

    @Override public void stopped() throws IOException {
        for (var id : List.copyOf(online.keySet())) {
            online.remove(id);
            presence("player_quit", id);
        }
        next.stopped();
    }

    private void presence(String event, UUID id) {
        plugins.dispatch(new PluginEvent(event, PluginEvent.Scope.REGION, false,
                Map.of("player", uuid(id)), Set.of()));
    }

    @Override public void interacted(PreparedCohortService.Interaction interaction) throws IOException {
        if (!cancelled(interaction)) next.interacted(interaction);
    }
    @Override public boolean allowInteraction(PreparedCohortService.Interaction interaction) throws IOException {
        return !cancelled(interaction) && next.allowInteraction(interaction);
    }

    @Override public boolean allowResidentInteraction(PreparedCohortService.ResidentInteraction interaction) throws IOException {
        return !useCancelled(interaction.source().id(), interaction.target(), interaction.request())
                && next.allowResidentInteraction(interaction);
    }

    /** Dispatch a use event. Attacks remain on the downstream path. */
    public boolean cancelled(PreparedCohortService.Interaction interaction) {
        Objects.requireNonNull(interaction);
        var request = interaction.request();
        var source = interaction.source();
        var target = interaction.target();
        if (request.entity() != target.entity() || source.id().equals(target.id())
                || !source.dimension().equals(target.dimension()))
            throw new IllegalArgumentException("inconsistent paired interaction");
        return useCancelled(source.id(), target.id(), request);
    }

    private boolean useCancelled(UUID source, UUID target, PlayPeerInteraction.Request request) {
        if (request.kind() != PlayPeerInteraction.Kind.INTERACT) return false;
        if (request.hand() != 0 && request.hand() != 1) throw new IllegalArgumentException("invalid hand");
        // Java SPI fields use UUIDs as two little-endian i64 words and hand as a little-endian i32.
        var fields = Map.of("player", uuid(source), "entity", uuid(target), "hand",
                ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(request.hand()).array());
        return plugins.dispatch(new PluginEvent("player_interact_entity", PluginEvent.Scope.REGION,
                true, false, fields, Set.of())).cancelled();
    }

    private static byte[] uuid(UUID id) {
        return ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
                .putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits()).array();
    }
}
