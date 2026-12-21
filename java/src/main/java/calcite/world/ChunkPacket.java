package calcite.world;

import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import calcite.wire.PacketReader;
import calcite.wire.PacketRegistry;
import calcite.wire.PacketWriter;
import calcite.wire.ProtocolException;
import calcite.wire.TcpFrameCodec;

import java.io.IOException;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.Objects;

/** The 26.4.1 Play chunk and light update bodies, including the leading packet ID. */
public final class ChunkPacket {
    private static final int CHUNK = packetId("level_chunk_with_light");
    private static final int LIGHT_UPDATE = packetId("light_update");
    private static final int MAX_SECTIONS_BYTES = 2_097_152, MAX_LIGHT_LAYER = 2048;
    private static final int MAX_MAPS = 256, MAX_MAP_WORDS = 1024, MAX_LIGHT_SECTIONS = 256;
    private static final int MAX_BLOCK_ENTITIES = 1_040_384; // 254 * 16^3, the largest dimension.
    private static final NbtCodec.Limits BLOCK_ENTITY_BUDGET = new NbtCodec.Limits(64, 65_536, 2_097_152, 1_048_576);
    private final ChunkPos pos;
    private final byte[] sections;
    private final List<Heightmap> heightmaps;
    private final List<BlockEntity> blockEntities;
    private final Light light;

    public ChunkPacket(ChunkPos pos, List<Heightmap> heightmaps, byte[] sections, List<BlockEntity> blockEntities, Light light) {
        this(pos, heightmaps, sections, blockEntities, light, false);
    }

    private ChunkPacket(ChunkPos pos, List<Heightmap> heightmaps, byte[] sections,
                        List<BlockEntity> blockEntities, Light light, boolean ownedSections) {
        this.pos = Objects.requireNonNull(pos, "position");
        this.heightmaps = List.copyOf(heightmaps);
        this.sections = ownedSections ? sections : sections.clone();
        this.blockEntities = List.copyOf(blockEntities);
        this.light = Objects.requireNonNull(light, "light");
        if (sections.length > MAX_SECTIONS_BYTES || this.heightmaps.size() > MAX_MAPS
                || this.blockEntities.size() > MAX_BLOCK_ENTITIES) throw new IllegalArgumentException("oversized chunk fields");
    }

    /** As pinned Calcite sends them: world surface, motion blocking, then motion blocking without leaves. */
    public static ChunkPacket fromWorld(ChunkPos pos, WorldChunk chunk, Light light, List<BlockEntity> entities) {
        return new ChunkPacket(pos, List.of(
                of(chunk, WorldChunk.Heightmap.WORLD_SURFACE),
                of(chunk, WorldChunk.Heightmap.MOTION_BLOCKING),
                of(chunk, WorldChunk.Heightmap.MOTION_BLOCKING_NO_LEAVES)),
                chunk.writePacketSections(), entities, light, true);
    }

    private static Heightmap of(WorldChunk chunk, WorldChunk.Heightmap kind) {
        return new Heightmap(kind.ordinal(), chunk.heightWords(kind));
    }

    public ChunkPos position() { return pos; }
    public List<Heightmap> heightmaps() { return heightmaps; }
    public byte[] sections() { return sections.clone(); }
    public List<BlockEntity> blockEntities() { return blockEntities; }
    public Light light() { return light; }

    public record Heightmap(int kind, long[] words) {
        public Heightmap {
            if (words.length > MAX_MAP_WORDS) throw new IllegalArgumentException("oversized heightmap");
            words = words.clone();
        }
        @Override public long[] words() { return words.clone(); }
    }

