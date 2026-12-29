package calcite.pack;

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.ByteTag;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.IntTag;
import calcite.wire.NbtCodec.Tag;
import calcite.world.SavedChunkFeed;
import calcite.world.VanillaWorldRegistries;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.stream.IntStream;

/** Dimension type registry entries, including the network form of pack definitions. */
public final class ServerDimensionTypes {
    public record Type(String id, SavedChunkFeed.Dimension bounds, boolean ceiling, CompoundTag data) {}
    private final Map<String, Type> custom;
    private final java.util.List<SavedDimensions.Reference> references;
    private final ServerDataPacks packOwner;

    private ServerDimensionTypes(Map<String, Type> custom,java.util.List<SavedDimensions.Reference> references,ServerDataPacks packOwner) {
        this.custom = Map.copyOf(custom);
        this.references = java.util.List.copyOf(references);
        this.packOwner=packOwner;
    }

    java.util.List<SavedDimensions.Reference> references(ServerDataPacks packs)throws IOException{
        if(packs!=packOwner)throw new IOException("dimension definitions are not owned by the selected pack snapshot");
        return references;
    }

    public static ServerDimensionTypes load(ServerDataPacks packs) throws IOException {
        var out = new HashMap<String, Type>();
        var builtin = VanillaWorldRegistries.v26_4_1();
        var blocks = IntStream.range(0, builtin.blockTypeCount())
                .mapToObj(builtin::blockName).collect(java.util.stream.Collectors.toUnmodifiableSet());
        var tagDeclarations = packs.tags("block", java.util.List.of()).tags();
        var deferred = new ArrayList<SavedDimensions.Reference>();
        var bindings = new SavedDimensions.Bindings(
                // Stock tags remain available unless a pack explicitly filters them.
                id -> tagDeclarations.entries(id(id)).isPresent() || packs.includesStock(id(id).namespace(), "tags/block/" + path(id) + ".json"),
                blocks, deferred);
        for (var entry : packs.resources("dimension_type", ".json").entrySet()) {
            OrdinaryRegistryCodec.Decoded decoded;
            try { decoded = OrdinaryRegistryCodec.read("dimension_type", entry.getValue(), null, bindings); }
            catch (IllegalArgumentException | UnsupportedOperationException invalid) {
                throw new IOException("unsupported dimension type " + entry.getKey(), invalid);
            }
            if (decoded.error() != null)
                throw new IOException("invalid dimension type " + entry.getKey() + ": " + decoded.error());
            if (!(NbtCodec.readNetwork(decoded.packet()) instanceof CompoundTag data))
                throw new IOException("invalid dimension type compound");
            int min = integer(data.children().get("min_y")), height = integer(data.children().get("height"));
            boolean sky = flag(data.children().get("has_skylight")), ceiling = flag(data.children().get("has_ceiling"));
            try {
                out.put(entry.getKey(), new Type(entry.getKey(), new SavedChunkFeed.Dimension(min, height / 16, sky), ceiling, data));
            } catch (IllegalArgumentException invalid) {
                throw new IOException("invalid bounds for dimension type " + entry.getKey(), invalid);
            }
        }
        return new ServerDimensionTypes(out,deferred,packs);
    }

    public Map<String, CompoundTag> networkEntries() {
        var out = new HashMap<String, CompoundTag>();
        custom.forEach((id, type) -> out.put(id, type.data()));
        return Map.copyOf(out);
    }

    public Type resolve(String id, ServerDataPacks packs) throws IOException {
        var supplied = custom.get(id);
        if (supplied != null) return supplied;
        if (!packs.includesStock(id(id).namespace(), "dimension_type/" + path(id) + ".json"))
            throw new IOException("dimension type filtered by a data pack: " + id);
        return switch (id) {
            case "minecraft:overworld" -> new Type(id, new SavedChunkFeed.Dimension(-64, 24, true), false, null);
            case "minecraft:overworld_caves" -> new Type(id, new SavedChunkFeed.Dimension(-64, 24, true), true, null);
            case "minecraft:the_nether" -> new Type(id, new SavedChunkFeed.Dimension(0, 16, false), true, null);
            case "minecraft:the_end" -> new Type(id, new SavedChunkFeed.Dimension(0, 16, true), false, null);
            default -> throw new IOException("unknown dimension type " + id);
        };
    }

    private static PackResourceStacks.Id id(String name) {
        int colon = name.indexOf(':');
        return new PackResourceStacks.Id(colon < 0 ? "minecraft" : name.substring(0, colon), path(name));
    }
    private static String path(String id) { return id.substring(id.indexOf(':') + 1); }
    private static int integer(Tag tag) throws IOException {
        if (tag instanceof IntTag value) return value.value();
        throw new IOException("missing dimension integer");
    }
    private static boolean flag(Tag tag) throws IOException {
        if (tag instanceof ByteTag value) return value.value() != 0;
        throw new IOException("missing dimension flag");
    }
}
