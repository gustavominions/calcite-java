package calcite.wire;

import calcite.pack.PackResourceStacks;
import calcite.pack.ServerDataPacks;
import calcite.registry.RegistryTags;
import calcite.world.VanillaWorldRegistries;
import calcite.registry.FluidTagProjection;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;

/**
 * Local, operator-generated registry packet data from the exact original and vanilla 26.4.1 jar.
 * Retains validated original NBT bytes, because reencoding an ordinary Java map could change them.
 * No Mojang content is bundled and no file is opened unless the caller explicitly asks to load it.
 */
public final class PinnedVanillaRegistrySnapshot {
    private static final int MAGIC=0x43524731; // CRG1
    static final int MAX_BYTES=8*1024*1024;
    private static final String SHA256="23269e4e495411686293e79d9365b9b39c0846f425fd1a3cd8384aaf42232dd1";
    private static final List<ConfigurationPackets.KnownPack> CORE=List.of(
            new ConfigurationPackets.KnownPack("minecraft","core","26.4.1"));
    /** ID order is part of the pinned protocol, not a set that can be sorted by a caller. */
    public static final List<String> REGISTRY_ORDER=List.of(
            "worldgen/biome","chat_type","trim_pattern","trim_material","wolf_variant","wolf_sound_variant",
            "pig_variant","pig_sound_variant","frog_variant","cat_variant","cat_sound_variant","cow_variant",
            "cow_sound_variant","chicken_variant","chicken_sound_variant","zombie_nautilus_variant","painting_variant",
            "sulfur_cube_archetype","dimension_type","damage_type","banner_pattern","enchantment","jukebox_song",
            "instrument","test_environment","test_instance","dialog","world_clock","timeline","decorated_pot_pattern",
            "block_transformer","worldgen/block_state_provider","block_sound_set","dispense_behavior"
    ).stream().map(n->"minecraft:"+n).toList();

    private final byte[] offer,tags;
    private final boolean verified,pristine;
    private final List<byte[]> compact,complete;
    private final Map<String,Map<String,Integer>> index;
    private final List<ConfigurationPackets.RegistryTags> tagGroups;
    private final Map<String,List<ConfigurationPackets.TagIds>> tagsByRegistry;
    private final Map<String,List<RegistryTags.Fragment>> passiveTagSources;

    private PinnedVanillaRegistrySnapshot(byte[] offer,byte[] tags,List<byte[]> compact,List<byte[]> complete,
                                         Map<String,Map<String,Integer>> index,boolean verified,boolean pristine,
                                         Map<String,List<RegistryTags.Fragment>> passiveTagSources,
                                         List<ConfigurationPackets.RegistryTags> tagGroups) {
        this.offer=offer; this.tags=tags; this.compact=List.copyOf(compact); this.complete=List.copyOf(complete);
        this.index=Map.copyOf(index);this.verified=verified;this.pristine=pristine;
        this.passiveTagSources=Map.copyOf(passiveTagSources);
        this.tagGroups=List.copyOf(tagGroups);
        var groups=new LinkedHashMap<String,List<ConfigurationPackets.TagIds>>();
        for(var group:this.tagGroups)groups.put(group.registry(),group.tags());
        this.tagsByRegistry=Map.copyOf(groups);
    }

    public static PinnedVanillaRegistrySnapshot load(Path local) throws IOException {
        try(var stream=Files.newInputStream(local)) { return load(stream); }
    }
    /** Read and authenticate the entire local snapshot with a fixed digest before trusting its packet bodies. */
    public static PinnedVanillaRegistrySnapshot load(InputStream source) throws IOException {
        byte[] bytes=source.readNBytes(MAX_BYTES+1);
        if(bytes.length>MAX_BYTES) throw new ProtocolException("registry snapshot exceeds 8 MiB");
        if(!sha256(bytes).equals(SHA256)) throw new ProtocolException("registry snapshot SHA-256 differs from pinned vanilla 26.4.1 data");
        return decode(bytes,true);
    }

