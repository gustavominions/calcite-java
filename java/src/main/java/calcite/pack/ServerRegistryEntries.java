package calcite.pack;

import calcite.wire.NbtCodec;
import calcite.wire.ConfigurationPackets;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.RegistrySnapshotOracle;
import calcite.wire.StockItemOrnaments;
import calcite.world.VanillaWorldRegistries;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/** Decode the world overrides for synchronized registries using their server codecs. */
public final class ServerRegistryEntries {
    private ServerRegistryEntries() {}

    private record Decoded(Map<String, Map<String, CompoundTag>> entries,List<SavedDimensions.Reference> references) {}

    /** Detached codec output only; the ordinary world owner must use bind for final freeze. */
    public static Map<String, Map<String, CompoundTag>> load(ServerDataPacks packs,
            PinnedVanillaRegistrySnapshot base) throws IOException {
        return decode(packs,base).entries();
    }

    /** Native registry freeze: only the already captured selected packs and the very
     * tag/ID table that will be published may satisfy a retained holder reference.
     * Do not grant a new entry just because its name was seen in an input declaration. */
    public static PinnedVanillaRegistrySnapshot bind(ServerDataPacks packs,PinnedVanillaRegistrySnapshot base,
                                                    ServerDimensionTypes dimensions)throws IOException{
        var dimensionRefs=dimensions.references(packs);
        var decoded=decode(packs,base);
        var entries=new LinkedHashMap<>(decoded.entries());
        var dimensionEntries=dimensions.networkEntries();
        // A selected resource may replace a synchronized dimension at its
        // existing ID. Filtering away a stock row would require removing
        // and remapping that ID; never publish the untouched ghost row.
        for(String id:base.entryNamesById("minecraft:dimension_type"))
            if(!dimensionEntries.containsKey(id)&&!packs.includesStock(namespace(id),"dimension_type/"+path(id)+".json"))
                throw new IOException("filtered synchronized registry entry is unsupported: minecraft:dimension_type / "+id);
        if(!dimensionEntries.isEmpty())entries.put("minecraft:dimension_type",dimensionEntries);
        var bound=base.withSortedRegistryEntries(entries).withDataPackTags(packs);
        var references=new ArrayList<>(decoded.references());
        references.addAll(dimensionRefs);
        references.addAll(dimensionHolderReferences(bound));
        verifyFrozen(references,bound);
        // Stock's exact authenticated timeline table is already consistent.
        // Once selected timelines change it, validate the effective (winning
        // entries only) final table before returning any bound snapshot.
        if(entries.containsKey("minecraft:timeline")||!base.pristineVerifiedExport())validateTimelineMarkers(bound);
        return bound;
    }

    /** The same final validator applies when a nonpristine base is returned without pack changes. */
    public static void validateTimelineMarkers(PinnedVanillaRegistrySnapshot bound)throws IOException{
        var timelines=new LinkedHashMap<PackResourceStacks.Id,NbtCodec.Tag>();
        bound.timelineData().forEach((id,data)->timelines.put(key(id),data));
        var conflicts=TimelineMarkerValidation.check(timelines);
        if(!conflicts.isEmpty())throw new IOException(TimelineMarkerValidation.diagnostic(conflicts));
    }

    /** Inspect the final published compound, including untouched stock
     * dimension types that did not pass through the selected JSON decoder. */
    public static void validateDimensionHolders(PinnedVanillaRegistrySnapshot bound)throws IOException{
        verifyFrozen(dimensionHolderReferences(bound),bound);
    }

    private static List<SavedDimensions.Reference> dimensionHolderReferences(PinnedVanillaRegistrySnapshot bound)throws IOException{
        var references=new ArrayList<SavedDimensions.Reference>();
        for(var row:bound.dimensionTypeData().entrySet()){
            var fields=row.getValue().children();
            // Stock network dimension values also retain these exact holder
            // sets. A missing optional field is not a new default holder.
            holderSet(row.getKey(),"block",fields.get("infiniburn"),true,references);
            holderSet(row.getKey(),"timeline",fields.get("timelines"),false,references);
            var clock=fields.get("default_clock");
            if(clock!=null)holder(row.getKey(),"world_clock",clock,false,references);
        }
        return references;
    }

    private static void holderSet(String owner,String registry,NbtCodec.Tag node,boolean required,
                                  List<SavedDimensions.Reference> out)throws IOException{
        if(node==null&&!required)return;
        if(node instanceof NbtCodec.ListTag list){
            for(var entry:list.elements())holder(owner,registry,entry,false,out);
        }else holder(owner,registry,node,true,out);
    }

    private static void holder(String owner,String registry,NbtCodec.Tag node,boolean allowTag,
                               List<SavedDimensions.Reference> out)throws IOException{
        if(!(node instanceof NbtCodec.StringTag name))
            throw new IOException("invalid retained dimension "+registry+" holder: "+owner);
        String text=name.value();boolean tag=text.startsWith("#");
        if(tag&&!allowTag)throw new IOException("invalid retained dimension "+registry+" holder: "+owner);
        String id=tag?text.substring(1):text;
        try{
            if(!OrdinaryRegistryCodec.identifier(id).equals(id))throw new IllegalArgumentException("not canonical");
        }catch(IllegalArgumentException invalid){
            throw new IOException("invalid retained dimension "+registry+" holder: "+owner,invalid);
        }
        if(registry.equals("block")&&!tag&&VanillaWorldRegistries.v26_4_1().blockTypeId(id)<0)
            throw new IOException("Missing value: '"+id+"' in 'minecraft:block'");
        out.add(new SavedDimensions.Reference(registry,id,tag));
    }

