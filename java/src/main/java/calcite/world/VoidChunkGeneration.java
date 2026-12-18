package calcite.world;

import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.ListTag;
import calcite.wire.NbtCodec.LongArrayTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.NbtCodec.Tag;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static calcite.world.WorldChunk.Heightmap.*;

/** Fresh stock flat Void chunks at the unlit, parked features stage. */
public final class VoidChunkGeneration {
    private static final String VOID = "minecraft:the_void";
    private static final NoiseTerrain.Level LEVEL = new NoiseTerrain.Level(-64, 384);
    private static final int SECTIONS = LEVEL.height() >> 4;
    private static final int LIMIT = 30_000_000 >> 4;
    private static final List<WorldChunk.Heightmap> HEIGHTMAPS = List.of(OCEAN_FLOOR, MOTION_BLOCKING_NO_LEAVES,
            MOTION_BLOCKING, WORLD_SURFACE, OCEAN_FLOOR_WG, WORLD_SURFACE_WG);
    private final FeatureFacts facts;
    private final SurfaceAssets surface;
    private final long seed;

    public static VoidChunkGeneration open(Path featureFacts, SurfaceAssets surface, long seed) throws IOException {
        return new VoidChunkGeneration(FeatureFacts.open(featureFacts), java.util.Objects.requireNonNull(surface), seed);
    }

    private VoidChunkGeneration(FeatureFacts facts, SurfaceAssets surface, long seed) {
        this.facts = facts;
        this.surface = surface;
        this.seed = seed;
    }

    /** Write the stock Void generator sidecar before creating level.dat, in a caller-owned world folder. */
    public void writeNewWorldSettings(Path world) throws IOException {
        VoidWorldSettings.writeNew(world, seed);
    }

    /** Append one fresh chunk to a region whose writable handle the caller owns exclusively. */
    public void saveNew(ChunkPos pos, AnvilRegionFile region, int timestamp) throws IOException {
        requireEmptySlot(pos, region);
        park(pos).writeTo(region, AnvilCompression.DEFLATE, timestamp);
    }

    /**
     * Read a fresh parked 3×3 neighborhood and save its lit center into a new slot.
     * The caller owns the parked region directory and the output handle for the entire operation.
     */
    public void finishParked(ChunkPos center, Path parkedRegions, AnvilRegionFile output, int timestamp) throws IOException {
        requireBounds(center, 1);
        requireEmptySlot(center, output);
        var finished = VoidChunkFinalization.finish(center, pos -> readParked(parkedRegions, pos));
        finished.writeTo(output, AnvilCompression.DEFLATE, timestamp);
    }

    private static void requireEmptySlot(ChunkPos pos, AnvilRegionFile region) throws IOException {
        if (!region.diagnostics().isEmpty()) throw new IOException("cannot generate into a damaged region");
        if (region.hasChunk(pos)) throw new IOException("chunk already exists: " + pos);
    }

    private ChunkNbtDocument readParked(Path directory, ChunkPos pos) throws IOException {
        try (var region = AnvilRegionFile.openReadOnly(directory, pos.regionX(), pos.regionZ())) {
            if (!region.diagnostics().isEmpty()) throw new IOException("damaged parked region for " + pos);
            var original = region.read(pos).orElseThrow(() -> new IOException("missing parked chunk: " + pos));
            if (!Arrays.equals(original, park(pos).bytes()))
                throw new IOException("not a fresh parked Void chunk: " + pos);
            return ChunkNbtDocument.read(original);
        }
    }

    private static void requireBounds(ChunkPos pos, int margin) {
        if (pos.x() < -LIMIT + margin || pos.x() >= LIMIT - margin
                || pos.z() < -LIMIT + margin || pos.z() >= LIMIT - margin)
            throw new IllegalArgumentException("chunk neighborhood outside world bounds");
    }