    public OptionalInt networkId(String registry,String entry) {
        var ids=index.get(registry); if(ids==null) return OptionalInt.empty();
        var value=ids.get(entry); return value==null?OptionalInt.empty():OptionalInt.of(value);
    }
    public java.util.Set<String> entryNames(String registry) {
        var entries=index.get(registry);
        return entries==null?java.util.Set.of():entries.keySet();
    }
    java.util.Set<String> knownEntryNames(String registry){
        var entries=index.get(registry);
        return entries==null?null:entries.keySet();
    }
    public int entryCount(String registry) {
        var ids=index.get(registry); if(ids==null) throw new IllegalArgumentException("unknown synchronized registry");
        return ids.size();
    }
    /** Entry names in the exact numeric order sent to the client. */
    public List<String> entryNamesById(String registry) {
        var ids = index.get(registry);
        if (ids == null) throw new IllegalArgumentException("unknown synchronized registry");
        var names = new String[ids.size()];
        ids.forEach((name, id) -> names[id] = name);
        return List.of(names);
    }

    /** Bound tag members translated to names using the same registry IDs. */
    public Map<String, List<String>> namedTags(String registry) throws IOException {
        var names = entryNamesById(registry);
        var result = new LinkedHashMap<String, List<String>>();
        for (var tag : tagsIn(registry)) {
            var members = new ArrayList<String>();
            for (int id : tag.ids()) {
                if (id < 0 || id >= names.size()) throw new ProtocolException("tag ID outside " + registry);
                members.add(names.get(id));
            }
            result.put(tag.name(), List.copyOf(members));
        }
        return Map.copyOf(result);
    }
    /** Names still represented by the exact known stock pack, not merely a
     * replacement whose network NBT happens to equal stock. */
    public java.util.Set<String> retainedStockEntryNames(String registry)throws IOException{
        if(!verified)return java.util.Set.of();
        if(pristine)return entryNames(registry);
        int slot=REGISTRY_ORDER.indexOf(registry);
        if(slot<0)return java.util.Set.of();
        var data=ConfigurationPackets.readRegistry(compact.get(slot));
        if(!data.id().equals(registry))throw new ProtocolException("registry differs from retained stock table");
        var stock=new java.util.HashSet<String>();
        for(var entry:data.entries())if(entry.data()==null)stock.add(entry.id());
        return java.util.Set.copyOf(stock);
    }
    public boolean verifiedExport(){return verified;}
    /** Exact pinned export, not a server overlay merely derived from it. */
    public boolean pristineVerifiedExport(){return verified&&pristine;}
    /** Narrow typed metadata from the actual verified synchronized table.
     * The ordinary simulation also compares it with the official local
     * bundle before it admits any stock painting geometry. */
    public record PaintingDimensions(int width,int height){}
    public Map<String,PaintingDimensions> paintingDimensions()throws IOException{
        if(!verified)return Map.of();
        int slot=REGISTRY_ORDER.indexOf("minecraft:painting_variant");
        var data=ConfigurationPackets.readRegistry(complete.get(slot));
        if(!data.id().equals("minecraft:painting_variant"))return Map.of();
        var out=new LinkedHashMap<String,PaintingDimensions>();
        for(var entry:data.entries()){
            if(!(entry.data() instanceof NbtCodec.CompoundTag row)||
                    !(row.children().get("width") instanceof NbtCodec.IntTag width)||
                    !(row.children().get("height") instanceof NbtCodec.IntTag height)||
                    width.value()<1||height.value()<1||width.value()>16||height.value()>16)return Map.of();
            if(out.put(entry.id(),new PaintingDimensions(width.value(),height.value()))!=null)return Map.of();
        }
        return Map.copyOf(out);
    }
    /** Exact effective timeline compounds in their synchronized numeric order.
     * Used by the ordinary selected-pack registry validator, not a new clock
     * evaluator, mutable registry API, or client projection. */
    public Map<String,NbtCodec.CompoundTag> timelineData()throws IOException{
        return completeCompoundRegistry("minecraft:timeline");
    }

    /** Only the authenticated, unmodified stock instrument table is executable
     * by the ordinary held instrument owner. Overlay/inline data stay passive. */
    public Map<String,NbtCodec.CompoundTag> stockInstrumentData()throws IOException{
        return pristineVerifiedExport()?completeCompoundRegistry("minecraft:instrument"):Map.of();
    }

    /** Actual pristine stock entry used by the narrow ordinary equipped
     * respiration owner; custom/modified registry data stay passive. */
    public java.util.Optional<NbtCodec.CompoundTag> stockRespirationData()throws IOException{
        if(!pristineVerifiedExport())return java.util.Optional.empty();
        return java.util.Optional.ofNullable(completeCompoundRegistry("minecraft:enchantment").get("minecraft:respiration"));
    }