    private static void verifyFrozen(List<SavedDimensions.Reference> references,PinnedVanillaRegistrySnapshot bound)throws IOException{
        if(references.isEmpty())return;
        // Read only the final published tag groups, once. Worldgen registries
        // outside the synchronized/table profile have no such bound Java owner.
        var tags=new HashMap<String,Set<String>>();
        boolean needsTags=references.stream().anyMatch(SavedDimensions.Reference::tag);
        if(needsTags)for(var group:ConfigurationPackets.readTags(bound.tagPacket())){
            var names=new HashSet<String>();
            for(var tag:group.tags())names.add(tag.name());
            tags.put(group.registry(),Set.copyOf(names));
        }
        // Native freeze checks holders by their final entry/tag existence; a
        // present, valid but empty tag is still a tag. Never confuse it with
        // the declaration of a tag whose required members failed to build.
        var missingValues=new LinkedHashMap<String,List<String>>();
        var missingTags=new LinkedHashMap<String,List<String>>();
        for(var ref:references){
            String registry="minecraft:"+ref.registry();
            boolean synced=PinnedVanillaRegistrySnapshot.REGISTRY_ORDER.contains(registry);
            if(ref.tag()){
                if(!tags.getOrDefault(registry,Set.of()).contains(ref.id())){
                    // Built-ins are frozen before the native synchronized codecs read.
                    if(registry.equals("minecraft:block"))
                        throw new IOException("Missing tag: '"+ref.id()+"' in 'minecraft:block'");
                    if(synced)missingTags.computeIfAbsent(registry,ignored->new ArrayList<>()).add(ref.id());
                }
            }else if(synced&&bound.networkId(registry,ref.id()).isEmpty())
                missingValues.computeIfAbsent(registry,ignored->new ArrayList<>()).add(ref.id());
        }
        if(!missingValues.isEmpty())throw unbound("values",missingValues);
        if(!missingTags.isEmpty())throw unbound("tags",missingTags);
    }

    private static IOException unbound(String kind,Map<String,List<String>> missing){
        var first=missing.entrySet().iterator().next();
        var values=first.getValue().stream().distinct().sorted(java.util.Comparator.comparing(ServerRegistryEntries::key)).toList();
        return new IOException("Unbound "+kind+" in registry ResourceKey[minecraft:root / "+first.getKey()+"]: "+values);
    }

    private static void verifyInstrumentDescription(String id,CompoundTag selected,NbtCodec.Tag pinned)throws IOException{
        if(!(pinned instanceof CompoundTag stock)||!selected.children().containsKey("description")
                ||!stock.children().containsKey("description"))
            throw new IOException("unverified stock instrument label: "+id);
        var original=new HashMap<>(stock.children());
        var replacement=new HashMap<>(selected.children());
        original.remove("description");replacement.remove("description");
        if(!original.equals(replacement))
            throw new IOException("instrument sound, duration, range and durability are pinned: "+id);
    }

    private static Decoded decode(ServerDataPacks packs,PinnedVanillaRegistrySnapshot base)throws IOException{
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
            boolean stockInstrument=group.equals("instrument");
            if (!stockInstrument&&!OrdinaryRegistryCodec.supports(group))
                throw new IOException("unsupported synchronized registry in world packs: " + registry);
            if(stockInstrument&&!base.pristineVerifiedExport())
                throw new IOException("instrument labels require the pristine verified stock registry");
            if(SavedStockAppearance.supports(group)){
                if(!appearanceInputsChecked){SavedStockAppearance.verifyStockInputs(base,packs);appearanceInputsChecked=true;}
                SavedStockAppearance.verifyReplacements(group,resources,base);
            }
            // The live item component owner still uses pinned trim ordinals. Only replacements
            // of those existing stock identities are admitted; no new holder or ID remapping.
            StockItemOrnaments.Registry ornament=switch(group){
                case "trim_pattern" -> StockItemOrnaments.Registry.PATTERN;
                case "trim_material" -> StockItemOrnaments.Registry.MATERIAL;
                case "instrument" -> StockItemOrnaments.Registry.INSTRUMENT;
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
            var stockInstruments=stockInstrument?stock.entryData(registry):Map.<String,NbtCodec.Tag>of();
            var entries = new HashMap<String, CompoundTag>();
            for (var resource : resources.entrySet()) {
                try {
                    var decoded = stockInstrument?OrdinaryRegistryCodec.readStockInstrument(resource.getValue()):
                            OrdinaryRegistryCodec.read(group, resource.getValue(), stock, bindings);
                    if (decoded.error() != null)
                        throw new IOException("invalid " + registry + " / " + resource.getKey() + ": " + decoded.error());
                    if (!(NbtCodec.readNetwork(decoded.packet()) instanceof CompoundTag data))
                        throw new IOException("expected registry compound for " + resource.getKey());
                    if(stockInstrument)verifyInstrumentDescription(resource.getKey(),data,stockInstruments.get(resource.getKey()));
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
        return new Decoded(Map.copyOf(result),List.copyOf(deferred));
    }

    private static PackResourceStacks.Id key(String id) { return new PackResourceStacks.Id(namespace(id), path(id)); }
    private static String namespace(String id) { int n=id.indexOf(':'); return n<0?"minecraft":id.substring(0,n); }
    private static String path(String id) { return id.substring(id.indexOf(':')+1); }
}
