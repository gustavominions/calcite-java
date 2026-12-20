package calcite.plugin;

import calcite.runtime.PreparedCohortService.Player;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** Trusted SPI player observations, updated only from the online cohort's tick owner. */
public final class PluginPlayerPresence {
    private final PluginHost plugins;
    private Map<UUID,Player> previous=Map.of();

    public PluginPlayerPresence(PluginHost plugins){this.plugins=Objects.requireNonNull(plugins);}

    public void update(List<Player> players){
        var current=new LinkedHashMap<UUID,Player>();
        for(var player:players)
            if(current.putIfAbsent(player.id(),player)!=null)
                throw new IllegalArgumentException("repeated player in owner snapshot");

        // The old session is still readable from its own departure callback. A reconnect
        // can replace the admitted entity without an empty tick between the two sessions.
        for(var player:previous.values()){
            if(sameSession(player,current.get(player.id())))continue;
            plugins.dispatch(event("player_left",player));
            plugins.forgetPlayerSession(player.id());
        }
        for(var player:current.values())
            if(!sameSession(player,previous.get(player.id())))plugins.dispatch(event("player_joined",player));
        previous=current;
    }

    private static boolean sameSession(Player player,Player prior){
        return prior!=null&&prior.entity()==player.entity();
    }

    private static PluginEvent event(String name,Player player){
        var fields=Map.of("uuid",player.id().toString().getBytes(StandardCharsets.UTF_8),
                "name",player.name().getBytes(StandardCharsets.UTF_8),
                "entity",ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(player.entity()).array());
        return new PluginEvent(name,PluginEvent.Scope.GLOBAL,false,fields,Set.of());
    }
}