    /** packed_xz is x in the high nibble and z in the low nibble. A null tag writes TAG_End. */
    public record BlockEntity(int packedXz, short y, int kind, NbtCodec.Tag data) {
        public BlockEntity {
            if ((packedXz & ~255) != 0) throw new IllegalArgumentException("invalid block entity packed position");
            if (data == NbtCodec.End.INSTANCE) data = null;
        }
        public static BlockEntity at(int x, int y, int z, int kind, NbtCodec.Tag data) {
            if ((x & ~15) != 0 || (z & ~15) != 0 || y < Short.MIN_VALUE || y > Short.MAX_VALUE)
                throw new IllegalArgumentException("invalid local block entity position");
            return new BlockEntity((x << 4) | z, (short) y, kind, data);
        }
        public int x() { return packedXz >>> 4; }
        public int z() { return packedXz & 15; }
    }

    /** Wire snapshot. Masks have little-endian bits and byte arrays, not a long array. */
    public static final class Light {
        private final byte[] skyMask, blockMask, emptySkyMask, emptyBlockMask;
        private final List<byte[]> sky, block;

        /**
         * Raw wire representation, also preserves upstream fixtures with independent masks and
         * arrays. To construct a consistent server snapshot use fromLayers.
         */
        public Light(byte[] skyMask, byte[] blockMask, byte[] emptySkyMask, byte[] emptyBlockMask,
                     List<byte[]> sky, List<byte[]> block) {
            this(skyMask, blockMask, emptySkyMask, emptyBlockMask, sky, block, false);
        }

        // Internal construction only: callers pass fresh arrays or reuse immutable snapshot data.
        private Light(byte[] skyMask, byte[] blockMask, byte[] emptySkyMask, byte[] emptyBlockMask,
                      List<byte[]> sky, List<byte[]> block, boolean owned) {
            this.skyMask = mask(skyMask, owned);
            this.blockMask = mask(blockMask, owned);
            this.emptySkyMask = mask(emptySkyMask, owned);
            this.emptyBlockMask = mask(emptyBlockMask, owned);
            this.sky = layers(sky, owned);
            this.block = layers(block, owned);
        }

        /** index 0 represents one section below min_y; a null element represents an absent section. */
        public static Light fromLayers(List<NibbleLayer> sky, List<NibbleLayer> block) {
            if (sky.size() != block.size() && !sky.isEmpty()) throw new IllegalArgumentException("light span differs");
            var s = pack(sky); var b = pack(block);
            return new Light(s.present.toByteArray(), b.present.toByteArray(), s.empty.toByteArray(),
                    b.empty.toByteArray(), s.data, b.data, true);
        }

        public byte[] skyMask() { return skyMask.clone(); }
        public byte[] blockMask() { return blockMask.clone(); }
        public byte[] emptySkyMask() { return emptySkyMask.clone(); }
        public byte[] emptyBlockMask() { return emptyBlockMask.clone(); }
        public List<byte[]> sky() { return layers(sky, false); }
        public List<byte[]> block() { return layers(block, false); }

        /** Filter the owner's full snapshot to the marked sky and block sections independently. */
        public Light sections(BitSet wantedSky, BitSet wantedBlock) {
            var s = part(skyMask, emptySkyMask, sky, wantedSky);
            var b = part(blockMask, emptyBlockMask, block, wantedBlock);
            return new Light(s.present.toByteArray(), b.present.toByteArray(), s.empty.toByteArray(),
                    b.empty.toByteArray(), s.data, b.data, true);
        }

        private static Packed part(byte[] present, byte[] empty, List<byte[]> layers, BitSet wanted) {
            var existing = BitSet.valueOf(present);
            if (existing.cardinality() != layers.size())
                throw new IllegalArgumentException("cannot filter an inconsistent light snapshot");
            var selected = new BitSet();
            var dark = BitSet.valueOf(empty);
            dark.andNot(existing);
            dark.and(wanted);
            var data = new ArrayList<byte[]>();
            int at = 0;
            for (int i = existing.nextSetBit(0); i >= 0; i = existing.nextSetBit(i + 1), at++) {
                if (!wanted.get(i)) continue;
                selected.set(i);
                data.add(layers.get(at));
            }
            return new Packed(selected, dark, data);
        }

