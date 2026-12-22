package calcite.world;

import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.NbtCodec.Tag;

import java.io.DataInputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/** Base, unmodified world registries from pinned 26.4.1; custom data packs must supply their own. */
public final class VanillaWorldRegistries {
    private final int states;
    private final Block[] blocks;
    private final int[] firsts;
    private final Map<String, Block> byName = new HashMap<>();
    private final Names biomes, blockEntities;
    private final ChunkSectionNbt.Registry blockStates;

    private VanillaWorldRegistries(int states, Block[] blocks, String[] biomeNames, String[] entityNames) {
        this.states = states;
        this.blocks = blocks;
        firsts = Arrays.stream(blocks).mapToInt(b -> b.first).toArray();
        for (Block block : blocks) byName.put(block.name, block);
        biomes = new Names(biomeNames);
        blockEntities = new Names(entityNames);
        blockStates = new ChunkSectionNbt.Registry() {
            public int size() { return states; }
            public Tag encode(int id) { return stateTag(id); }
            public int decode(Tag name) { return stateId(name); }
        };
    }

    public static VanillaWorldRegistries v26_4_1() { return Vanilla.INSTANCE; }
    public ChunkSectionNbt.Registry blockStates() { return blockStates; }
    public ChunkSectionNbt.Registry biomes() { return biomes; }
    public int blockEntityTypeCount() { return blockEntities.size(); }
    public int blockEntityType(String name) { return blockEntities.id(name); }
    public String blockEntityName(int id) { return blockEntities.keys[Objects.checkIndex(id, blockEntities.keys.length)]; }

    /** The canonical block-state text and properties in the same order as vanilla's command parser. */
    public String commandText(int state) {
        Block b = blockAt(state);
        if (b.props.length == 0) return b.name;
        int[] indices = b.indices(state - b.first);
        var text = new StringBuilder(b.name).append('[');
        for (int i = 0; i < indices.length; i++) {
            if (i > 0) text.append(',');
            text.append(b.props[i].name).append('=').append(b.props[i].options[indices[i]]);
        }
        return text.append(']').toString();
    }

    public boolean defaultState(int state) {
        Block b = blockAt(state);
        return state == b.first + b.defaultOffset;
    }

    /** Pinned block registry index for a state, used by mining facts. */
    public int blockType(int state) {
        Objects.checkIndex(state, states);
        int at = Arrays.binarySearch(firsts, state);
        return at < 0 ? -2 - at : at;
    }

    private Tag stateTag(int state) {
        Block b = blockAt(state);
        if (state == b.first + b.defaultOffset) return new StringTag(b.name);
        int[] indices = b.indices(state - b.first);
        // Java HashMap bucket order is how Calcite writes the BlockState.FULL_CODEC compound.
        var properties = new HashMap<String, Tag>();
        for (int i = indices.length - 1; i >= 0; i--) {
            Property p = b.props[i];
            properties.put(p.name, new StringTag(p.options[indices[i]]));
        }
        var tags = new HashMap<String, Tag>();
        tags.put("id", new StringTag(b.name));
        tags.put("properties", new CompoundTag(new LinkedHashMap<>(properties)));
        return new CompoundTag(new LinkedHashMap<>(tags));
    }

    private int stateId(Tag tag) {
        Tag id = tag;
        Tag properties = null;
        if (tag instanceof CompoundTag value) {
            id = value.children().get("id"); properties = value.children().get("properties");
        }
        if (!(id instanceof StringTag name)) throw new IllegalArgumentException("block state's id must be a string");
        Block b = byName.get(qualified(name.value()));
        if (b == null) throw new IllegalArgumentException("unknown block " + name.value());
        if (!(properties instanceof CompoundTag supplied)) return b.first + b.defaultOffset;
        int[] indices = b.indices(b.defaultOffset);
        int offset = 0;
        for (int i = 0; i < b.props.length; i++) {
            Property property = b.props[i];
            if (supplied.children().get(property.name) instanceof StringTag requested) {
                int at = property.index(requested.value());
                if (at >= 0) indices[i] = at;
            }
            offset = offset * property.options.length + indices[i];
        }
        return b.first + offset;
    }

    /** Returns -1 for an unknown block, 0 for an unknown property, or 1 for a stock match. */
    public int blockPropertyStatus(String key, String property) {
        var block = byName.get(key);
        if (block == null) return -1;
        for (var p : block.props) if (p.name.equals(property)) return 1;
        return 0;
    }

    public int blockTypeId(String name) {
        Block block = byName.get(name);
        return block == null ? -1 : blockType(block.first);
    }

