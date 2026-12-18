package calcite.world;

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.ByteTag;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.IntTag;
import calcite.wire.NbtCodec.ListTag;
import calcite.wire.NbtCodec.Named;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.NbtCodec.Tag;
import calcite.wire.PacketReader;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public final class SavedChunkFeedTest {
    public static void main(String[] args) throws Exception {
        var registries = VanillaWorldRegistries.v26_4_1();
        originalStateFixtures(registries);
        var blocks = registries.blockStates();
        for (int id = 0; id < blocks.size(); id++)
            require(blocks.decode(blocks.encode(id)) == id, "state NBT round-trip at " + id);
        require(blocks.encode(9).equals(new StringTag("minecraft:grass_block")), "default block is a name");
        require(blocks.encode(8) instanceof CompoundTag, "non-default block writes a compound");
        require(registries.biomes().decode(new StringTag("plains")) == 42, "correct built-in biome network ID");
        require(registries.blockEntityType("minecraft:chest") == 1, "correct registry entity ID");

        Path region = Files.createTempDirectory("calcite-saved-feed");
        try {
            var dst = new ChunkPos(-33, 62);
            var doc = fixture(registries, dst);
            var feed = SavedChunkFeed.vanilla(region, new SavedChunkFeed.Dimension(-64, 1, true), (pos, persisted) -> {
                return Optional.of(ChunkPacket.BlockEntity.at(1, -63, 3, registries.blockEntityType("chest"), null));
            });
            require(feed.read(dst).isEmpty() && Files.list(region).count() == 0, "missing region creates nothing");
            try (var anvil = AnvilRegionFile.open(region, dst.regionX(), dst.regionZ(), false)) {
                doc.writeTo(anvil, AnvilCompression.DEFLATE, 82);
            }
            Path saved = region.resolve(dst.regionFilename());
            byte[] before = Files.readAllBytes(saved);
            var wire = feed.read(dst).orElseThrow();
            require(Arrays.equals(before, Files.readAllBytes(saved)), "serving a saved chunk does not mutate it");
            require(wire.position().equals(dst), "negative region coordinates");
            require(wire.blockEntities().size() == 1 && wire.blockEntities().getFirst().kind() == 1
                    && wire.blockEntities().getFirst().data() == null, "projected block entity has no private save tag");
            require(!new String(wire.encode(), StandardCharsets.ISO_8859_1).contains("private chest contents"), "no raw saved NBT");
            byte[] skyMask = wire.light().skyMask(), blockMask = wire.light().blockMask();
            require(Arrays.equals(skyMask, new byte[]{4}) && Arrays.equals(blockMask, new byte[]{2}), "section above and explicit zero layer");
            require(wire.light().sky().getFirst()[0] == -1 && wire.light().block().getFirst()[0] == 0, "layer payloads");
            require(wire.heightmaps().getFirst().words()[0] == 2, "heightmap primed from real mixed NBT states");
            PacketReader r = new PacketReader(wire.sections());
            require(r.u16() == 2 && r.u16() == 0, "loaded block and fluid count");
            require(r.u8() == 4 && r.varInt() == 3, "block palette count");
            require(r.varInt() == 1 && r.varInt() == 0 && r.varInt() == 8, "mixed palette order and state registry translation");

            var bad = new LinkedHashMap<>(doc.tag().children());
            bad.remove("isLightOn");
            try {
                feed.fromDocument(document(bad));
                throw new AssertionError("unlit chunk was sent");
            } catch (IOException expected) { require(expected.getMessage().contains("relighting"), "unlit diagnostic"); }
            try (var readonly = AnvilRegionFile.openReadOnly(region, dst.regionX(), dst.regionZ())) {
                try {
                    readonly.clear(dst, 5); throw new AssertionError("read-only region was writable");
                } catch (IOException expected) { require(expected.getMessage().contains("read-only"), "read-only diagnostic"); }
            }
        } finally {
            try (var walk = Files.walk(region)) {
                for (Path path : walk.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
        System.out.println("SavedChunkFeedTest: 37,840 state roundtrips, published state range hashes, live Anvil packet and projection");
    }

    private static ChunkNbtDocument fixture(VanillaWorldRegistries registries, ChunkPos position) throws IOException {
        var blocks = new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES, registries.blockStates().size(), 0);
        blocks.set(0, 0, 0, 1);
        blocks.set(0, 1, 0, 8);
        var biome = new RuntimePalette(RuntimePalette.Kind.BIOMES, registries.biomes().size(), 42);
        var ground = ChunkSectionNbt.create(-4)
                .withPalette(RuntimePalette.Kind.BLOCK_STATES, registries.blockStates(), blocks)
                .withPalette(RuntimePalette.Kind.BIOMES, registries.biomes(), biome)
                .withLight(false, new NibbleLayer(0));
        var upper = ChunkSectionNbt.create(-3).withLight(true, new NibbleLayer(15));
        var tags = new LinkedHashMap<>(ChunkNbtDocument.createFull(position, -4).withSection(ground).withSection(upper).tag().children());
        tags.put("isLightOn", new ByteTag((byte) 1));
        var entity = new CompoundTag(Map.of("id", new StringTag("minecraft:chest"),
                "x", new IntTag(position.x() * 16 + 1), "y", new IntTag(-63), "z", new IntTag(position.z() * 16 + 3),
                "Items", new StringTag("private chest contents")));
        tags.put("block_entities", new ListTag(10, List.of(entity)));
        return document(tags);
    }

    private static ChunkNbtDocument document(Map<String, Tag> tags) throws IOException {
        return ChunkNbtDocument.read(NbtCodec.writeNamed(new Named("", new CompoundTag(tags))));
    }

    private static void originalStateFixtures(VanillaWorldRegistries registries) throws Exception {
        try (var source = SavedChunkFeedTest.class.getResourceAsStream("block-state-by-id-26.4.1.tsv");
             var reader = new BufferedReader(new InputStreamReader(source, StandardCharsets.UTF_8))) {
            for (String line; (line = reader.readLine()) != null;) {
                String[] fields = line.split("\t");
                long start = Long.parseLong(fields[1]); int count = Integer.parseInt(fields[2]);
                var defaults = new StringBuilder(); var names = new StringBuilder();
                for (int offset = 0; offset < count; offset++) {
                    long id = start + offset;
                    if (offset > 0) names.append(',');
                    if (id < 0 || id >= registries.blockStates().size()) { names.append("null"); continue; }
                    int state = (int) id;
                    if (registries.defaultState(state)) {
                        if (!defaults.isEmpty()) defaults.append(',');
                        defaults.append(id);
                    }
                    names.append('"').append(registries.commandText(state)).append('"');
                }
                String json = "{\"defaults\":[" + defaults + "],\"round_trip_mismatches\":[],\"states\":[" + names + "]}";
                String sha = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(json.getBytes(StandardCharsets.UTF_8)));
                require(sha.equals(fields[3]), fields[0] + " mismatch " + sha);
            }
        }
    }

    private static void require(boolean success, String label) {
        if (!success) throw new AssertionError(label);
    }
}