        private static byte[] mask(byte[] value, boolean owned) {
            if (value.length > MAX_LIGHT_SECTIONS / 8) throw new IllegalArgumentException("light mask too wide");
            return owned ? value : value.clone();
        }

        private static List<byte[]> layers(List<byte[]> value, boolean owned) {
            if (value.size() > MAX_LIGHT_SECTIONS) throw new IllegalArgumentException("too many light layers");
            if (owned) {
                for (byte[] layer : value)
                    if (layer.length > MAX_LIGHT_LAYER) throw new IllegalArgumentException("light layer too long");
                return List.copyOf(value);
            }
            return value.stream().map(layer -> {
                if (layer.length > MAX_LIGHT_LAYER) throw new IllegalArgumentException("light layer too long");
                return layer.clone();
            }).toList();
        }

        private record Packed(BitSet present, BitSet empty, List<byte[]> data) {}

        private static Packed pack(List<NibbleLayer> source) {
            if (source.size() > MAX_LIGHT_SECTIONS) throw new IllegalArgumentException("too many light layers");
            var present = new BitSet();
            var empty = new BitSet();
            var data = new ArrayList<byte[]>();
            for (int i = 0; i < source.size(); i++) {
                NibbleLayer layer = source.get(i);
                if (layer == null) continue;
                if (layer.isEmpty()) empty.set(i);
                else {
                    present.set(i);
                    data.add(layer.toBytes());
                }
            }
            return new Packed(present, empty, data);
        }

        private int encodedSize() {
            int bytes = byteArraySize(skyMask) + byteArraySize(blockMask)
                    + byteArraySize(emptySkyMask) + byteArraySize(emptyBlockMask);
            bytes += varIntSize(sky.size()) + varIntSize(block.size());
            for (byte[] layer : sky) bytes += byteArraySize(layer);
            for (byte[] layer : block) bytes += byteArraySize(layer);
            return bytes;
        }

        private void write(ChunkBody body) {
            body.byteArray(skyMask);
            body.byteArray(blockMask);
            body.byteArray(emptySkyMask);
            body.byteArray(emptyBlockMask);
            body.varInt(sky.size());
            for (byte[] layer : sky) body.byteArray(layer);
            body.varInt(block.size());
            for (byte[] layer : block) body.byteArray(layer);
        }

        void write(PacketWriter w) {
            w.byteArray(skyMask, MAX_LIGHT_SECTIONS / 8).byteArray(blockMask, MAX_LIGHT_SECTIONS / 8)
                    .byteArray(emptySkyMask, MAX_LIGHT_SECTIONS / 8).byteArray(emptyBlockMask, MAX_LIGHT_SECTIONS / 8);
            w.varInt(sky.size());
            for (byte[] layer : sky) w.byteArray(layer, MAX_LIGHT_LAYER);
            w.varInt(block.size());
            for (byte[] layer : block) w.byteArray(layer, MAX_LIGHT_LAYER);
        }

        private static Light read(PacketReader r) throws ProtocolException {
            byte[] sky = r.byteArray(MAX_LIGHT_SECTIONS / 8), block = r.byteArray(MAX_LIGHT_SECTIONS / 8);
            byte[] emptySky = r.byteArray(MAX_LIGHT_SECTIONS / 8), emptyBlock = r.byteArray(MAX_LIGHT_SECTIONS / 8);
            return new Light(sky, block, emptySky, emptyBlock, readLayers(r), readLayers(r), true);
        }

        private static List<byte[]> readLayers(PacketReader r) throws ProtocolException {
            int size = r.count(MAX_LIGHT_SECTIONS);
            var layers = new ArrayList<byte[]>(size);
            for (int i = 0; i < size; i++) layers.add(r.byteArray(MAX_LIGHT_LAYER));
            return layers;
        }
    }

