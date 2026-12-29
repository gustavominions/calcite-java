package calcite.wire;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static calcite.wire.MinecraftProtocol.State.CONFIGURATION;
import static calcite.wire.PacketRegistry.Direction.CLIENTBOUND;

/** View of real authenticated configuration packets, not a built-in answer or fixture table. */
public final class RegistrySnapshotOracle {
    private static final int MAX_ID = 32767, MAX_ENTRIES = 65536;
    private final PinnedVanillaRegistrySnapshot snapshot;
    // Ordinary physical binding only asks about already validated registry
    // identities and selected bodies. Do not decode all packet NBT to answer
    // that metadata query. Oracle raw body offsets are prepared per requested
    // synchronized group, and never re-encoded for the contents operation.
    private volatile List<Map<String,Object>> synced;
    private volatile List<KnownRegistry> knownRegistries;
    private final Map<String,RegistryContents> full=new HashMap<>();
    private final Map<String,List<List<?>>> oracleTags=new HashMap<>();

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
        this.snapshot=java.util.Objects.requireNonNull(snapshot);
    }

    /** Names from the already authenticated ID table; null for an absent registry. */
    public Set<String> entryNames(String registry) { return snapshot.knownEntryNames(registry); }

    /** Network-order keys for the verified stock pack, with no payload NBT. */
    public List<KnownRegistry> knownRegistries(){
        var known=knownRegistries;
        if(known!=null)return known;
        synchronized(this){
            if(knownRegistries==null){
                var names=new ArrayList<KnownRegistry>();
                for(String group:PinnedVanillaRegistrySnapshot.REGISTRY_ORDER)
                    names.add(new KnownRegistry(group,snapshot.entryNamesById(group)));
                knownRegistries=List.copyOf(names);
            }
            return knownRegistries;
        }
    }

    public boolean containsTag(String registry,String tag){
        for(var row:snapshot.tagsIn(registry))if(row.name().equals(tag))return true;
        return false;
    }

    public Map<String,NbtCodec.Tag> entryData(String registry)throws IOException{
        var table=snapshot.readFullRegistry(registry);
        if(table==null)return Map.of();
        var entries=new LinkedHashMap<String,NbtCodec.Tag>();
        for(var entry:table.entries())entries.put(entry.id(),entry.data());
        return entries;
    }

    private List<Map<String,Object>> synchronizedList()throws IOException{
        var cached=synced;
        if(cached!=null)return cached;
        synchronized(this){
            if(synced==null){
                var compact=new ArrayList<Map<String,Object>>();
                for(byte[] packet:snapshot.compactPackets()){
                    var data=ConfigurationPackets.readRegistry(packet);
                    var entries=data.entries().stream().map(entry->List.of(entry.id(),entry.data()!=null)).toList();
                    compact.add(Map.of("name",data.id(),"entries",entries));
                }
                synced=List.copyOf(compact);
            }
            return synced;
        }
    }

    private synchronized List<List<?>> tagList(String registry){
        var source=snapshot.tagsIn(registry);
        if(source.isEmpty())return List.of();
        var cached=oracleTags.get(registry);
        if(cached!=null)return cached;
        var ordered=new ArrayList<List<?>>();
        source.stream().sorted(Comparator.comparing(ConfigurationPackets.TagIds::name))
                .forEach(named->ordered.add(List.of(named.name(),named.ids())));
        var frozen=List.copyOf(ordered);
        oracleTags.put(registry,frozen);
        return frozen;
    }

    public Result run(Map<String,Object> input) throws IOException {
        String op = input.get("op") instanceof String name ? name : "";
        return switch (op) {
            case "known_packs" -> new Result(Map.of("packs",snapshot.knownPacks().stream().map(p->List.of(p.namespace(),p.id(),p.version())).toList()),List.of());
            case "synced" -> new Result(Map.of("registries",synchronizedList()),List.of());
            case "tags" -> new Result(Map.of("tags",tagList(registry(input))),List.of());
            case "contents" -> new Result(Map.of(),List.of(contents(registry(input))));
            default -> throw new IllegalArgumentException("unknown `op`: `" + op + "`");
        };
    }

    private static String registry(Map<String,Object> input) {
        if (!(input.get("registry") instanceof String name)) throw new IllegalArgumentException("`registry` must be a string");
        return name;
    }

    private byte[] contents(String registry) throws IOException {
        var table=fullContents(registry);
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

    private synchronized RegistryContents fullContents(String registry)throws IOException{
        var old=full.get(registry);
        if(old!=null)return old;
        byte[] packet=snapshot.fullPacketFor(registry);
        if(packet==null)throw new IllegalArgumentException("no synchronized registry `"+registry+"`");
        var table=parseFull(packet);
        full.put(registry,table);
        return table;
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