    /** Both exact stock aquatic enchantment entries in one decoded
     * pristine table. No custom enchantment is executable here. */
    public Map<String,NbtCodec.CompoundTag> stockAquaticEnchantmentData()throws IOException{
        if(!pristineVerifiedExport())return Map.of();
        var all=completeCompoundRegistry("minecraft:enchantment");
        var out=new LinkedHashMap<String,NbtCodec.CompoundTag>();
        for(var key:List.of("minecraft:respiration","minecraft:depth_strider"))
            if(all.containsKey(key))out.put(key,all.get(key));
        return Map.copyOf(out);
    }

    /** Exact stock fire damage definitions, no custom damage source. */
    public Map<String,NbtCodec.CompoundTag> stockFireDamageData()throws IOException{
        if(!pristineVerifiedExport())return Map.of();
        var all=completeCompoundRegistry("minecraft:damage_type");
        var out=new LinkedHashMap<String,NbtCodec.CompoundTag>();
        for(var key:List.of("minecraft:lava","minecraft:on_fire"))if(all.containsKey(key))out.put(key,all.get(key));
        return Map.copyOf(out);
    }

    /** Exact effective dimensions for the final stock holder freeze. */
    public Map<String,NbtCodec.CompoundTag> dimensionTypeData()throws IOException{
        return completeCompoundRegistry("minecraft:dimension_type");
    }

    private Map<String,NbtCodec.CompoundTag> completeCompoundRegistry(String name)throws IOException{
        var data=ConfigurationPackets.readRegistry(complete.get(REGISTRY_ORDER.indexOf(name)));
        if(!data.id().equals(name))throw new ProtocolException("registry differs from bound table: "+name);
        var out=new LinkedHashMap<String,NbtCodec.CompoundTag>();
        for(var entry:data.entries()){
            if(!(entry.data() instanceof NbtCodec.CompoundTag compound)||out.put(entry.id(),compound)!=null)
                throw new ProtocolException("invalid effective "+name+" compound: "+entry.id());
        }
        if(!List.copyOf(out.keySet()).equals(entryNamesById(name)))
            throw new ProtocolException("effective "+name+" order differs from bound table");
        return java.util.Collections.unmodifiableMap(out);
    }

    List<ConfigurationPackets.KnownPack> knownPacks() { return CORE; }
    byte[] offerPacket() { return offer.clone(); }
    public byte[] tagPacket() { return tags.clone(); }
    /** Immutable decoded metadata from the very same authenticated tag packet. */
    public List<ConfigurationPackets.RegistryTags> tagGroups(){return tagGroups;}
    List<ConfigurationPackets.TagIds> tagsIn(String registry){return tagsByRegistry.getOrDefault(registry,List.of());}
    byte[] fullPacketFor(String registry){
        int slot=REGISTRY_ORDER.indexOf(registry);
        return slot<0?null:complete.get(slot).clone();
    }
    ConfigurationPackets.RegistryData readFullRegistry(String registry)throws IOException{
        int slot=REGISTRY_ORDER.indexOf(registry);
        return slot<0?null:ConfigurationPackets.readRegistry(complete.get(slot));
    }
    List<byte[]> compactPackets() { return compact.stream().map(byte[]::clone).toList(); }
    List<byte[]> fullPackets() { return complete.stream().map(byte[]::clone).toList(); }

    /** Overlay server-owned dimension types while retaining all existing network IDs. */
    public PinnedVanillaRegistrySnapshot withDimensionTypes(Map<String, NbtCodec.CompoundTag> types) throws IOException {
        return types.isEmpty() ? this : withRegistryEntries(Map.of("minecraft:dimension_type", types));
    }

