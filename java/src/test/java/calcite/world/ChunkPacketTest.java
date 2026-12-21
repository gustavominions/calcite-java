package calcite.world;

import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import calcite.wire.PacketReader;
import calcite.wire.PacketWriter;
import calcite.wire.PacketRegistry;
import calcite.wire.ProtocolException;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

public final class ChunkPacketTest {
    /** Adaptation of Calcite src/test/virtual_objects.calx::chunk_packet, with independent field bytes. */
    public static void main(String[] args) throws Exception {
        WorldChunk world = new WorldChunk(-64, 24, ChunkProperties.vanilla26_4_1(), 0);
        for (int y = -64; y < -60; y++) for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++)
            world.setBlock(x, y, z, 1);
        for (int i = 0; i < 300; i++) world.setBlock(i & 15, i >>> 8, (i >>> 4) & 15, i + 2);
        long[] height = new long[37]; Arrays.fill(height, 9);
        byte[] sky = new byte[2048]; Arrays.fill(sky, (byte) 7);
        var position = new ChunkPos(2, -1);
        var light = new ChunkPacket.Light(new byte[]{1, 2}, new byte[]{3}, new byte[0], new byte[]{4}, List.of(sky), List.of());
        var packet = new ChunkPacket(position, List.of(new ChunkPacket.Heightmap(1, height)), world.writePacketSections(),
                List.of(new ChunkPacket.BlockEntity(0x13, (short) -62, 2, null),
                        new ChunkPacket.BlockEntity(0x24, (short) -62, 2, new NbtCodec.IntTag(5))), light);
        byte[] expected = originalFixture(sky);
        byte[] encoded = packet.encode();
        require(Arrays.equals(encoded, expected), "actual Calcite virtual-object chunk packet bytes");
        var decoded = ChunkPacket.decode(encoded);
        require(Arrays.equals(encoded, decoded.encode()), "raw chunk roundtrip");
        require(decoded.position().equals(position), "packet position");
        require(decoded.blockEntities().getFirst().data() == null, "absent tag");
        require(decoded.blockEntities().getLast().data().equals(new NbtCodec.IntTag(5)), "network Tag, not named root");
        require(decoded.blockEntities().getLast().x() == 2 && decoded.blockEntities().getLast().z() == 4, "packed XZ");
        require(decoded.light().sky().size() == 1 && decoded.light().sky().getFirst()[2047] == 7, "explicit light layer");
        require(Arrays.equals(new ChunkPacket.LightUpdate(new ChunkPos(-100, -2), light).encode(),
                ChunkPacket.LightUpdate.decode(new ChunkPacket.LightUpdate(new ChunkPos(-100, -2), light).encode()).encode()),
                "standalone light update signed VarInt coordinates");
        try {
            ChunkPacket.decode(Arrays.copyOf(encoded, encoded.length - 1));
            throw new AssertionError("truncation accepted");
        } catch (ProtocolException expectedTruncation) { /* expected */ }

        var packed = ChunkPacket.Light.fromLayers(Arrays.asList(null, new NibbleLayer(15), new NibbleLayer(0)),
                Arrays.asList(new NibbleLayer(0), NibbleLayer.fromBytes(new byte[2048]), null));
        require(Arrays.equals(packed.skyMask(), new byte[]{2}) && Arrays.equals(packed.emptySkyMask(), new byte[]{4}),
                "sky: missing, full and zero are distinct");
        require(Arrays.equals(packed.blockMask(), new byte[]{2}) && Arrays.equals(packed.emptyBlockMask(), new byte[]{1}),
                "block: explicit zero bytes are a present layer");
        require(packed.block().getFirst().length == 2048, "explicit zero payload");
        require(ChunkPacket.fromWorld(position, world, packed, List.of()).heightmaps().stream()
                .map(ChunkPacket.Heightmap::kind).toList().equals(List.of(1, 4, 5)), "Calcite heightmap order");

