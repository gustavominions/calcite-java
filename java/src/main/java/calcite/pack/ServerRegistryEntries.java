package calcite.pack;

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.RegistrySnapshotOracle;
import calcite.wire.StockItemOrnaments;
import calcite.world.VanillaWorldRegistries;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/** Decode the world overrides for synchronized registries using their server codecs. */
public final class ServerRegistryEntries {
    private ServerRegistryEntries() {}

    public static Map<String, Map<String, CompoundTag>> load(ServerDataPacks packs,
            PinnedVanillaRegistrySnapshot base) throws IOException {
        var stock = new RegistrySnapshotOracle(base);
        var result = new HashMap<String, Map<String, CompoundTag>>();
        var blocks = VanillaWorldRegistries.v26_4_1();
        var blockNames = IntStream.range(0, blocks.blockTypeCount()).mapToObj(blocks::blockName).collect(Collectors.toSet());
        var blockTags = packs.tags("block", java.util.List.of()).tags();
        var deferred = new ArrayList<SavedDimensions.Reference>();
        var bindings = new SavedDimensions.Bindings(id -> blockTags.entries(key(id)).isPresent()
                || stock.containsTag("minecraft:block", id)
                && packs.includesStock(namespace(id), "tags/block/" + path(id) + ".json"), blockNames, deferred);
        boolean appearanceInputsChecked=false;
        for (String registry : PinnedVanillaRegistrySnapshot.REGISTRY_ORDER) {
            if (registry.equals("minecraft:dimension_type")) continue;
            String group = registry.substring("minecraft:".length());
            var resources = packs.resources(group, ".json");
            var stockNames = stock.entryNames(registry);
            if (stockNames == null) continue;
            for (String name : stockNames) {
                if (!resources.containsKey(name) && !packs.includesStock(namespace(name), group + "/" + path(name) + ".json"))
                    throw new IOException("filtered synchronized registry entry is unsupported: " + registry + " / " + name);
            }
            if (resources.isEmpty()) continue;
            if (!OrdinaryRegistryCodec.supports(group))
                throw new IOException("unsupported synchronized registry in world packs: " + registry);
            if(SavedStockAppearance.supports(group)){
                if(!appearanceInputsChecked){SavedStockAppearance.verifyStockInputs(base,packs);appearanceInputsChecked=true;}
                SavedStockAppearance.verifyReplacements(group,resources,base);
            }
            // The live item component owner still uses pinned trim ordinals. Only replacements
            // of those existing stock identities are admitted; no new holder or ID remapping.
            StockItemOrnaments.Registry ornament=switch(group){
                case "trim_pattern" -> StockItemOrnaments.Registry.PATTERN;
                case "trim_material" -> StockItemOrnaments.Registry.MATERIAL;
                default -> null;
            };
            if(ornament!=null){
                for(String name:stockNames){
                    var named=StockItemOrnaments.Named.parse(ornament,name);
                    if(named==null||base.networkId(registry,name).orElse(-1)!=named.index())
                        throw new IOException("unverified stock ornament ID: "+registry+" / "+name);
                }
                for(String name:resources.keySet())if(!stockNames.contains(name))
                    throw new IOException("new ornament registry ID is unsupported: "+registry+" / "+name);
            }
            var entries = new HashMap<String, CompoundTag>();
            for (var resource : resources.entrySet()) {
                try {
                    var decoded = OrdinaryRegistryCodec.read(group, resource.getValue(), stock, bindings);
                    if (decoded.error() != null)
                        throw new IOException("invalid " + registry + " / " + resource.getKey() + ": " + decoded.error());
                    if (!(NbtCodec.readNetwork(decoded.packet()) instanceof CompoundTag data))
                        throw new IOException("expected registry compound for " + resource.getKey());
                    entries.put(resource.getKey(), data);
                } catch (IllegalArgumentException | UnsupportedOperationException unsupported) {
                    throw new IOException("unsupported " + registry + " / " + resource.getKey(), unsupported);
                }
            }
            result.put(registry, Map.copyOf(entries));
        }
        // Deferred holders may refer to another entry introduced by this same pack set.
        for (var ref : deferred) {
            String registry = "minecraft:" + ref.registry();
            if (ref.tag()) {
                boolean declared = packs.tagFragments(ref.registry()).stream()
                        .anyMatch(f -> f.name().namespace().equals(namespace(ref.id())) && f.name().path().equals(path(ref.id())));
                if (!declared && !stock.containsTag(registry, ref.id()) && stock.entryNames(registry) != null)
                    throw new IOException("missing registry tag " + registry + " / " + ref.id());
            } else {
                var known = stock.entryNames(registry);
                if (known != null && !known.contains(ref.id()) && !result.getOrDefault(registry, Map.of()).containsKey(ref.id()))
                    throw new IOException("missing registry entry " + registry + " / " + ref.id());
            }
        }
        return Map.copyOf(result);
    }

    private static PackResourceStacks.Id key(String id) { return new PackResourceStacks.Id(namespace(id), path(id)); }
    private static String namespace(String id) { int n=id.indexOf(':'); return n<0?"minecraft":id.substring(0,n); }
    private static String path(String id) { return id.substring(id.indexOf(':')+1); }
}