    /** Load-time registry ordering by resource path then namespace, as the pack listing does. */
    public PinnedVanillaRegistrySnapshot withSortedRegistryEntries(
            Map<String, Map<String, NbtCodec.CompoundTag>> registries) throws IOException {
        var merged = withRegistryEntries(registries);
        if (merged == this) return this;
        var small = new ArrayList<>(merged.compact);
        var large = new ArrayList<>(merged.complete);
        var indexes = new LinkedHashMap<>(merged.index);
        var remaps = new LinkedHashMap<String, int[]>();
        for (String registry : registries.keySet()) {
            int slot = REGISTRY_ORDER.indexOf(registry);
            var full = ConfigurationPackets.readRegistry(large.get(slot));
            var compactPacket = ConfigurationPackets.readRegistry(small.get(slot));
            var order = java.util.stream.IntStream.range(0, full.entries().size()).boxed().sorted((a,b) ->
                    resourceId(full.entries().get(a).id()).compareTo(resourceId(full.entries().get(b).id()))).toList();
            var all = new ArrayList<ConfigurationPackets.RegistryEntry>();
            var shortEntries = new ArrayList<ConfigurationPackets.RegistryEntry>();
            var ids = new LinkedHashMap<String,Integer>();
            int[] remap = new int[order.size()];
            for (int old : order) {
                int next = all.size();
                remap[old] = next;
                var entry = full.entries().get(old);
                ids.put(entry.id(), next);
                all.add(entry);
                shortEntries.add(compactPacket.entries().get(old));
            }
            indexes.put(registry, Map.copyOf(ids));
            remaps.put(registry, remap);
            large.set(slot, ConfigurationPackets.writeRegistry(new ConfigurationPackets.RegistryData(registry, all)));
            small.set(slot, ConfigurationPackets.writeRegistry(new ConfigurationPackets.RegistryData(registry, shortEntries)));
        }
        var rebound = new ArrayList<ConfigurationPackets.RegistryTags>();
        for (var group : tagGroups) {
            int[] remap = remaps.get(group.registry());
            if (remap == null) { rebound.add(group); continue; }
            var values = new ArrayList<ConfigurationPackets.TagIds>();
            for (var tag : group.tags()) {
                var members = new ArrayList<Integer>();
                for (int id : tag.ids()) {
                    if (id < 0 || id >= remap.length) throw new ProtocolException("invalid tag ID in " + group.registry());
                    members.add(remap[id]);
                }
                values.add(new ConfigurationPackets.TagIds(tag.name(), members));
            }
            rebound.add(new ConfigurationPackets.RegistryTags(group.registry(), values));
        }
        return new PinnedVanillaRegistrySnapshot(offer, ConfigurationPackets.writeTags(rebound), small, large, indexes, verified,false,passiveTagSources,rebound);
    }

    /** Overlay decoded server entries while retaining the IDs of existing entries. */
    public PinnedVanillaRegistrySnapshot withRegistryEntries(Map<String, Map<String, NbtCodec.CompoundTag>> registries)
            throws IOException {
        if (registries.isEmpty()) return this;
        var small = new ArrayList<>(compact);
        var large = new ArrayList<>(complete);
        var indexes = new LinkedHashMap<>(index);
        for (var registry : registries.entrySet()) {
        int slot = REGISTRY_ORDER.indexOf(registry.getKey());
        if (slot < 0) throw new ProtocolException("unknown synchronized registry " + registry.getKey());
        var original = ConfigurationPackets.readRegistry(complete.get(slot));
        var priorCompact = ConfigurationPackets.readRegistry(compact.get(slot));
        if(!original.id().equals(priorCompact.id())||original.entries().size()!=priorCompact.entries().size())
            throw new ProtocolException("registry differs from prior compact owner");
        var values = new ArrayList<ConfigurationPackets.RegistryEntry>();
        var compactValues = new ArrayList<ConfigurationPackets.RegistryEntry>();
        var remaining = new java.util.TreeMap<>(registry.getValue());
        for (int i=0;i<original.entries().size();i++) {
            var entry=original.entries().get(i); var prior=priorCompact.entries().get(i);
            if(!entry.id().equals(prior.id()))throw new ProtocolException("registry order differs from prior compact owner");
            var replacement = remaining.remove(entry.id());
            values.add(replacement == null ? entry : new ConfigurationPackets.RegistryEntry(entry.id(), replacement));
            // A prior selected replacement still belongs to its original
            // non-stock pack; an unrelated overlay cannot make it known stock.
            compactValues.add(replacement == null ? prior : new ConfigurationPackets.RegistryEntry(entry.id(), replacement));
        }
        remaining.forEach((id, data) -> {
            values.add(new ConfigurationPackets.RegistryEntry(id, data));
            compactValues.add(new ConfigurationPackets.RegistryEntry(id, data));
        });
        small.set(slot, ConfigurationPackets.writeRegistry(new ConfigurationPackets.RegistryData(original.id(), compactValues)));
        large.set(slot, ConfigurationPackets.writeRegistry(new ConfigurationPackets.RegistryData(original.id(), values)));
        var ids = new LinkedHashMap<String, Integer>();
        for (int i = 0; i < values.size(); i++) ids.put(values.get(i).id(), i);
        indexes.put(original.id(), Map.copyOf(ids));
        }
        return new PinnedVanillaRegistrySnapshot(offer, tags, small, large, indexes, verified,false,passiveTagSources,tagGroups);
    }

