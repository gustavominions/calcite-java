package calcite.runtime;

import calcite.wire.LoginConfigurationSession.Result;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.PlayJoinPackets;
import calcite.wire.PlayLevelInfoPackets;
import calcite.wire.ProtocolException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;

/** Name-to-network-ID adapter for owner-provided join dimensions and clocks. */
public final class PinnedJoinWire {
    private static final String DIMENSION_TYPES="minecraft:dimension_type", WORLD_CLOCKS="minecraft:world_clock";
    private PinnedJoinWire() {}

    /** Dimension instances are world keys, not entries in dimension_type. */
    public record NamedDimension(String instance,String type,int seaLevel,PlayJoinPackets.Difficulty difficulty,
                                 boolean flat,boolean inactive) {
        public NamedDimension {
            instance=SavedPlayerPosition.dimensionId(instance);
            type=SavedPlayerPosition.dimensionId(type);
            Objects.requireNonNull(difficulty);
        }
    }
    public record NamedClock(String clock,long totalTicks,float partialTick,float rate) {
        public NamedClock { clock=SavedPlayerPosition.dimensionId(clock); }
    }

    public static PlayJoinPackets.Prefix prefix(PinnedVanillaRegistrySnapshot registries, Result authenticated,
                PlayerPlacement.Join committed,List<NamedDimension> catalogue,JoinWirePrefix.Settings settings)
            throws ProtocolException {
        Objects.requireNonNull(registries); Objects.requireNonNull(authenticated); Objects.requireNonNull(committed);
        if(!authenticated.profile().id().equals(committed.player()))
            throw new ProtocolException("committed player does not match the authenticated profile");
        return JoinWirePrefix.of(committed,dimensions(registries,catalogue),settings);
    }

    /** Reuse the same registry index for join and owner-authorized dimension travel. */
    static List<JoinWirePrefix.Dimension> dimensions(PinnedVanillaRegistrySnapshot registries,List<NamedDimension> catalogue)
            throws ProtocolException {
        Objects.requireNonNull(registries);
        var dimensions=new ArrayList<JoinWirePrefix.Dimension>();
        for(var d:List.copyOf(catalogue)) {
            int actualId=resolve(registries,DIMENSION_TYPES,d.type());
            dimensions.add(new JoinWirePrefix.Dimension(d.instance(),actualId,d.seaLevel(),d.difficulty(),d.flat(),d.inactive()));
        }
        return List.copyOf(dimensions);
    }

    public static PlayLevelInfoPackets.Time time(PinnedVanillaRegistrySnapshot registries,long gameTime,List<NamedClock> clocks)
            throws ProtocolException {
        Objects.requireNonNull(registries);
        var seen=new HashSet<Integer>(); var values=new ArrayList<PlayLevelInfoPackets.Clock>();
        for(var c:List.copyOf(clocks)) {
            int id=resolve(registries,WORLD_CLOCKS,c.clock());
            if(!seen.add(id)) throw new ProtocolException("duplicate world clock "+c.clock());
            values.add(new PlayLevelInfoPackets.Clock(id,c.totalTicks(),c.partialTick(),c.rate()));
        }
        // The owner supplies the world’s clock order; don't convert to a map and lose order.
        return new PlayLevelInfoPackets.Time(gameTime,values);
    }

    private static int resolve(PinnedVanillaRegistrySnapshot registries,String registry,String name) throws ProtocolException {
        var id=registries.networkId(registry,name);
        if(id.isEmpty()) throw new ProtocolException("unknown "+registry+" entry "+name+" in the registry snapshot used for login");
        return id.getAsInt();
    }
}