    public byte[] encode() throws IOException {
        if (blockEntities.isEmpty()) return encodeWithoutEntities();
        int bytes = varIntSize(CHUNK) + 2 * Integer.BYTES + varIntSize(heightmaps.size())
                + byteArraySize(sections) + varIntSize(blockEntities.size());
        for (Heightmap map : heightmaps) {
            bytes += varIntSize(map.kind) + varIntSize(map.words.length) + Long.BYTES * map.words.length;
        }

        // Encode NBT once and enforce the original per-entity/body limits as we go.
        // The mostly-light packet is usually far larger than those tags; sizing the
        // final buffer avoids growing a stream then duplicating the whole body.
        var tags = new ArrayList<byte[]>(Math.min(blockEntities.size(), 64));
        for (BlockEntity entity : blockEntities) {
            byte[] nbt = entity.data == null ? null : NbtCodec.writeNetwork(entity.data);
            if (nbt != null && nbt.length > BLOCK_ENTITY_BUDGET.bytes())
                throw new ProtocolException("block entity NBT exceeds packet quota");
            bytes += 3 + varIntSize(entity.kind) + (nbt == null ? 1 : nbt.length);
            if (bytes > TcpFrameCodec.MAX_INFLATED_BYTES) throw new ProtocolException("oversized chunk packet");
            tags.add(nbt);
        }
        bytes += light.encodedSize();
        var body = new ChunkBody(bytes);
        body.varInt(CHUNK);
        body.i32(pos.x());
        body.i32(pos.z());
        body.varInt(heightmaps.size());
        for (Heightmap map : heightmaps) {
            body.varInt(map.kind);
            body.varInt(map.words.length);
            for (long word : map.words) body.i64(word);
        }
        body.byteArray(sections);
        body.varInt(blockEntities.size());
        for (int i = 0; i < blockEntities.size(); i++) {
            var entity = blockEntities.get(i);
            body.u8(entity.packedXz);
            body.i16(entity.y);
            body.varInt(entity.kind);
            byte[] nbt = tags.get(i);
            if (nbt == null) body.u8(0);
            else body.raw(nbt);
        }
        light.write(body);
        return body.finish();
    }

    // The common terrain packet has no block entities. Its exact length is already
    // known from the immutable snapshot, so use one owned output instead of expanding
    // a stream buffer and copying again to return it to the caller.
    private byte[] encodeWithoutEntities() throws ProtocolException {
        int bytes = varIntSize(CHUNK) + 2 * Integer.BYTES + varIntSize(heightmaps.size())
                + byteArraySize(sections) + 1 + light.encodedSize();
        for (Heightmap map : heightmaps) {
            bytes += varIntSize(map.kind) + varIntSize(map.words.length) + Long.BYTES * map.words.length;
        }
        var body = new ChunkBody(bytes);
        body.varInt(CHUNK);
        body.i32(pos.x());
        body.i32(pos.z());
        body.varInt(heightmaps.size());
        for (Heightmap map : heightmaps) {
            body.varInt(map.kind);
            body.varInt(map.words.length);
            for (long word : map.words) body.i64(word);
        }
        body.byteArray(sections);
        body.varInt(0); // no block entities
        light.write(body);
        return body.finish();
    }

    private static int byteArraySize(byte[] value) {
        return varIntSize(value.length) + value.length;
    }
    private static int varIntSize(int value) {
        return (38 - Integer.numberOfLeadingZeros(value | 1)) / 7;
    }