    private ChunkNbtDocument park(ChunkPos pos) {
        requireBounds(pos, 0);
        var source = ClimateBiomeSource.read(Map.of("type", "minecraft:fixed", "biome", VOID));
        var router = new ClimateRouter("minecraft:overworld", seed);
        var bounds = new CarverProviders.Bounds(0, 384, -63);
        var terrain = new FlatTerrain(LEVEL.minY(), LEVEL.height(), new int[]{FeatureRegion.AIR},
                state -> ChunkProperties.vanilla26_4_1().height(state, MOTION_BLOCKING.mask()),
                state -> ChunkProperties.vanilla26_4_1().height(state, OCEAN_FLOOR_WG.mask()));
        var empty = flatChunk(terrain);
        var chunks = new ArrayList<FeatureRegion.Chunk>(9);
        for (int i = 0; i < 9; i++) chunks.add(new FeatureRegion.Chunk(empty));
        var region = new FeatureRegion(pos.x(), pos.z(), facts, chunks, seed, source.resolver(router),
                surface, bounds.sea(), bounds.height());

        // the sole Void feature writes only the center chunk, so neighboring ranks cannot affect it.
        new StockDecorator(facts, source, router, bounds).decorate(region, pos.x(), pos.z(), seed);
        return parkedDocument(pos, chunks.get(4));
    }

    private static NoiseTerrain.Chunk flatChunk(FlatTerrain terrain) {
        int[] states = new int[LEVEL.height() * 256];
        for (int y = 0; y < LEVEL.height(); y++)
            Arrays.fill(states, y << 8, (y + 1) << 8, terrain.state(0, y + LEVEL.minY(), 0));
        int[] floor = new int[256], surface = new int[256];
        Arrays.fill(floor, terrain.oceanFloor());
        Arrays.fill(surface, terrain.worldSurface());
        return new NoiseTerrain.Chunk(LEVEL, states, floor, surface, Collections.nCopies(SECTIONS, List.of()));
    }

    private static ChunkNbtDocument parkedDocument(ChunkPos pos, FeatureRegion.Chunk chunk) {
        var registry = VanillaWorldRegistries.v26_4_1();
        int biomeId = registry.biomes().decode(new StringTag(VOID));
        var biome = new RuntimePalette(RuntimePalette.Kind.BIOMES, registry.biomes().size(), biomeId);
        var sections = new ArrayList<Tag>(SECTIONS);
        var minSection = LEVEL.minY() >> 4;
        for (int s = 0; s < SECTIONS; s++) {
            var blocks = new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES, registry.blockStates().size(), FeatureRegion.AIR);
            for (int i = 0; i < 4096; i++) blocks.set(i, chunk.blocks[(s << 12) | i]);
            sections.add(ChunkSectionNbt.create(minSection + s)
                    .withPalette(RuntimePalette.Kind.BLOCK_STATES, registry.blockStates(), blocks)
                    .withPalette(RuntimePalette.Kind.BIOMES, registry.biomes(), biome).tag());
        }
        var heights = new LinkedHashMap<String, Tag>();
        int bits = Integer.SIZE - Integer.numberOfLeadingZeros(LEVEL.height());
        for (var kind : HEIGHTMAPS) {
            var storage = new BitStorage(bits, 256);
            for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++)
                storage.set((z << 4) | x, chunk.height(kind, x, z) - LEVEL.minY());
            heights.put(kind.name(), new LongArrayTag(storage.words()));
        }
        var emptyCompound = new CompoundTag(Map.of());
        var structures = new LinkedHashMap<String, Tag>();
        structures.put("References", emptyCompound);
        structures.put("starts", emptyCompound);
        var emptyList = new ListTag(0, List.of());
        var document = ChunkNbtDocument.createFull(pos, minSection);
        var fields = new LinkedHashMap<String, Tag>();
        for (var field : document.tag().children().entrySet()) {
            switch (field.getKey()) {
                case "structures" -> fields.put("structures", new CompoundTag(structures));
                case "Heightmaps" -> fields.put("Heightmaps", new CompoundTag(heights));
                case "sections" -> {
                    fields.put("sections", new ListTag(10, sections));
                    fields.put("entities", emptyList);
                }
                case "PostProcessing" -> fields.put("PostProcessing", new ListTag(9, Collections.nCopies(SECTIONS, emptyList)));
                case "status" -> fields.put("status", new StringTag("minecraft:features"));
                default -> fields.put(field.getKey(), field.getValue());
            }
        }
        return document.withTag(new CompoundTag(fields));
    }
}
