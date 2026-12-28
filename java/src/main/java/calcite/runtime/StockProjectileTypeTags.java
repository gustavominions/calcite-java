package calcite.runtime;

import calcite.wire.ConfigurationPackets;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import java.io.IOException;
import java.util.*;

/** Exact stock projectile-only type tags. The absent-body proof is still owned
 * by the complete accessible entity sidecars, not by the registry itself. */
public final class StockProjectileTypeTags {
    private StockProjectileTypeTags(){}
    private static final Set<String> TAGS=Set.of("minecraft:arrows","minecraft:impact_projectiles");
    private static final Set<String> PROJECTILES=Set.of("minecraft:arrow","minecraft:spectral_arrow","minecraft:firework_rocket",
            "minecraft:ice_ball","minecraft:snowball","minecraft:fireball","minecraft:small_fireball","minecraft:egg",
            "minecraft:trident","minecraft:dragon_fireball","minecraft:wither_skull","minecraft:wind_charge","minecraft:breeze_wind_charge");
    static boolean supported(String tag){return TAGS.contains(tag);}
    static boolean projectileMembers(Set<String> types){return !types.isEmpty()&&PROJECTILES.containsAll(types);}
    public static Set<String> members(PinnedVanillaRegistrySnapshot registry,String tag)throws IOException{
        if(!supported(tag)||!registry.verifiedExport())return Set.of();
        for(var group:ConfigurationPackets.readTags(registry.tagPacket()))if(group.registry().equals("minecraft:entity_type"))
            for(var named:group.tags())if(named.name().equals(tag)){
                var types=new LinkedHashSet<String>();
                for(int id:named.ids())types.add(StatisticRegistry.VANILLA_26_4_1.entityTypeName(id));
                return projectileMembers(types)?Set.copyOf(types):Set.of();
            }
        return Set.of();
    }
}