    private static final class ChunkBody {
        private static final VarHandle INT = MethodHandles.byteArrayViewVarHandle(int[].class, ByteOrder.BIG_ENDIAN);
        private static final VarHandle LONG = MethodHandles.byteArrayViewVarHandle(long[].class, ByteOrder.BIG_ENDIAN);
        private final byte[] bytes;
        private int at;
        ChunkBody(int size) throws ProtocolException {
            if (size > TcpFrameCodec.MAX_INFLATED_BYTES) throw new ProtocolException("oversized chunk packet");
            bytes = new byte[size];
        }
        void u8(int value) { bytes[at++] = (byte)value; }
        void i16(int value) { u8(value >>> 8); u8(value); }
        void i32(int value) { INT.set(bytes, at, value); at += Integer.BYTES; }
        void i64(long value) { LONG.set(bytes, at, value); at += Long.BYTES; }
        void varInt(int value) {
            while ((value & ~0x7f) != 0) {
                bytes[at++] = (byte) (value | 0x80);
                value >>>= 7;
            }
            bytes[at++] = (byte) value;
        }
        void byteArray(byte[] value) {
            varInt(value.length);
            System.arraycopy(value, 0, bytes, at, value.length);
            at += value.length;
        }
        void raw(byte[] value) {
            System.arraycopy(value, 0, bytes, at, value.length);
            at += value.length;
        }
        byte[] finish() {
            if (at != bytes.length) throw new IllegalStateException("chunk body length differs from its exact size");
            return bytes;
        }
    }

    public static ChunkPacket decode(byte[] bytes) throws IOException {
        PacketReader r = from(bytes, CHUNK);
        var position = new ChunkPos(r.i32(), r.i32());
        int n = r.count(MAX_MAPS);
        var maps = new ArrayList<Heightmap>(n);
        for (int i = 0; i < n; i++) {
            int kind = r.varInt(), words = r.count(MAX_MAP_WORDS);
            if (words > r.remaining() / Long.BYTES) throw new ProtocolException("truncated heightmap");
            long[] data = new long[words];
            for (int j = 0; j < words; j++) data[j] = r.i64();
            maps.add(new Heightmap(kind, data));
        }
        byte[] sections = r.byteArray(MAX_SECTIONS_BYTES);
        int size = r.count(MAX_BLOCK_ENTITIES);
        if (size > r.remaining() / 5) throw new ProtocolException("truncated chunk block entity list");
        var entities = new ArrayList<BlockEntity>(Math.min(size, 1024));
        for (int i = 0; i < size; i++) {
            int at = r.u8(); short y = r.i16(); int kind = r.varInt();
            entities.add(new BlockEntity(at, y, kind, NbtCodec.readNetwork(r, BLOCK_ENTITY_BUDGET)));
        }
        Light light = Light.read(r);
        r.finish();
        return new ChunkPacket(position, maps, sections, entities, light, true);
    }

    public record LightUpdate(ChunkPos position, Light light) {
        public LightUpdate { Objects.requireNonNull(position); Objects.requireNonNull(light); }
        public byte[] encode() throws ProtocolException {
            var body = new ChunkBody(varIntSize(LIGHT_UPDATE) + varIntSize(position.x())
                    + varIntSize(position.z()) + light.encodedSize());
            body.varInt(LIGHT_UPDATE);
            body.varInt(position.x());
            body.varInt(position.z());
            light.write(body);
            return body.finish();
        }
        public static LightUpdate decode(byte[] bytes) throws ProtocolException {
            PacketReader r = from(bytes, LIGHT_UPDATE);
            var value = new LightUpdate(new ChunkPos(r.varInt(), r.varInt()), Light.read(r));
            r.finish();
            return value;
        }
    }

    private static PacketReader from(byte[] bytes, int id) throws ProtocolException {
        if (bytes.length > TcpFrameCodec.MAX_INFLATED_BYTES) throw new ProtocolException("oversized chunk packet");
        var r = new PacketReader(bytes);
        if (r.varInt() != id) throw new ProtocolException("unexpected chunk packet ID");
        return r;
    }

    private static int packetId(String name) {
        int id = PacketRegistry.id(MinecraftProtocol.State.PLAY, PacketRegistry.Direction.CLIENTBOUND, name);
        if (id < 0) throw new ExceptionInInitializerError(name);
        return id;
    }
}
