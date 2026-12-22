import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.world.AnvilRegionFile;
import calcite.world.ChunkNbtDocument;
import calcite.world.ChunkPos;
import calcite.world.NibbleLayer;
import calcite.world.SavedChunkFeed;
import calcite.world.StockWorldInitializer;
import calcite.world.WorldChunk;

import java.io.DataOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.GZIPOutputStream;

/** Test driver and detached save reader. No generation code is replaced in the server runs. */
public final class StockProductionWitness {
    private static final long SEED = 42L;
    private static final int CENTER_X = 64, CENTER_Z = -64;
    private static final List<WorldChunk.Heightmap> HEIGHTS = List.of(
            WorldChunk.Heightmap.WORLD_SURFACE, WorldChunk.Heightmap.OCEAN_FLOOR,
            WorldChunk.Heightmap.MOTION_BLOCKING, WorldChunk.Heightmap.MOTION_BLOCKING_NO_LEAVES);

    @FunctionalInterface
    private interface Feed { void write(DataOutputStream out) throws IOException; }

    public static void main(String[] args) throws Exception {
        if (args.length == 4 && args[0].equals("create")) {
            create(Path.of(args[1]), Path.of(args[2]), args[3]);
        } else if (args.length == 3 && args[0].equals("witness")) {
            witness(Path.of(args[1]), args[2]);
        } else throw new IllegalArgumentException("create WORLD ASSETS REALM | witness WORLD REALM");
    }

    private static SavedChunkFeed.Dimension dimension(String realm) {
        return switch (realm) {
            case "the_end" -> new SavedChunkFeed.Dimension(0, 16, true);
            case "overworld" -> new SavedChunkFeed.Dimension(-64, 24, true);
            default -> throw new IllegalArgumentException("only the_end and overworld are defined");
        };
    }

    private static void create(Path world, Path assets, String realm) throws IOException {
        dimension(realm);
        // Stock setup has a fresh, already materialized spawn. The far target starts empty.
        StockWorldInitializer.createFlat(world, assets, SEED);
        var forced = new CompoundTag(Map.of("type", new StringTag("minecraft:forced"),
                "level", new IntTag(31), "chunk_pos", new IntArrayTag(new int[]{CENTER_X,CENTER_Z})));
        savedData(world.resolve("dimensions/minecraft").resolve(realm).resolve("data/minecraft/chunk_tickets.dat"),
                Map.of("tickets", new ListTag(10, List.of(forced))));
        savedData(world.resolve("data/minecraft/game_rules.dat"),
                Map.of("minecraft:random_tick_speed", new IntTag(0), "minecraft:spawn_mobs", new ByteTag((byte)0)));
    }

    private static void savedData(Path file, Map<String,Tag> data) throws IOException {
        Files.createDirectories(file.getParent());
        var envelope = new CompoundTag(Map.of("DataVersion", new IntTag(ChunkNbtDocument.DATA_VERSION_26_4_1),
                "data", new CompoundTag(data)));
        try (var out = new GZIPOutputStream(Files.newOutputStream(file, java.nio.file.StandardOpenOption.CREATE_NEW))) {
            out.write(NbtCodec.writeNamed(new Named("", envelope)));
        }
    }

    private static void witness(Path world, String realm) throws Exception {
        var r = world.resolve("dimensions/minecraft").resolve(realm).resolve("region");
        var dim = dimension(realm);
        // One row per expected chunk, including missing and not-yet-ready columns.
        for (int x = CENTER_X-2; x <= CENTER_X+2; x++) for (int z = CENTER_Z-2; z <= CENTER_Z+2; z++) {
            var pos = new ChunkPos(x,z);
            byte[] raw = null;
            if (Files.isRegularFile(r.resolve(pos.regionFilename()))) {
                try (var file = AnvilRegionFile.open(r,pos.regionX(),pos.regionZ(),false)) {
                    if (!file.diagnostics().isEmpty()) throw new IOException("invalid region for " + pos);
                    raw = file.read(pos).orElse(null);
                }
            }
            if (raw == null) { System.out.printf("%d\t%d\tmissing%n",x,z); continue; }
            var doc = ChunkNbtDocument.read(raw);
            if (!doc.position().equals(pos)) throw new IOException("wrong position in Anvil slot " + pos);
            String status = doc.status().orElse("");
            if (!status.equals("minecraft:full") && !status.equals("full")) {
                System.out.printf("%d\t%d\tnot-full%n",x,z);
                continue;
            }
            if (!(doc.tag().children().get("isLightOn") instanceof ByteTag b) || b.value() == 0) {
                System.out.printf("%d\t%d\tunlit%n",x,z);
                continue;
            }
            var loaded = SavedChunkFeed.decodeStock(doc,dim);
            var data = loaded.world();
            String blocks = digest(o -> {
                for (int y = data.minY(); y < data.maxYExclusive(); y++)
                    for (int dz = 0; dz < 16; dz++) for (int dx = 0; dx < 16; dx++) o.writeInt(data.block(dx,y,dz));
            });
            String biomes = digest(o -> {
                for (int y = data.minY(); y < data.maxYExclusive(); y += 4)
                    for (int dz = 0; dz < 16; dz += 4) for (int dx = 0; dx < 16; dx += 4) o.writeInt(data.biome(dx,y,dz));
            });
            String light = digest(o -> { layers(o,loaded.sky()); layers(o,loaded.block()); });
            String heights = digest(o -> {
                for (var kind : HEIGHTS) for (long w : data.heightWords(kind)) o.writeLong(w);
            });
            String packet = digest(o -> o.write(loaded.packet().encode()));
            var semantic = new TreeMap<>(doc.tag().children());
            semantic.remove("LastUpdate"); // intentionally differs when one server checkpoints more ticks
            String nbt = digest(o -> o.write(NbtCodec.writeNamed(new Named("",canonical(new CompoundTag(semantic))))));
            System.out.printf("%d\t%d\tfull-lit\t%s\t%s\t%s\t%s\t%s\t%s%n",
                    x,z,blocks,biomes,light,heights,packet,nbt);
        }
    }

    private static void layers(DataOutputStream out, List<NibbleLayer> values) throws IOException {
        out.writeInt(values.size());
        for (var layer : values) {
            out.writeByte(layer == null ? 0 : layer.isEmpty() ? 1 : 2);
            if (layer != null) out.write(layer.toBytes());
        }
    }

    private static Tag canonical(Tag tag) {
        if (tag instanceof CompoundTag c) {
            var sorted = new TreeMap<String,Tag>();
            c.children().forEach((key,value) -> sorted.put(key,canonical(value)));
            return new CompoundTag(sorted);
        }
        if (tag instanceof ListTag list) {
            var rows = new ArrayList<Tag>();
            for (var row : list.elements()) rows.add(canonical(row));
            return new ListTag(list.elementType(),rows);
        }
        return tag;
    }

    private static String digest(Feed feed) throws Exception {
        var hash = MessageDigest.getInstance("SHA-256");
        try (var out = new DataOutputStream(new DigestOutputStream(OutputStream.nullOutputStream(),hash))) {
            feed.write(out);
        }
        return HexFormat.of().formatHex(hash.digest());
    }
}
