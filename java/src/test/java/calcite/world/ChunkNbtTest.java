package calcite.world;

import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.NbtCodec.Tag;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

import static calcite.world.RuntimePalette.Kind.BIOMES;
import static calcite.world.RuntimePalette.Kind.BLOCK_STATES;
import static calcite.world.RuntimePalette.Kind.NOISE_BIOMES;

public final class ChunkNbtTest {
    // An independently constructed binary fixture using the 26.4.1 Calx writer's field order.
    private static final String GOLDEN = "24d74ea94374020d68def62f4afbaec5b915db05b1a44bd2483e83d8043d4194";
    private static final ChunkSectionNbt.Registry BLOCKS = registry(List.of(
            new CompoundTag(Map.of("Name", new StringTag("minecraft:air"))),
            new CompoundTag(Map.of("Name", new StringTag("minecraft:stone")))));
    private static final ChunkSectionNbt.Registry BIOME_NAMES = registry(List.of(
            new StringTag("minecraft:plains"), new StringTag("minecraft:forest")));

    public static void main(String[] args) throws Exception {
        ChunkPos pos = new ChunkPos(-33, 63);
        var blocks = new RuntimePalette(BLOCK_STATES, BLOCKS.size(), 0);
        blocks.set(1, 1); // mixed 4-bit palette: first word is 0x10
        var biomes = new RuntimePalette(BIOMES, BIOME_NAMES.size(), 0);
        biomes.set(0, 1); // first-appearance palette order forest/plain; first word 0xffff_ffff_ffff_fffe
        var noise = new RuntimePalette(NOISE_BIOMES, BIOME_NAMES.size(), 1);
        var section = ChunkSectionNbt.create(-4)
                .withLight(false, new NibbleLayer(0))
                .withPalette(BIOMES, BIOME_NAMES, biomes)
                .withLight(true, new NibbleLayer(15))
                .withPalette(NOISE_BIOMES, BIOME_NAMES, noise)
                .withPalette(BLOCK_STATES, BLOCKS, blocks);
        var doc = ChunkNbtDocument.createFull(pos, -4).withSection(section);
        byte[] bytes = doc.bytes();
        String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        require(GOLDEN.equals(hash), "expected raw named-root bytes; got sha256=" + hash);

        var decoded = ChunkNbtDocument.read(bytes);
        require(Arrays.equals(decoded.bytes(), bytes), "byte-preserving load/save");
        require(decoded.position().equals(pos), "negative Anvil region position");
        require(decoded.status().orElseThrow().equals("minecraft:full"), "current-format status key");
        var restored = decoded.section(-4).orElseThrow();
        require(restored.palette(BLOCK_STATES, BLOCKS).orElseThrow().get(1) == 1, "block palette from disk");
        require(restored.palette(BIOMES, BIOME_NAMES).orElseThrow().get(0) == 1, "biome palette from disk");
        require(restored.palette(BIOMES, BIOME_NAMES).orElseThrow().get(1) == 0, "biome data from disk");
        require(restored.palette(NOISE_BIOMES, BIOME_NAMES).orElseThrow().get(63) == 1, "noise biome singleton");
        require(restored.light(true).orElseThrow().get(15, 15, 15) == 15, "full skylight stored");
        require(!restored.light(false).orElseThrow().isEmpty(), "explicit zero block light survives");
        require(restored.withLight(false, null).light(false).isEmpty(), "unset light distinguished from zero");
        require(decoded.withSection(restored).sections().size() == 1, "replace unique section at original position");
        require(decoded.withSection(ChunkSectionNbt.create(-3)).sections().size() == 2, "append new section");

        Path dir = Files.createTempDirectory("calcite-chunk-nbt");
        try {
            try (var region = AnvilRegionFile.open(dir, pos.regionX(), pos.regionZ(), false)) {
                doc.writeTo(region, AnvilCompression.DEFLATE, 100);
                ChunkPos wrong = new ChunkPos(pos.x() - 1, pos.z());
                region.write(wrong, bytes, AnvilCompression.STORED, 101);
                try {
                    ChunkNbtDocument.readFrom(region, wrong);
                    throw new AssertionError("mismatched chunk coordinates accepted");
                } catch (IOException expected) {
                    require(expected.getMessage().contains("position"), "wrong slot diagnostic");
                }
            }
            try (var region = AnvilRegionFile.open(dir, pos.regionX(), pos.regionZ(), false)) {
                require(Arrays.equals(bytes, ChunkNbtDocument.readFrom(region, pos).orElseThrow().bytes()), "restart Anvil roundtrip");
            }
        } finally {
            try (var walk = Files.walk(dir)) {
                for (Path file : walk.sorted(Comparator.reverseOrder()).toList()) Files.delete(file);
            }
        }
        System.out.println("ChunkNbtTest: deterministic named-root bytes, mixed block/biome palettes, light, Anvil reopen");
    }

    private static ChunkSectionNbt.Registry registry(List<Tag> states) {
        return new ChunkSectionNbt.Registry() {
            public int size() { return states.size(); }
            public Tag encode(int id) { return states.get(id); }
            public int decode(Tag tag) { return states.indexOf(tag); }
        };
    }

    private static void require(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
    }
}
