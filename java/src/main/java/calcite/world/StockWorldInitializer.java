package calcite.world;

import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.util.Map.entry;

/** Creates a new stock save. An exact settings-only interrupted first start is not a saved world. */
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

    // Keep the first-world catalogs independent of the live factory's mutable
    // decode caches, but read them from the same authenticated boot archive.
    public static void createNormal(Path destination,Path assets,long seed,boolean bonusChest,
                                    VerifiedVanillaBundle bundle)throws IOException{
        create(destination,assets,seed,false,bonusChest,java.util.Objects.requireNonNull(bundle));
    }

    private static void create(Path destination, Path assets, long seed, boolean flatWorld, boolean bonusChest) throws IOException {
        create(destination,assets,seed,flatWorld,bonusChest,null);
    }

    private static void create(Path destination,Path assets,long seed,boolean flatWorld,boolean bonusChest,
                               VerifiedVanillaBundle bundle)throws IOException{
        create(destination, assets, seed, flatWorld, bonusChest, bundle, settings(seed,flatWorld,bonusChest));
    }

    public static void createFromProperties(Path destination,Path assets,calcite.config.OrderedProperties properties,
            boolean bonusChest,VerifiedVanillaBundle bundle)throws IOException{
        var spec=StockCreationProperties.decode(properties,bonusChest,assets,bundle);
        create(destination,assets,spec.seed(),spec.flat(),bonusChest,bundle,spec.settings());
    }

    private static void create(Path destination,Path assets,long seed,boolean flatWorld,boolean bonusChest,
                               VerifiedVanillaBundle bundle,CompoundTag settings)throws IOException{
        Path target = destination.toAbsolutePath().normalize();
        Path parent = target.getParent();
        if (parent == null || target.getFileName() == null) throw new IOException("invalid world destination");
        for (Path p = parent; p != null; p = p.getParent())
            if (!Files.isDirectory(p, NOFOLLOW_LINKS)) throw new IOException("expected a real directory: " + p);
        var interrupted = Files.notExists(target, NOFOLLOW_LINKS) ? null : interruptedSettings(target);

        var surfaces = SurfaceAssets.open(assets.resolve("surface.json.gz"));
        var carvers = CarverAssets.open(assets.resolve("carvers.json.gz"));
        Path facts = assets.resolve("features.gz");
        StockWorldGeneration.Structures structures = null;
        if (((ByteTag)settings.children().get("generate_structures")).value()!=0) {
            if(bundle==null)bundle=VerifiedVanillaBundle.open(assets.resolve("server-26.4.1.jar"));
            structures = new StockWorldGeneration.Structures(StructureAssets.open(assets.resolve("structures.json.gz"), bundle),
                    JigsawPools.openStock(bundle), StockStructureTemplates.open(bundle));
        }
        var generator = StockWorldGeneration.open(settings, OVERWORLD, surfaces, carvers, facts, structures);
        StockWorldGeneration.open(settings, NETHER, surfaces, carvers, facts, structures);
        StockWorldGeneration.open(settings, END, surfaces, carvers, facts, structures);
        if (interrupted != null) {
            // D2685: no primary or backup means this is a new world. The
            // existing production startup will finish spawn initialization
            // after the level marker, not before the durable settings write.
            var level = initialLevel(target, new BlockPos(0, 0, 0), false);
            SavedWorldStart.completeStockSettingsOnly(target, interrupted, settings, level);
            return;
        }
        var ticks = SavedChunkTicks.stockOwner();
        Path stage = Files.createTempDirectory(parent, ".calcite-world-");
        try {
            // CAL-3119: finish and fence the actual generator settings before
            // writing level.dat, even while the new world is still private.
            Path settingsFile = stage.resolve("data/minecraft/world_gen_settings.dat");
            WorldTimeFiles.writeSavedData(WorldTimeFiles.Image.capture(settingsFile), settings, ignored -> {});
            Path region = Files.createDirectories(stage.resolve("dimensions/minecraft/overworld/region"));
            var origin = flatWorld ? new ChunkPos(0, 0) : StockWorldSpawn.origin(OVERWORLD, seed);
            BlockPos spawn = generator.initialSpawn(origin, at -> generate(generator, at).get(at).terrain().column());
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
            var level = initialLevel(target, spawn, !bonusChest);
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
            // The published directory is complete. A refused parent fence is
            // reported without replacing or removing the already visible world.
            RescueFilesystem.syncDirectory(parent);
        } finally {
            if (Files.exists(stage, NOFOLLOW_LINKS)) {
                try (var paths = Files.walk(stage)) {
                    for (var path : paths.sorted(java.util.Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
                }
            }
        }
    }

    private static LevelData initialLevel(Path target, BlockPos spawn, boolean initialized) {
        return new LevelData(target.getFileName().toString(), 0, new LevelData.Difficulty("normal", false, false),
                false, 0, new LevelData.Spawn(OVERWORLD, spawn, 0, 0), initialized, List.of(), false, List.of(), List.of(),
                Optional.empty(), Optional.of(new LevelData.DataPacks(List.of("vanilla"), List.of())), LevelData.VANILLA_FEATURES);
    }

    /** Only the stock initial cut, never any level.dat[_old], terrain, player,
     * provider, recovery or arbitrary other save. Check again under the lease
     * and immediately before publishing the new level marker. */
    static WorldTimeFiles.Image interruptedSettings(Path target) throws IOException {
        onlyChildren(target, Set.of("data"), Set.of("session.lock"));
        Path lock = target.resolve("session.lock");
        if (!Files.notExists(lock, NOFOLLOW_LINKS) && !Files.isRegularFile(lock, NOFOLLOW_LINKS))
            throw existing(target);
        Path data = target.resolve("data"), minecraft = data.resolve("minecraft");
        onlyChildren(data, Set.of("minecraft"), Set.of());
        onlyChildren(minecraft, Set.of("world_gen_settings.dat"), Set.of());
        Path path = minecraft.resolve("world_gen_settings.dat");
        if (!Files.isRegularFile(path, NOFOLLOW_LINKS))
            throw new IOException("Could not save data to world_gen_settings.dat: not a regular file");
        try {
            if (!Integer.valueOf(1).equals(Files.getAttribute(path,"unix:nlink",NOFOLLOW_LINKS)))
                throw existing(target);
        } catch (UnsupportedOperationException | IllegalArgumentException unsupported) {
            // Atomic replacement, not writing through an old link, on Windows.
        }
        var image = WorldTimeFiles.Image.capture(path);
        var doc = WorldTimeFiles.document(image);
        if (!doc.name().isEmpty() || !(doc.tag() instanceof CompoundTag envelope)
                || !envelope.children().keySet().equals(Set.of("DataVersion","data"))
                || !new IntTag(calcite.wire.MinecraftProtocol.DATA_VERSION).equals(envelope.children().get("DataVersion"))
                || !(envelope.children().get("data") instanceof CompoundTag prior) || !stockInitialData(prior))
            throw existing(target);
        return image;
    }

    private static IOException existing(Path target) {
        return new IOException("world destination already exists: " + target);
    }

    private static void onlyChildren(Path dir, Set<String> required, Set<String> optional) throws IOException {
        if (!Files.isDirectory(dir, NOFOLLOW_LINKS)) throw existing(dir);
        var remaining = new java.util.HashSet<>(required);
        try (var entries = Files.newDirectoryStream(dir)) {
            for (var entry : entries) {
                String name=entry.getFileName().toString();
                if (!remaining.remove(name) && !optional.contains(name)) throw existing(dir);
            }
        }
        if (!remaining.isEmpty()) throw existing(dir);
    }

    private static boolean stockInitialData(CompoundTag prior) {
        var fields=prior.children();
        if (!fields.keySet().equals(Set.of("seed","generate_structures","bonus_chest","dimensions"))
                || !(fields.get("seed") instanceof LongTag seed)
                || !(fields.get("generate_structures") instanceof ByteTag structures) || structures.value()<0 || structures.value()>1
                || !(fields.get("bonus_chest") instanceof ByteTag bonus) || bonus.value()<0 || bonus.value()>1
                || !(fields.get("dimensions") instanceof CompoundTag dims)) return false;
        var expected=(CompoundTag)settings(seed.value(),true,bonus.value()!=0).children().get("dimensions");
        var actual=dims.children();
        if (!actual.keySet().equals(expected.children().keySet())
                || !expected.children().get(NETHER).equals(actual.get(NETHER))
                || !expected.children().get(END).equals(actual.get(END))) return false;
        var normal=(CompoundTag)settings(seed.value(),false,bonus.value()!=0).children().get("dimensions");
        if (normal.children().get(OVERWORLD).equals(actual.get(OVERWORLD))) return true;
        if (!(actual.get(OVERWORLD) instanceof CompoundTag stem)
                || !stem.children().keySet().equals(Set.of("type","generator"))
                || !name(OVERWORLD).equals(stem.children().get("type"))
                || !(stem.children().get("generator") instanceof CompoundTag gen)
                || !gen.children().keySet().equals(Set.of("type","settings"))
                || !name("minecraft:flat").equals(gen.children().get("type"))) return false;
        try { FlatWorldSettings.readSaved(gen.children().get("settings")); return true; }
        catch (IllegalArgumentException | NullPointerException invalid) { return false; }
    }

    private static Map<ChunkPos, FreshStockDecoration.Column> generate(StockWorldGeneration generator, ChunkPos at) throws IOException {
        var cohort = generator.begin(at);
        while (cohort.advance()) {}
        return cohort.take().orElseThrow(() -> new IOException("flat generation did not complete"));
    }

    static CompoundTag settings(long seed, boolean flatWorld, boolean bonusChest) {
        return settings(seed,flatWorld,bonusChest,!flatWorld,null);
    }

    static CompoundTag settings(long seed,boolean flatWorld,boolean bonusChest,boolean structures,CompoundTag customFlat){
        var layers = new ArrayList<Tag>();
        layers.add(layer(1, "minecraft:bedrock"));
        layers.add(layer(2, "minecraft:dirt"));
        layers.add(layer(1, "minecraft:grass_block"));
        var flat = compound(entry("type", name("minecraft:flat")), entry("settings", customFlat!=null?customFlat:compound(
                entry("layers", new ListTag(10, layers)), entry("biome", name("minecraft:plains")),
                entry("features", OFF), entry("lakes", OFF))));
        var nether = noise("minecraft:nether", compound(entry("type", name("minecraft:multi_noise")),
                entry("preset", name("minecraft:nether"))));
        var end = noise("minecraft:end", compound(entry("type", name(END))));
        var normal = noise(OVERWORLD, compound(entry("type", name("minecraft:multi_noise")), entry("preset", name(OVERWORLD))));
        var dimensions = compound(entry(OVERWORLD, stem(OVERWORLD, flatWorld ? flat : normal)), entry(NETHER, stem(NETHER, nether)), entry(END, stem(END, end)));
        return compound(entry("seed", new LongTag(seed)), entry("generate_structures", new ByteTag((byte)(structures ? 1 : 0))),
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