        var local = new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES, 37840, 0);
        for (int i = 1; i < 18; i++) local.set(i, i);
        require(local.bits() == 5 && local.wire()[0] == 5 && local.wireAligned()[0] == 8, "D271 aligns only on send");
        var r = new PacketReader(local.wireAligned());
        require(r.u8() == 8 && r.varInt() == 18, "widened block palette header");
        for (int i = 0; i < 18; i++) require(r.varInt() == i, "widened palette IDs preserved");
        require(r.i64() == 0x0706050403020100L, "widened words preserve the per-entry index");
        require(local.wire()[0] == 5, "alignment does not mutate the source palette");
        exactBody();
        ownedInputsStayIsolated();
        System.out.println("ChunkPacketTest: upstream virtual_objects chunk bytes, global/8-bit palettes, masks, entities and light update");
    }

    private static void ownedInputsStayIsolated() throws Exception {
        var world = new WorldChunk(0, 1, ChunkProperties.vanilla26_4_1(), 0);
        var pos = new ChunkPos(0, 0);
        var blockBytes = new byte[NibbleLayer.BYTE_SIZE];
        blockBytes[0] = 6;
        var layer = NibbleLayer.fromBytes(blockBytes);
        blockBytes[0] = 0;
        require(layer.get(0) == 6, "public layer constructor copies caller input");
        var disk = ChunkSectionNbt.create(0).withLight(false, layer);
        var readLayer = disk.light(false).orElseThrow();
        readLayer.set(0,3);
        require(disk.light(false).orElseThrow().get(0) == 6, "mutating loaded layer cannot edit saved NBT");

        var light = ChunkPacket.Light.fromLayers(List.of(), List.of(layer));
        var selected = new java.util.BitSet();
        selected.set(0);
        var part = light.sections(new java.util.BitSet(), selected);
        var snapshot = ChunkPacket.fromWorld(pos, world, light, List.of());
        byte[] expected = snapshot.encode();
        layer.set(0,9);
        world.setBlock(0,0,0,1);
        snapshot.sections()[0] ^= 0xff;
        light.blockMask()[0] ^= 0xff;
        light.block().getFirst()[0] = 0;
        part.block().getFirst()[0] = 0;
        require(part.block().getFirst()[0] == 6 && light.block().getFirst()[0] == 6, "filtered light stays detached");
        require(Arrays.equals(expected, snapshot.encode()), "mutating source data does not alter the packet");
        byte[] onWire = expected.clone();
        var decoded = ChunkPacket.decode(onWire);
        Arrays.fill(onWire,(byte)0);
        require(Arrays.equals(expected, decoded.encode()), "decoding cannot retain caller-owned packet input");
    }

    private static void exactBody() throws Exception {
        var rng = new Random(67668);
        for (int n : new int[]{0, 1, 127, 128, 16383, 16384, 2097152}) {
            byte[] sections = new byte[n], layer = new byte[Math.min(n, 2048)];
            byte[] mask = n == 0 ? new byte[0] : new byte[]{17, 21, -1};
            long[] words = new long[Math.min(n, 1024)];
            rng.nextBytes(sections);
            rng.nextBytes(layer);
            for (int i = 0; i < words.length; i++) words[i] = rng.nextLong();
            var pos = new ChunkPos(Integer.MIN_VALUE, Integer.MAX_VALUE);
            var light = new ChunkPacket.Light(mask, mask, mask, mask, List.of(layer), List.of(layer, layer));
            var maps = List.of(new ChunkPacket.Heightmap(-105, words));
            var packet = new ChunkPacket(pos, maps, sections, List.of(), light);

            var expected = new PacketWriter().varInt(PacketRegistry.id(MinecraftProtocol.State.PLAY,
                    PacketRegistry.Direction.CLIENTBOUND, "level_chunk_with_light"))
                    .i32(pos.x()).i32(pos.z()).varInt(1).varInt(-105).varInt(words.length);
            for (long word : words) expected.i64(word);
            expected.varInt(sections.length).raw(sections).varInt(0);
            for (int i = 0; i < 4; i++) expected.varInt(mask.length).raw(mask);
            expected.varInt(1).varInt(layer.length).raw(layer).varInt(2)
                    .varInt(layer.length).raw(layer).varInt(layer.length).raw(layer);
            var encoded = packet.encode();
            require(Arrays.equals(expected.toByteArray(),encoded), "exact-sized body " + n);
            encoded[0] ^= 0xff;
            require(Arrays.equals(expected.toByteArray(),packet.encode()), "queued body cannot mutate future sends");
        }
    }

    private static byte[] originalFixture(byte[] sky) throws Exception {
        var sectionBytes = new ByteArrayOutputStream();
        var s = new DataOutputStream(sectionBytes);
        for (int i = 0; i < 24; i++) {
            if (i == 0) {
                s.writeShort(1024); s.writeShort(0);
                s.writeByte(4); s.writeByte(2); s.writeByte(0); s.writeByte(1);
                for (int j = 0; j < 256; j++) s.writeLong(j < 64 ? 0x1111111111111111L : 0);
            } else if (i == 4) {
                s.writeShort(300); s.writeShort(71);
                s.writeByte(16);
                for (int j = 0; j < 1024; j++) {
                    long word = 0;
                    for (int k = 0; k < 4; k++) if (j * 4 + k < 300) word |= (long) (j * 4 + k + 2) << (16 * k);
                    s.writeLong(word);
                }
            } else {
                s.writeShort(0); s.writeShort(0); s.writeByte(0); s.writeByte(0);
            }
            // Single-valued registry ID 0 for biomes.
            s.writeByte(0); s.writeByte(0);
        }
        var bytes = new ByteArrayOutputStream();
        var out = new DataOutputStream(bytes);
        vint(out, PacketRegistry.id(MinecraftProtocol.State.PLAY, PacketRegistry.Direction.CLIENTBOUND, "level_chunk_with_light"));
        out.writeInt(2); out.writeInt(-1); out.writeByte(1); out.writeByte(1); out.writeByte(37);
        for (int i = 0; i < 37; i++) out.writeLong(9);
        vint(out, sectionBytes.size()); out.write(sectionBytes.toByteArray());
        out.writeByte(2);
        out.writeByte(0x13); out.writeShort(-62); out.writeByte(2); out.writeByte(0);
        out.writeByte(0x24); out.writeShort(-62); out.writeByte(2); out.writeByte(3); out.writeInt(5);
        out.write(new byte[]{2, 1, 2, 1, 3, 0, 1, 4});
        out.writeByte(1); vint(out, 2048); out.write(sky); out.writeByte(0);
        return bytes.toByteArray();
    }

    private static void vint(DataOutputStream out, int value) throws Exception {
        for (; value >= 128; value >>>= 7) out.writeByte((value & 127) | 128);
        out.writeByte(value);
    }

    private static void require(boolean success, String label) {
        if (!success) throw new AssertionError(label);
    }
}