    /** Bind world tag declarations against the same IDs sent in the registry packets. */
    public PinnedVanillaRegistrySnapshot withDataPackTags(ServerDataPacks packs) throws IOException {
        var original = tagGroups;
        var groups = new LinkedHashMap<String, ConfigurationPackets.RegistryTags>();
        for (var group : original) groups.put(group.registry(), group);
        var registryNames = new java.util.LinkedHashSet<>(REGISTRY_ORDER);
        registryNames.add("minecraft:block");
        registryNames.add("minecraft:item");
        registryNames.add("minecraft:fluid");
        boolean changed = false;
        var sourceChanges = new LinkedHashMap<>(passiveTagSources);
        for (String registry : registryNames) {
            String group = registry.substring(registry.indexOf(':') + 1);
            var supplied = packs.tagFragments(group);
            var old = groups.get(registry);
            if (old == null && supplied.isEmpty()) continue;
            List<String> names;
            if (registry.equals("minecraft:block")) {
                var blocks = VanillaWorldRegistries.v26_4_1();
                names = java.util.stream.IntStream.range(0, blocks.blockTypeCount()).mapToObj(blocks::blockName).toList();
            } else if (registry.equals("minecraft:item")) {
                var items = ScalarItemStacks.builtin();
                names = java.util.stream.IntStream.range(0, items.itemCount()).mapToObj(i -> items.item(i).key()).toList();
            } else if (registry.equals("minecraft:fluid")) {
                names = FluidTagProjection.registryEntries().stream()
                        .map(id -> id.namespace() + ":" + id.path()).toList();
            } else {
                var index = index().get(registry);
                if (index == null) continue;
                var ordered = new String[index.size()];
                index.forEach((name, id) -> ordered[id] = name);
                names = List.of(ordered);
            }
            var fragments = new ArrayList<RegistryTags.Fragment>();
            var retained=passiveTagSources.get(registry);
            boolean hidden=false;
            if(retained!=null){
                for(var fragment:retained){
                    var name=fragment.name();
                    if(!packs.includesStock(name.namespace(),"tags/"+group+"/"+name.path()+".json")){hidden=true;continue;}
                    fragments.add(fragment);
                }
            }else if (old != null) for (var tag : old.tags()) {
                var name = resourceId(tag.name());
                String tagPath = "tags/" + group + "/" + name.path() + ".json";
                if (!packs.includesStock(name.namespace(), tagPath)) { hidden = true; continue; }
                var entries = new ArrayList<RegistryTags.Entry>();
                for (int id : tag.ids()) {
                    if (id < 0 || id >= names.size()) throw new ProtocolException("stock tag ID outside " + registry);
                    entries.add(new RegistryTags.Entry(resourceId(names.get(id)), false, true));
                }
                fragments.add(new RegistryTags.Fragment(name, new RegistryTags.Declaration(entries, false), "vanilla"));
            }
            if (supplied.isEmpty() && !hidden) continue;
            changed = true;
            fragments.addAll(supplied);
            if(retained!=null)sourceChanges.put(registry,List.copyOf(fragments));
            var bound = RegistryTags.merge(fragments).bind(names.stream().map(PinnedVanillaRegistrySnapshot::resourceId).toList(),
                    REGISTRY_ORDER.contains(registry));
            if (!bound.unbound().isEmpty())
                throw new ProtocolException("unbound values in " + registry + " tags: " + bound.unbound());
            if(retained!=null)StockPassiveTagSources.verifyStockHolders(registry,bound,packs);
            var result = new ArrayList<ConfigurationPackets.TagIds>();
            for (var tag : bound.tags())
                result.add(new ConfigurationPackets.TagIds(tag.name().namespace() + ":" + tag.name().path(), tag.values()));
            groups.put(registry, new ConfigurationPackets.RegistryTags(registry, result));
        }
        if (!changed) return this;
        var rebound=List.copyOf(groups.values());
        return new PinnedVanillaRegistrySnapshot(offer, ConfigurationPackets.writeTags(rebound),
                compact, complete, index, verified,false,sourceChanges,rebound);
    }

