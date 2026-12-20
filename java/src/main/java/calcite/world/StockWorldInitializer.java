package calcite.world;

import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.zip.GZIPOutputStream;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.util.Map.entry;

/** Creates a new stock save. Existing paths are never overwritten. */
public final class StockWorldInitializer {
    private static final String OVERWORLD = "minecraft:overworld";
    private static final String NETHER = "minecraft:the_nether";
    private static final String END = "minecraft:the_end";
    private static final ByteTag OFF = new ByteTag((byte)0);

    private StockWorldInitializer() {}

    public static void createFlat(Path destination, Path assets, long seed) throws IOException {
        create(destination, assets, seed, true, false);
    }

    public static void createNormal(Path destination, Path assets, long seed) throws IOException {
        create(destination, assets, seed, false, false);
    }

    public static void createFlat(Path destination, Path assets, long seed, boolean bonusChest) throws IOException {
        create(destination, assets, seed, true, bonusChest);
    }

    public static void createNormal(Path destination, Path assets, long seed, boolean bonusChest) throws IOException {
        create(destination, assets, seed, false, bonusChest);
    }

    private static void create(Path destination, Path assets, long seed, boolean flatWorld, boolean bonusChest) throws IOException {
        Path target = destination.toAbsolutePath().normalize();
        Path parent = target.getParent();
        if (parent == null || target.getFileName() == null) throw new IOException("invalid world destination");
        for (Path p = parent; p != null; p = p.getParent())
            if (!Files.isDirectory(p, NOFOLLOW_LINKS)) throw new IOException("expected a real directory: " + p);
        if (!Files.notExists(target, NOFOLLOW_LINKS)) throw new IOException("world destination already exists: " + target);

        var surfaces = SurfaceAssets.open(assets.resolve("surface.json.gz"));
        var carvers = CarverAssets.open(assets.resolve("carvers.json.gz"));
        Path facts = assets.resolve("features.gz");
        CompoundTag settings = settings(seed, flatWorld, bonusChest);
        StockWorldGeneration.Structures structures = null;
        if (!flatWorld) {
            var bundle = assets.resolve("server-26.4.1.jar");
            structures = new StockWorldGeneration.Structures(StructureAssets.open(assets.resolve("structures.json.gz"), bundle),
                    JigsawPools.openStock(bundle), StockStructureTemplates.open(bundle));
        }
        var generator = StockWorldGeneration.open(settings, OVERWORLD, surfaces, carvers, facts, structures);
        StockWorldGeneration.open(settings, NETHER, surfaces, carvers, facts, structures);
        StockWorldGeneration.open(settings, END, surfaces, carvers, facts, structures);
        var registry = VanillaWorldRegistries.v26_4_1();
        var ticks = new SavedChunkTicks(new SavedChunkTicks.Names() {
            public String name(int id) {
                String text = registry.commandText(id);
                int bracket = text.indexOf('[');
                return bracket < 0 ? text : text.substring(0, bracket);
            }
            public int id(String name) {
                try { return registry.blockStates().decode(new StringTag(name)); }
                catch (IllegalArgumentException unknown) { return -1; }
            }
        }, new SavedChunkTicks.Names() {
            public String name(int id) {
                return switch (id) {
                    case 1 -> "minecraft:water";
                    case 2 -> "minecraft:lava";
                    default -> throw new IllegalArgumentException("unknown fluid tick");
                };
            }
            public int id(String name) {
                return switch (name) {
                    case "minecraft:water", "minecraft:flowing_water" -> 1;
                    case "minecraft:lava", "minecraft:flowing_lava" -> 2;
                    default -> -1;
                };
            }
        });
        Path stage = Files.createTempDirectory(parent, ".calcite-world-");
        try {
            Path metadata = Files.createDirectories(stage.resolve("data/minecraft"));
            var envelope = compound(entry("DataVersion", new IntTag(MinecraftProtocol.DATA_VERSION)), entry("data", settings));
            try (var out = new GZIPOutputStream(Files.newOutputStream(metadata.resolve("world_gen_settings.dat")))) {
                out.write(NbtCodec.writeNamed(new Named("", envelope)));
            }
            Path region = Files.createDirectories(stage.resolve("dimensions/minecraft/overworld/region"));
            var origin = flatWorld ? new ChunkPos(0, 0) : StockWorldSpawn.origin(OVERWORLD, seed);
            BlockPos spawn = StockWorldSpawn.select(origin, at -> generate(generator, at).get(at).terrain().column());
            int radius = 10;
            int area = calcite.runtime.PlayerPlacement.SPAWN_RADIUS;
            int minX = ((spawn.x() - radius) >> 4) - area, maxX = ((spawn.x() + radius) >> 4) + area;
            int minZ = ((spawn.z() - radius) >> 4) - area, maxZ = ((spawn.z() + radius) >> 4) + area;
            long seconds = java.time.Instant.now().getEpochSecond();
            if (seconds < 0 || seconds > 0xffff_ffffL) throw new IOException("invalid Anvil timestamp");
            for (int x = minX; x <= maxX; x++) for (int z = minZ; z <= maxZ; z++) {
                var at = new ChunkPos(x, z);
                var full = FreshStockLighting.finish(at, generate(generator, at), true, ticks, 0);
                if (!full.entities().isEmpty()) {
                    var entities = Files.createDirectories(region.getParent().resolve("entities"));
                    if (!new ItemEntityAnvil(entities).initializeIfAbsent(at, full.entities(), (int)seconds, () -> {}))
                        throw new IOException("initial entity column already exists");
                }
                if (!full.pois().isEmpty()) {
                    var poi = Files.createDirectories(region.getParent().resolve("poi"));
                    if (!new GeneratedPoiAnvil(poi).initializeIfAbsent(at, -4, 24, full.pois(), (int)seconds, () -> {}))
                        throw new IOException("initial POI column already exists");
                }
                try (var file = AnvilRegionFile.open(region, at.regionX(), at.regionZ(), true)) {
                    if (!file.diagnostics().isEmpty() || file.hasChunk(at)) throw new IOException("initial chunk already exists");
                    full.document().writeTo(file, AnvilCompression.DEFLATE, (int)seconds);
                }
            }
            var level = new LevelData(target.getFileName().toString(), 0, new LevelData.Difficulty("normal", false, false),
                    false, 0, new LevelData.Spawn(OVERWORLD, spawn, 0, 0), !bonusChest, List.of(), false, List.of(), List.of(),
                    Optional.empty(), Optional.of(new LevelData.DataPacks(List.of("vanilla"), List.of())), LevelData.VANILLA_FEATURES);
            LevelDatFile.saveCurrent(stage, level, System.currentTimeMillis());
            if (bonusChest) {
                // Finish the same exclusive startup used when reopening an uninitialized save.
                // The staged directory is still private and is published only after this succeeds.
                try (var world = SavedWorldStart.openForStockStartup(stage, null, null, 0)) {
                    world.initializeStockSpawn(surfaces, carvers, facts, structures, ticks);
                }
                // The previous level was a private, uninitialized staging image.
                Files.deleteIfExists(stage.resolve("level.dat_old"));
            }
            // No replacement is requested. A competing creator must retain its own world.
            Files.move(stage, target);
        } finally {
            if (Files.exists(stage, NOFOLLOW_LINKS)) {
                try (var paths = Files.walk(stage)) {
                    for (var path : paths.sorted(java.util.Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
                }
            }
        }
    }

    private static Map<ChunkPos, FreshStockDecoration.Column> generate(StockWorldGeneration generator, ChunkPos at) throws IOException {
        var cohort = generator.begin(at);
        while (cohort.advance()) {}
        return cohort.take().orElseThrow(() -> new IOException("flat generation did not complete"));
    }

    private static CompoundTag settings(long seed, boolean flatWorld, boolean bonusChest) {
        var layers = new ArrayList<Tag>();
        layers.add(layer(1, "minecraft:bedrock"));
        layers.add(layer(2, "minecraft:dirt"));
        layers.add(layer(1, "minecraft:grass_block"));
        var flat = compound(entry("type", name("minecraft:flat")), entry("settings", compound(
                entry("layers", new ListTag(10, layers)), entry("biome", name("minecraft:plains")),
                entry("features", OFF), entry("lakes", OFF))));
        var nether = noise("minecraft:nether", compound(entry("type", name("minecraft:multi_noise")),
                entry("preset", name("minecraft:nether"))));
        var end = noise("minecraft:end", compound(entry("type", name(END))));
        var normal = noise(OVERWORLD, compound(entry("type", name("minecraft:multi_noise")), entry("preset", name(OVERWORLD))));
        var dimensions = compound(entry(OVERWORLD, stem(OVERWORLD, flatWorld ? flat : normal)), entry(NETHER, stem(NETHER, nether)), entry(END, stem(END, end)));
        return compound(entry("seed", new LongTag(seed)), entry("generate_structures", new ByteTag((byte)(flatWorld ? 0 : 1))),
                entry("bonus_chest", new ByteTag((byte)(bonusChest ? 1 : 0))), entry("dimensions", dimensions));
    }

    private static CompoundTag layer(int height, String block) {
        return compound(entry("height", new IntTag(height)), entry("block", name(block)));
    }
    private static CompoundTag stem(String type, CompoundTag generator) {
        return compound(entry("type", name(type)), entry("generator", generator));
    }
    private static CompoundTag noise(String settings, CompoundTag source) {
        return compound(entry("type", name("minecraft:noise")), entry("settings", name(settings)), entry("biome_source", source));
    }
    private static StringTag name(String value) { return new StringTag(value); }
    @SafeVarargs private static CompoundTag compound(Map.Entry<String, Tag>... entries) {
        var fields = new HashMap<String, Tag>();
        for (var field : entries) fields.put(field.getKey(), field.getValue());
        return new CompoundTag(fields);
    }
}