    public int blockTypeCount() { return blocks.length; }
    public String blockName(int type) { return blocks[Objects.checkIndex(type,blocks.length)].name; }
    public boolean hasBlockProperty(String block,String name) {
        Block match=byName.get(qualified(block));
        if(match==null)return false;
        for(var prop:match.props)if(prop.name.equals(name))return true;
        return false;
    }
    public boolean hasBlockEntity(int state) { return BlockEntityStates.hasBlockEntity(state); }
    Block definitionAt(int type) { return blocks[Objects.checkIndex(type, blocks.length)]; }
    Block definedBlock(String name) { return byName.get(name); }
    Block blockAt(int state) {
        Objects.checkIndex(state, states);
        int at = Arrays.binarySearch(firsts, state);
        return blocks[at < 0 ? -2 - at : at];
    }
    private static String qualified(String name) { return name.indexOf(':') < 0 ? "minecraft:" + name : name; }

    record Block(String name, int first, int defaultOffset, Property[] props) {
        int[] indices(int offset) {
            int[] result = new int[props.length];
            for (int i = props.length - 1; i >= 0; i--) {
                int count = props[i].options.length;
                result[i] = offset % count;
                offset /= count;
            }
            return result;
        }
    }

    record Property(String name, String[] options, Integer firstInteger) {
        int index(String key) {
            if (firstInteger != null) {
                try {
                    int number = Integer.parseInt(key);
                    long offset = (long) number - firstInteger;
                    return offset >= 0 && offset < options.length ? (int) offset : -1;
                } catch (NumberFormatException invalid) { return -1; }
            }
            for (int i = 0; i < options.length; i++) if (options[i].equals(key)) return i;
            return -1;
        }
    }

    private static final class Names implements ChunkSectionNbt.Registry {
        final String[] keys;
        final Map<String,Integer> ids = new HashMap<>();
        Names(String[] keys) {
            this.keys = keys;
            for (int i = 0; i < keys.length; i++) ids.put(keys[i], i);
        }
        public int size() { return keys.length; }
        public Tag encode(int id) { return new StringTag(keys[Objects.checkIndex(id, keys.length)]); }
        public int decode(Tag name) {
            if (!(name instanceof StringTag text)) throw new IllegalArgumentException("registry name must be a string");
            int id = id(text.value());
            if (id < 0) throw new IllegalArgumentException("unknown registry name " + text.value());
            return id;
        }
        int id(String name) { return ids.getOrDefault(qualified(name), -1); }
    }

    private static final class Vanilla {
        static final VanillaWorldRegistries INSTANCE = load();

        private static VanillaWorldRegistries load() {
            try (var resource = VanillaWorldRegistries.class.getResourceAsStream("registries-26.4.1.bin");
                 var in = new DataInputStream(Objects.requireNonNull(resource, "26.4.1 state data"))) {
                if (in.readInt() != 0x43535431 || in.readInt() != 37840) throw new IOException("invalid state header");
                int blockCount = in.readUnsignedShort(), props = in.readUnsignedShort();
                int biomes = in.readUnsignedShort(), blockEntities = in.readUnsignedShort();
                var properties = new Property[props];
                for (int i = 0; i < props; i++) {
                    String name = in.readUTF();
                    String[] options = new String[in.readUnsignedShort()];
                    for (int k = 0; k < options.length; k++) options[k] = in.readUTF();
                    properties[i] = new Property(name, options, numericStart(options));
                }
                var blocks = new Block[blockCount];
                for (int i = 0; i < blockCount; i++) {
                    String name = qualified(in.readUTF());
                    int first = in.readInt(), def = in.readUnsignedShort();
                    var schema = new Property[in.readUnsignedByte()];
                    for (int k = 0; k < schema.length; k++) schema[k] = properties[in.readUnsignedShort()];
                    blocks[i] = new Block(name, first, def, schema);
                }
                var biomeNames = list(in, biomes);
                var entityNames = list(in, blockEntities);
                if (in.read() != -1) throw new IOException("trailing registry data");
                return new VanillaWorldRegistries(37840, blocks, biomeNames, entityNames);
            } catch (IOException e) { throw new IllegalStateException("cannot read built-in world registries", e); }
        }

        private static Integer numericStart(String[] options) {
            try {
                int first = Integer.parseInt(options[0]);
                for (int i = 0; i < options.length; i++) if (!options[i].equals(Integer.toString(first + i))) return null;
                return first;
            } catch (NumberFormatException e) { return null; }
        }

        private static String[] list(DataInputStream in, int length) throws IOException {
            String[] names = new String[length];
            for (int i = 0; i < length; i++) names[i] = qualified(in.readUTF());
            return names;
        }
    }
}