    private Map<String,Map<String,Integer>> index() { return index; }
    private static PackResourceStacks.Id resourceId(String id) {
        int colon = id.indexOf(':');
        return new PackResourceStacks.Id(colon < 0 ? "minecraft" : id.substring(0, colon), id.substring(colon + 1));
    }

    // Also tested directly with deliberately invalid and synthetic bytes; load() authenticates the
    // export first and foreign/custom pack data is not admitted through the pinned public factory.
    static PinnedVanillaRegistrySnapshot decode(byte[] data) throws IOException {
        return decode(data,false);
    }
    private static PinnedVanillaRegistrySnapshot decode(byte[] data,boolean verified) throws IOException {
        if(data.length>MAX_BYTES) throw new ProtocolException("registry snapshot exceeds 8 MiB");
        var r=new PacketReader(data);
        if(r.i32()!=MAGIC || r.i32()!=MinecraftProtocol.PROTOCOL_VERSION)
            throw new ProtocolException("not a registry snapshot for protocol 779");
        byte[] offer=r.byteArray(TcpFrameCodec.MAX_INFLATED_BYTES);
        if(!ConfigurationPackets.readKnownPacks(PacketRegistry.Direction.CLIENTBOUND,offer).equals(CORE))
            throw new ProtocolException("wrong vanilla known pack offer");
        int n=r.i32();
        if(n!=REGISTRY_ORDER.size()) throw new ProtocolException("wrong synchronized registry count");
        var compact=new ArrayList<byte[]>(n);
        var complete=new ArrayList<byte[]>(n);
        var indexes=new LinkedHashMap<String,Map<String,Integer>>();
        for(int i=0;i<n;i++) {
            byte[] small=r.byteArray(TcpFrameCodec.MAX_INFLATED_BYTES), large=r.byteArray(TcpFrameCodec.MAX_INFLATED_BYTES);
            var a=ConfigurationPackets.readRegistry(small);
            var b=ConfigurationPackets.readRegistry(large);
            String name=REGISTRY_ORDER.get(i);
            if(!a.id().equals(name) || !b.id().equals(name) || a.entries().size()!=b.entries().size())
                throw new ProtocolException("registry pairing or ordering mismatch at slot "+i);
            var seen=new LinkedHashMap<String,Integer>(b.entries().size());
            for(int entry=0;entry<b.entries().size();entry++) {
                var shortEntry=a.entries().get(entry); var fullEntry=b.entries().get(entry);
                if(!shortEntry.id().equals(fullEntry.id()) || shortEntry.data()!=null ||
                        fullEntry.data()==null || fullEntry.data()==NbtCodec.End.INSTANCE)
                    throw new ProtocolException("registry mode or entry order mismatch at "+name+" #"+entry);
                if(seen.put(fullEntry.id(),entry)!=null) throw new ProtocolException("duplicate registry entry at "+name);
            }
            indexes.put(name,Map.copyOf(seen));
            compact.add(small); complete.add(large);
        }
        byte[] tags=r.byteArray(TcpFrameCodec.MAX_INFLATED_BYTES);
        r.finish();
        var groups=new HashSet<String>();
        var tagGroups=ConfigurationPackets.readTags(tags);
        for(var group:tagGroups) {
            if(!groups.add(group.registry())) throw new ProtocolException("duplicate tag registry");
            var ids=indexes.get(group.registry());
            var names=new HashSet<String>();
            for(var tag:group.tags()) {
                if(!names.add(tag.name())) throw new ProtocolException("duplicate tag identifier");
                if(ids!=null) for(int member:tag.ids()) if(member<0 || member>=ids.size())
                    throw new ProtocolException("tag refers to an out-of-range synchronized registry ID");
            }
        }
        var sources=verified?StockPassiveTagSources.capture(tagGroups,indexes)
                :Map.<String,List<RegistryTags.Fragment>>of();
        return new PinnedVanillaRegistrySnapshot(offer,tags,compact,complete,indexes,verified,verified,sources,tagGroups);
    }
    static String sha256(byte[] bytes) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch(NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
}
