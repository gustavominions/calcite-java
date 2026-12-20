package calcite.wire;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static calcite.wire.MinecraftProtocol.State.CONFIGURATION;
import static calcite.wire.PacketRegistry.Direction.CLIENTBOUND;

/** View of real authenticated configuration packets, not a built-in answer or fixture table. */
public final class RegistrySnapshotOracle {
    private static final int MAX_ID = 32767, MAX_ENTRIES = 65536;
    private final List<List<String>> knownPacks;
    private final List<Map<String,Object>> synced;
    private final List<KnownRegistry> knownRegistries;
    private final Map<String,List<List<?>>> tags;
    private final Map<String,RegistryContents> full;
    private final Map<String,Set<String>> entryNames;

    private record EntryRange(String id, int firstByte, int endByte) {}
    private record RegistryContents(String name, List<EntryRange> entries, byte[] packet) {}
    public record Result(Map<String,Object> output, List<byte[]> blobs) {}
    public record KnownRegistry(String name,List<String> entries) {
        public KnownRegistry { entries=List.copyOf(entries); }
    }

    /** Authenticates the explicit local snapshot through the normal production loader first. */
    public static RegistrySnapshotOracle open(Path path) throws IOException {
        return new RegistrySnapshotOracle(PinnedVanillaRegistrySnapshot.load(path));
    }

    public RegistrySnapshotOracle(PinnedVanillaRegistrySnapshot snapshot) throws IOException {
        knownPacks = ConfigurationPackets.readKnownPacks(CLIENTBOUND,snapshot.offerPacket())
                .stream().map(p -> List.of(p.namespace(),p.id(),p.version())).toList();
        var compact = new ArrayList<Map<String,Object>>();
        var known=new ArrayList<KnownRegistry>();
        for (byte[] packet : snapshot.compactPackets()) {
            var data = ConfigurationPackets.readRegistry(packet);
            var entries = data.entries().stream().map(entry -> List.of(entry.id(), entry.data() != null)).toList();
            compact.add(Map.of("name",data.id(),"entries",entries));
            known.add(new KnownRegistry(data.id(),data.entries().stream().map(ConfigurationPackets.RegistryEntry::id).toList()));
        }
        synced = List.copyOf(compact);
        knownRegistries=List.copyOf(known);

        var tagGroups = new LinkedHashMap<String,List<List<?>>>();
        for (var group : ConfigurationPackets.readTags(snapshot.tagPacket())) {
            var ordered = new ArrayList<List<?>>();
            group.tags().stream().sorted(Comparator.comparing(ConfigurationPackets.TagIds::name))
                    .forEach(named -> ordered.add(List.of(named.name(),named.ids())));
            tagGroups.put(group.registry(), List.copyOf(ordered));
        }
        tags = Map.copyOf(tagGroups);

        var contents = new LinkedHashMap<String,RegistryContents>();
        for (byte[] packet : snapshot.fullPackets()) {
            var table = parseFull(packet);
            contents.put(table.name,table);
        }
        full = Map.copyOf(contents);
        entryNames = full.entrySet().stream().collect(Collectors.toUnmodifiableMap(Map.Entry::getKey,
                spec -> spec.getValue().entries.stream().map(EntryRange::id).collect(Collectors.toUnmodifiableSet())));
    }

    /** Names after verification of the locally supplied snapshot; null for an absent registry. */
    public Set<String> entryNames(String registry) { return entryNames.get(registry); }

    /** Network-order keys for the verified stock pack, with no payload NBT. */
    public List<KnownRegistry> knownRegistries(){return knownRegistries;}

    public boolean containsTag(String registry,String tag){
        return tags.getOrDefault(registry,List.of()).stream().anyMatch(entry->entry.getFirst().equals(tag));
    }

    public Map<String,NbtCodec.Tag> entryData(String registry)throws IOException{
        var table=full.get(registry);
        if(table==null)return Map.of();
        var entries=new LinkedHashMap<String,NbtCodec.Tag>();
        for(var entry:table.entries)
            entries.put(entry.id,NbtCodec.readNetwork(Arrays.copyOfRange(table.packet,entry.firstByte,entry.endByte)));
        return entries;
    }

    public Result run(Map<String,Object> input) throws IOException {
        String op = input.get("op") instanceof String name ? name : "";
        return switch (op) {
            case "known_packs" -> new Result(Map.of("packs",knownPacks),List.of());
            case "synced" -> new Result(Map.of("registries",synced),List.of());
            case "tags" -> new Result(Map.of("tags",tags.getOrDefault(registry(input),List.of())),List.of());
            case "contents" -> new Result(Map.of(),List.of(contents(registry(input))));
            default -> throw new IllegalArgumentException("unknown `op`: `" + op + "`");
        };
    }

    private static String registry(Map<String,Object> input) {
        if (!(input.get("registry") instanceof String name)) throw new IllegalArgumentException("`registry` must be a string");
        return name;
    }

    private byte[] contents(String registry) throws IOException {
        var table = full.get(registry);
        if (table == null) throw new IllegalArgumentException("no synchronized registry `" + registry + "`");
        var bytes = new ByteArrayOutputStream();
        var out = new DataOutputStream(bytes);
        out.writeInt(table.entries.size());
        for (EntryRange entry : table.entries) {
            byte[] text = entry.id.getBytes(StandardCharsets.UTF_8);
            out.writeInt(text.length);
            out.write(text);
            // Never re-encode decoded compounds: order is part of native byte equality.
            out.write(table.packet,entry.firstByte,entry.endByte-entry.firstByte);
        }
        return bytes.toByteArray();
    }

    private static RegistryContents parseFull(byte[] packet) throws IOException {
        var reader = new PacketReader(packet);
        if (!PacketRegistry.name(CONFIGURATION,CLIENTBOUND,reader.varInt()).equals("registry_data"))
            throw new ProtocolException("not a full registry packet");
        String registry = ConfigurationPackets.id(reader.string(MAX_ID));
        int count = reader.count(MAX_ENTRIES);
        var entries = new ArrayList<EntryRange>(Math.min(count,1024));
        for (int i = 0; i < count; i++) {
            String name = ConfigurationPackets.id(reader.string(MAX_ID));
            if (!reader.bool()) throw new ProtocolException("full registry entry lacks data");
            int mark = reader.position();
            if (NbtCodec.readNetwork(reader,NbtCodec.DEFAULT_LIMITS) == NbtCodec.End.INSTANCE)
                throw new ProtocolException("full registry entry has empty data");
            entries.add(new EntryRange(name,mark,reader.position()));
        }
        reader.finish();
        return new RegistryContents(registry,List.copyOf(entries),packet);
    }
}
