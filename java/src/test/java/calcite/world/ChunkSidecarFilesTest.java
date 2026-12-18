package calcite.world;

import calcite.wire.NbtCodec.ByteTag;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.IntTag;
import calcite.wire.NbtCodec.ListTag;
import calcite.wire.NbtCodec.StringTag;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class ChunkSidecarFilesTest {
    private ChunkSidecarFilesTest() {}

    public static void main(String[] args) throws Exception {
        var chunk = new ChunkPos(-31, 64);
        var untouched = new ChunkPos(-28, 64);
        var entity = new CompoundTag(Map.of("id", new StringTag("minecraft:pig"), "CustomOpaqueData", new ByteTag((byte) 1)));
        var record = new PoiChunkData.Record(chunk.x() * 16 + 2, 7, chunk.z() * 16 + 1, "minecraft:home", 1);
        var edited = new PoiChunkData.Record(record.x(), record.y(), record.z(), "minecraft:home", 0);
        var originalPoi = new PoiChunkData.Chunk(-4,24,Map.of(0,new PoiChunkData.Section(true,List.of(record))));
        var updatedPoi = new PoiChunkData.Chunk(-4,24,Map.of(0,new PoiChunkData.Section(true,List.of(edited))));
        Path temp = Files.createTempDirectory("calcite-chunk-sidecars");
        try {
            Path ents = temp.resolve("entities"), points = temp.resolve("poi");
            try (var entities = AnvilRegionFile.open(ents, chunk.regionX(), chunk.regionZ(), false);
                 var poi = AnvilRegionFile.open(points, chunk.regionX(), chunk.regionZ(), false)) {
                var files = new ChunkSidecarFiles(entities, poi);
                check(files.readEntities(chunk).isEmpty() && files.readPoi(chunk,-4,24).isEmpty(), "both sidecars begin absent");
                files.writeEntities(chunk,List.of(entity),9);
                files.writePoi(chunk,originalPoi,10);
            }
            try (var entities = AnvilRegionFile.open(ents, chunk.regionX(), chunk.regionZ(), false);
                 var poi = AnvilRegionFile.open(points, chunk.regionX(), chunk.regionZ(), false)) {
                var files = new ChunkSidecarFiles(entities, poi);
                var decoded = files.readEntities(chunk).orElseThrow();
                check(decoded.entities().equals(List.of(entity)) && decoded.placement() == EntityChunkData.Placement.RIGHT,
                        "on-disk entity with opaque data round trip");
                check(files.readPoi(chunk,-4,24).orElseThrow().chunk().equals(originalPoi), "on-disk POI round trip");
                check(entities.timestamp(chunk)==9 && poi.timestamp(chunk)==10, "independent region headers");
                check(files.readEntities(untouched).isEmpty() && files.readPoi(untouched,-4,24).isEmpty(), "other slots unchanged");
                files.writeEntities(chunk, List.of(), 11);
                files.writePoi(chunk, updatedPoi, 12);
                check(files.readEntities(chunk).orElseThrow().entities().isEmpty(), "explicit empty entity list");
                check(files.readPoi(chunk,-4,24).orElseThrow().chunk().equals(updatedPoi), "replaced POI section");

                var wrong = new PoiChunkData.Chunk(-4,24,Map.of(1,new PoiChunkData.Section(true,List.of(record))));
                refuses(() -> files.writePoi(chunk,wrong,13), "wrong section");
                check(poi.timestamp(chunk)==12, "refused write preserves timestamp");

                var legacy = new HashMap<>(EntityChunkData.writeCurrent(chunk,List.of(entity)).children());
                legacy.put("DataVersion", new IntTag(5023));
                byte[] old = ChunkSidecarNbt.write(new CompoundTag(legacy));
                entities.write(chunk, old, AnvilCompression.STORED, 14);
                refuses(() -> files.readEntities(chunk), "older data cannot be consumed as current");
                refuses(() -> files.writeEntities(chunk,List.of(),15), "older data cannot be overwritten");
                check(Arrays.equals(entities.read(chunk).orElseThrow(),old), "old entity bytes preserved");

                var oldPoi = new HashMap<>(PoiChunkData.writeCurrent(originalPoi).children());
                oldPoi.put("NovelField", new ListTag(0,List.of()));
                byte[] unmodeled = ChunkSidecarNbt.write(new CompoundTag(oldPoi));
                poi.write(chunk, unmodeled, AnvilCompression.STORED, 16);
                refuses(() -> files.writePoi(chunk,updatedPoi,17), "unknown root data cannot be overwritten");
                check(Arrays.equals(poi.read(chunk).orElseThrow(), unmodeled), "opaque POI bytes preserved");
            }
        } finally {
            try (var paths = Files.walk(temp)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
        System.out.println("Entity/POI sidecar files: independent real Anvil reopen, deterministic records and fail-closed replacement");
    }

    private interface IoAction { void apply() throws IOException; }

    private static void refuses(IoAction action, String why) throws IOException {
        try {
            action.apply();
            throw new AssertionError("must refuse " + why);
        } catch (IOException expected) {
            if (expected.getMessage() == null) throw expected;
        }
    }

    private static void check(boolean passes, String description) {
        if (!passes) throw new AssertionError(description);
    }
}
