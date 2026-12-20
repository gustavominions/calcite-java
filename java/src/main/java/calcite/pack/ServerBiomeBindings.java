package calcite.pack;

import calcite.wire.NbtCodec.StringTag;
import calcite.wire.NbtCodec.Tag;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.world.ChunkSectionNbt;
import calcite.world.ClimateBiomeSource;
import calcite.data.JsonReader;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Biome IDs and tags from the same bound registry sent during configuration. */
public final class ServerBiomeBindings implements ChunkSectionNbt.Registry {
    private final List<String> names;
    private final Map<String, Integer> ids;
    private final Map<String, List<String>> tags;
    private final ServerDataPacks packs;

    public ServerBiomeBindings(PinnedVanillaRegistrySnapshot snapshot) throws IOException {
        this(snapshot, null);
    }

    public ServerBiomeBindings(PinnedVanillaRegistrySnapshot snapshot, ServerDataPacks packs) throws IOException {
        this.packs = packs;
        names = snapshot.entryNamesById("minecraft:worldgen/biome");
        var index = new HashMap<String, Integer>();
        for (int i = 0; i < names.size(); i++) index.put(names.get(i), i);
        ids = Map.copyOf(index);
        tags = snapshot.namedTags("minecraft:worldgen/biome");
    }

    @Override public int size() { return names.size(); }
    @Override public Tag encode(int id) { return new StringTag(names.get(Objects.checkIndex(id, size()))); }
    @Override public int decode(Tag name) {
        if (!(name instanceof StringTag text)) throw new IllegalArgumentException("biome name must be a string");
        String id = OrdinaryRegistryCodec.identifier(text.value());
        Integer result = ids.get(id);
        if (result == null) throw new IllegalArgumentException("unknown biome " + id);
        return result;
    }

    public List<String> tag(String name) {
        String id = OrdinaryRegistryCodec.identifier(name);
        var members = tags.get(id);
        if (members == null) throw new IllegalArgumentException("unknown biome tag " + id);
        return members;
    }

    public ClimateBiomeSource source(Object definition) {
        if (definition instanceof Map<?, ?> fields && ("minecraft:multi_noise".equals(fields.get("type"))
                || "multi_noise".equals(fields.get("type")))
                && fields.get("preset") instanceof String preset && packs != null) {
            String resolved = preset(preset, new HashSet<>());
            if (!resolved.equals(preset)) {
                var updated = new HashMap<Object, Object>(fields);
                updated.put("preset", resolved);
                definition = updated;
            }
        }
        return ClimateBiomeSource.read(definition, this, this::tag);
    }

    private String preset(String raw, HashSet<String> active) {
        String id = OrdinaryRegistryCodec.identifier(raw);
        int colon = id.indexOf(':');
        var resource = packs.resource(id.substring(0, colon),
                "worldgen/multi_noise_biome_source_parameter_list/" + id.substring(colon + 1) + ".json");
        if (resource.isEmpty()) {
            if (!packs.includesStock(id.substring(0, colon),
                    "worldgen/multi_noise_biome_source_parameter_list/" + id.substring(colon + 1) + ".json"))
                throw new IllegalArgumentException("filtered biome preset " + id);
            return id;
        }
        if (!active.add(id)) throw new IllegalArgumentException("cyclic biome preset " + id);
        Object tree = JsonReader.parseDocument(new String(resource.orElseThrow(), StandardCharsets.UTF_8));
        if (!(tree instanceof Map<?, ?> fields) || !(fields.get("preset") instanceof String target))
            throw new IllegalArgumentException("invalid biome preset " + id);
        // The preset field names a built-in parameter set, including when this
        // resource itself replaces the corresponding vanilla registry entry.
        String builtin = OrdinaryRegistryCodec.identifier(target);
        if (builtin.equals("minecraft:overworld") || builtin.equals("minecraft:nether")) return builtin;
        return preset(target, active);
    }
}
