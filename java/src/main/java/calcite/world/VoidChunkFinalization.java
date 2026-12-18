package calcite.world;

import calcite.wire.NbtCodec.ByteTag;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.ListTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.NbtCodec.Tag;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;

final class VoidChunkFinalization {
    private static final int MIN_Y = -64, SECTIONS = 24;
    private VoidChunkFinalization() {}

    @FunctionalInterface
    interface ParkedChunks { ChunkNbtDocument read(ChunkPos pos) throws IOException; }

    static ChunkNbtDocument finish(ChunkPos center, ParkedChunks parked) throws IOException {
        var chunks = new LinkedHashMap<ChunkPos, WorldChunk>();
        var sources = new LinkedHashMap<ChunkPos, SkyLightSources>();
        var states = LightStates.vanilla26_4_1();
        ChunkNbtDocument document = null;
        for (int x = center.x() - 1; x <= center.x() + 1; x++) {
            for (int z = center.z() - 1; z <= center.z() + 1; z++) {
                var pos = new ChunkPos(x, z);
                var input = parked.read(pos);
                if (center.equals(pos)) document = input;
                var chunk = blocksForLight(input);
                chunks.put(pos, chunk);
                var sky = new SkyLightSources(chunk, states);
                sky.fillFrom();
                sources.put(pos, sky);
            }
        }
        var light = new WorldLighting(MIN_Y, SECTIONS, true, states, chunks::get, sources::get);
        for (var pos : chunks.keySet()) light.initializeChunkSections(pos);
        light.runLightUpdates();
        for (var pos : chunks.keySet()) {
            light.setLightEnabled(pos, false);
            light.retainData(pos, false);
        }
        light.propagateChunk(center);
        light.runLightUpdates();
        if (!light.lightEnabled(center) || light.hasLightWork()) throw new IOException("Void chunk did not finish lighting");
        return fullDocument(java.util.Objects.requireNonNull(document), center, light);
    }

    private static WorldChunk blocksForLight(ChunkNbtDocument input) {
        var registries = VanillaWorldRegistries.v26_4_1();
        var chunk = new WorldChunk(MIN_Y, SECTIONS, ChunkProperties.vanilla26_4_1());
        for (var section : input.sections()) {
            chunk.restoreSection(section.y() << 4,
                    section.palette(RuntimePalette.Kind.BLOCK_STATES, registries.blockStates()).orElseThrow(),
                    section.palette(RuntimePalette.Kind.BIOMES, registries.biomes()).orElseThrow());
        }
        return chunk;
    }

    private static ChunkNbtDocument fullDocument(ChunkNbtDocument input, ChunkPos center, WorldLighting light) {
        var sections = new ArrayList<Tag>();
        int bottom = MIN_Y >> 4;
        for (int y = bottom - 1; y <= bottom + SECTIONS; y++) {
            var at = new LightSectionTopology.Section(center.x(), y, center.z());
            var sky = light.dataForPacket(true, at).filter(layer -> !layer.isEmpty());
            var block = light.dataForPacket(false, at).filter(layer -> !layer.isEmpty());
            var section = input.section(y);
            if (section.isPresent() || sky.isPresent() || block.isPresent())
                sections.add(section.orElseGet(() -> ChunkSectionNbt.create(at.y()))
                        .withLight(true, sky.orElse(null)).withLight(false, block.orElse(null)).tag());
        }

        var heights = new LinkedHashMap<>(((CompoundTag)input.tag().children().get("Heightmaps")).children());
        heights.remove("OCEAN_FLOOR_WG");
        heights.remove("WORLD_SURFACE_WG");
        var fields = new LinkedHashMap<String, Tag>();
        for (var field : input.tag().children().entrySet()) {
            switch (field.getKey()) {
                case "Heightmaps" -> fields.put("Heightmaps", new CompoundTag(heights));
                case "sections" -> {
                    fields.put("sections", new ListTag(10, sections));
                    fields.put("isLightOn", new ByteTag((byte)1));
                }
                case "status" -> fields.put("status", new StringTag("minecraft:full"));
                case "entities" -> {} // only present in this preset's protochunk
                default -> fields.put(field.getKey(), field.getValue());
            }
        }
        return input.withTag(new CompoundTag(fields));
    }
}
