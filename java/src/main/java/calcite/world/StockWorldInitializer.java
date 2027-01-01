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
    static final Set<String> STOCK_PRESETS=Set.of("minecraft:normal","minecraft:flat","minecraft:large_biomes",
            "minecraft:amplified","minecraft:single_biome_surface","minecraft:debug_all_block_states","minecraft:flat_all_dimensions");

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
        createFromProperties(destination,assets,properties,bonusChest,bundle,(attempt,stage,raw)->{});
    }
    static void createFromProperties(Path destination,Path assets,calcite.config.OrderedProperties properties,
            boolean bonusChest,VerifiedVanillaBundle bundle,WorldTimeFiles.InitialStockWitness witness)throws IOException{
        var spec=StockCreationProperties.decode(properties,bonusChest,assets,bundle);
        // A real server startup commits settings and level metadata before
        // binding; spawn preparation belongs to the subsequent exclusive live
        // owner, for normal and flat just as for the remaining stock presets.
        create(destination,assets,spec.seed(),spec.flat(),bonusChest,bundle,spec.settings(),true,witness);
    }

    private static void create(Path destination,Path assets,long seed,boolean flatWorld,boolean bonusChest,
                               VerifiedVanillaBundle bundle,CompoundTag settings)throws IOException{
        create(destination,assets,seed,flatWorld,bonusChest,bundle,settings,false);
    }

    private static void create(Path destination,Path assets,long seed,boolean flatWorld,boolean bonusChest,
                               VerifiedVanillaBundle bundle,CompoundTag settings,boolean metadataOnly)throws IOException{
        create(destination,assets,seed,flatWorld,bonusChest,bundle,settings,metadataOnly,(attempt,stage,raw)->{});
    }
    private static void create(Path destination,Path assets,long seed,boolean flatWorld,boolean bonusChest,
                               VerifiedVanillaBundle bundle,CompoundTag settings,boolean metadataOnly,WorldTimeFiles.InitialStockWitness witness)throws IOException{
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
        if(metadataOnly&&interrupted==null){
            // All seven native stock presets retain their exact
            // dimensions as a durable first metadata pair before any terrain
            // or listener. The ordinary stock startup subsequently initializes
            // their actual selected generator; never approximate debug or
            // fixed/multiple-dimension presets with normal Overworld generation.
            Files.createDirectory(target);RescueFilesystem.syncDirectory(parent);
            interrupted=interruptedSettings(target);
        }
        if (interrupted != null) {
            // D2685: no primary or backup means this is a new world. The
            // existing production startup will finish spawn initialization
            // after the level marker, not before the durable settings write.
            var level = initialLevel(target, new BlockPos(0, 0, 0), false);
            SavedWorldStart.completeStockSettingsOnly(target, interrupted, settings, level,witness);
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
            var origin = generator.initialOrigin();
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
        onlyChildren(target,Set.of(),Set.of("data","session.lock"));
        return pristineSettingsImage(target);
    }

    /** Exact metadata-only *current* first creation, before the actual
     * spawn initializer or any player/terrain/saved bank. This is not a
     * rule for old initialized worlds with an absent random_sequences.dat,
     * nor the previous-only or damaged-level recovery route. */
    static WorldTimeFiles.Image pristineCurrentSequenceSettings(Path target)throws IOException{
        onlyChildren(target,Set.of("level.dat","data","session.lock"),Set.of("plugin-data"));
        Path pluginData=target.resolve("plugin-data");
        if(Files.exists(pluginData,NOFOLLOW_LINKS))onlyChildren(pluginData,Set.of(),Set.of());
        var primary=WorldTimeFiles.Image.capture(target.resolve("level.dat"));
        if(primary.bytes()==null||StockPoiPeriodicCut.Identity.capture(primary.path(),false)==null)
            throw new IOException("fresh stock sequence requires a unique current first level");
        var doc=WorldTimeFiles.document(primary);
        if(!doc.name().isEmpty()||!(doc.tag() instanceof CompoundTag outer)||!outer.children().keySet().equals(Set.of("Data"))||
                !(outer.children().get("Data") instanceof CompoundTag data)||!(data.children().get("LastPlayed") instanceof LongTag time)||
                time.value()<0||!initialLevel(target,new BlockPos(0,0,0),false).write(time.value()).equals(data))
            throw new IOException("fresh stock sequence requires the pristine uninitialized current level");
        var settings=pristineSettingsImage(target);
        if(settings.bytes()==null)throw new IOException("fresh stock sequence requires the exact persisted generation seed");
        primary.verify();settings.verify();
        return settings;
    }

    /** D2685 / CAL-3121: the previous level is the exact metadata-only
     * first creation, not an initialized or earlier played world. Its
     * primary is absent or the already captured, structurally damaged image.
     * Preserve its generator rather than reapply server.properties.
     * The empty plugin-data folder is created by the ordinary CLI before its
     * failed bind; no plugin state, terrain, player or other data is admitted. */
    static WorldTimeFiles.Image pristinePreviousSettings(Path target,Named backup,WorldTimeFiles.Image primary)throws IOException{
        if(!primary.path().equals(target.resolve("level.dat")))
            throw new IOException("wrong primary first-level source");
        primary.verify();
        boolean damaged=primary.bytes()!=null;
        if(damaged&&!LevelDatFile.definitelyDamaged(primary.bytes()))
            throw new IOException("uninitialized backup requires an absent or structurally damaged primary");
        var names=new java.util.HashSet<>(Set.of("level.dat_old","data","session.lock"));
        if(damaged)names.add("level.dat");
        onlyChildren(target,names,Set.of("plugin-data"));
        Path pluginData=target.resolve("plugin-data");
        if(!Files.notExists(pluginData,NOFOLLOW_LINKS))onlyChildren(pluginData,Set.of(),Set.of());
        if(!backup.name().isEmpty()||!(backup.tag() instanceof CompoundTag root)
                ||!root.children().keySet().equals(Set.of("Data"))
                ||!(root.children().get("Data") instanceof CompoundTag data)
                ||!(data.children().get("LastPlayed") instanceof LongTag time)||time.value()<0
                ||!initialLevel(target,new BlockPos(0,0,0),false).write(time.value()).equals(data))
            throw new IOException("previous-only uninitialized metadata is not the pristine stock first level");
        var settings=pristineSettingsImage(target);
        if(settings.bytes()==null)throw new IOException("Unable to read or access the world gen settings file! Refusing to replace the saved world's generator.");
        return settings;
    }

    private static WorldTimeFiles.Image pristineSettingsImage(Path target)throws IOException{
        Path lock=target.resolve("session.lock");
        if(!Files.notExists(lock,NOFOLLOW_LINKS)&&!Files.isRegularFile(lock,NOFOLLOW_LINKS))
            throw existing(target);
        Path data=target.resolve("data"),minecraft=data.resolve("minecraft"),path=minecraft.resolve("world_gen_settings.dat");
        // First writer can have stopped before creating any of these three
        // names. Admit only the exact empty-prefix shape, never arbitrary
        // contents or a path through an existing symlink.
        if(!Files.notExists(data,NOFOLLOW_LINKS))onlyChildren(data,Set.of(),Set.of("minecraft"));
        if(!Files.notExists(minecraft,NOFOLLOW_LINKS))onlyChildren(minecraft,Set.of(),Set.of("world_gen_settings.dat"));
        if(Files.notExists(path,NOFOLLOW_LINKS))return WorldTimeFiles.Image.capture(path);
        if(!Files.isRegularFile(path,NOFOLLOW_LINKS))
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

    static boolean stockInitialData(CompoundTag prior) {
        var fields=prior.children();
        if (!fields.keySet().equals(Set.of("seed","generate_structures","bonus_chest","dimensions"))
                || !(fields.get("seed") instanceof LongTag seed)
                || !(fields.get("generate_structures") instanceof ByteTag structures) || structures.value()<0 || structures.value()>1
                || !(fields.get("bonus_chest") instanceof ByteTag bonus) || bonus.value()<0 || bonus.value()>1
                || !(fields.get("dimensions") instanceof CompoundTag dims)) return false;
        var actual=dims.children();
        for(String preset:STOCK_PRESETS){
            var canonical=(CompoundTag)presetSettings(seed.value(),preset,bonus.value()!=0,structures.value()!=0,null).children().get("dimensions");
            if(canonical.children().equals(actual))return true;
        }
        var expected=(CompoundTag)settings(seed.value(),true,bonus.value()!=0).children().get("dimensions");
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

    /** Native WorldGenSettings.new_world seven stock preset bodies, not
     * inferred from the server's previously saved dimensions. */
    static CompoundTag presetSettings(long seed,String preset,boolean bonus,boolean structures,CompoundTag customFlat){
        if(!STOCK_PRESETS.contains(preset))throw new IllegalArgumentException("unsupported stock preset");
        var base=settings(seed,preset.equals("minecraft:flat"),bonus,structures,customFlat);
        if(preset.equals("minecraft:normal")||preset.equals("minecraft:flat"))return base;
        var fields=new HashMap<>(base.children());
        var dims=new HashMap<>(((CompoundTag)fields.get("dimensions")).children());
        CompoundTag over=switch(preset){
            case "minecraft:large_biomes","minecraft:amplified" -> noise(preset,compound(entry("type",name("minecraft:multi_noise")),entry("preset",name(OVERWORLD))));
            case "minecraft:single_biome_surface" -> noise(OVERWORLD,compound(entry("type",name("minecraft:fixed")),entry("biome",name("minecraft:plains"))));
            case "minecraft:debug_all_block_states" -> compound(entry("type",name("minecraft:debug")));
            case "minecraft:flat_all_dimensions" -> flatOf("minecraft:desert",67,"minecraft:sandstone");
            default -> throw new AssertionError(preset);
        };
        dims.put(OVERWORLD,stem(OVERWORLD,over));
        if(preset.equals("minecraft:flat_all_dimensions")){
            dims.put(NETHER,stem(NETHER,flatOf("minecraft:basalt_deltas",3,"minecraft:basalt")));
            dims.put(END,stem(END,flatOf("minecraft:the_end",3,"minecraft:end_stone")));
        }
        fields.put("dimensions",new CompoundTag(dims));return new CompoundTag(fields);
    }

    private static CompoundTag flatOf(String biome,int height,String block){
        return compound(entry("type",name("minecraft:flat")),entry("settings",compound(
                entry("layers",new ListTag(10,List.of(layer(1,"minecraft:bedrock"),layer(height,block)))),
                entry("biome",name(biome)),entry("lakes",OFF),entry("features",OFF))));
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
