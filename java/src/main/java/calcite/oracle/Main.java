package calcite.oracle;

import calcite.command.CommandParser;
import calcite.game.DistanceOracle;
import calcite.pack.DirectoryPackProbe;

import calcite.runtime.TicketsOracle;
import calcite.wire.RegistrySnapshotOracle;
import calcite.runtime.TicksOracle;
import calcite.world.BiomesOracle;
import calcite.world.DensityArithmeticSlice;
import calcite.world.DensityBlendedSlice;
import calcite.world.DensityExtendedSlice;
import calcite.world.DensityNoiseSlice;
import calcite.world.DensityPowerSlice;
import calcite.world.DensityRoundingSlice;
import calcite.world.DensitySelectorSlice;
import calcite.world.DensityUnarySlice;
import calcite.world.BlockStateOracle;
import calcite.world.BlockEntitySaveOracle;
import calcite.world.ChunkNbtOracle;
import calcite.world.CarverAssets;
import calcite.world.CarversOracle;
import calcite.world.EnvironmentOracle;
import calcite.world.BundledJsonTree;
import calcite.world.ChunkOracle;
import calcite.world.EntityPoiOracle;
import calcite.world.LevelDataOracle;
import calcite.world.LevelsOracle;
import calcite.world.ItemsStockOracle;
import calcite.world.LightOracle;
import calcite.world.NbtOracle;
import calcite.world.NoiseOracle;
import calcite.world.PaletteOracle;
import calcite.world.PlacedFeatureSlice;
import calcite.world.RngOracle;
import calcite.world.RegionOracle;
import calcite.world.SpawnOracle;
import calcite.world.TerrainOracle;
import calcite.world.SurfaceOracle;
import calcite.world.SurfaceAssets;
import calcite.world.StructureAssets;
import calcite.world.StructurePlacementOracle;
import calcite.world.JigsawPools;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Upstream rig v1's binary-framed stdin/stdout contract. */
public final class Main {
    private static final boolean PROFILE_FEATURES = Boolean.getBoolean("calcite.profile.features");
    private static final class FeatureProfile {
        static final com.sun.management.ThreadMXBean THREADS =
                (com.sun.management.ThreadMXBean)java.lang.management.ManagementFactory.getThreadMXBean();
        static {
            THREADS.setThreadAllocatedMemoryEnabled(true);
            THREADS.setThreadCpuTimeEnabled(true);
        }
    }
    private static final int HEADER_LIMIT = 64 << 20;
    private static final int BLOB_TOTAL_LIMIT = 128 << 20;
    private static final Map<String, Integer> PROBES = Map.ofEntries(
            Map.entry("ping", 1), Map.entry("math", 2), Map.entry("strictmath", 2), Map.entry("mth", 2),
            Map.entry("rng", 1), Map.entry("ticks", 1), Map.entry("tickets", 1), Map.entry("palette", 1),
            Map.entry("collections", 1), Map.entry("allow_list", 1), Map.entry("levels", 1), Map.entry("distance", 1), Map.entry("block_state", 1), Map.entry("noise", 1), Map.entry("chunk", 1), Map.entry("chunk_nbt", 1), Map.entry("terrain", 1), Map.entry("biomes", 1), Map.entry("nbt", 1), Map.entry("light", 1), Map.entry("level_data", 1), Map.entry("spawn", 1), Map.entry("stats", 1), Map.entry("region", 1), Map.entry("entities_poi", 1));
    private record Structures(StructureAssets definitions,JigsawPools pools) {}
    private Main() {}

    public static void main(String[] args) throws IOException {
        boolean intrinsic = false;
        boolean stockItems = false;
        boolean commandParse = false;
        boolean blockEntity = false;
        boolean worldFolder = false;
        boolean literalText = false;
        boolean calxText = false;
        boolean directDensity = false;
        boolean savedDataFix = false;
        boolean unaryDensity = false;
        boolean flatWorldgenFix = false;
        boolean arithmeticDensity = false;
        boolean structurePaletteFix = false;
        boolean roundingDensity = false;
        boolean powerDensity = false;
        boolean progressFix = false;
        boolean selectorDensity = false;
        boolean legacyProgressFix = false;
        boolean noiseDensity = false;
        boolean scoreboardFix = false;
        boolean blendedDensity = false;
        boolean extendedDensity = false;
        boolean legacyWorldgenFix = false;
        boolean noiseWorldgenFix = false;
        boolean mapDataFix = false;
        boolean postLayoutFileFix = false;
        boolean splitLevelFileFix = false;
        boolean legacyLevelFileFix = false;
        boolean directoryPacks = false;
        Path registryPath = null;
        Path vanillaBundle = null;
        Path surfacePath = null;
        Path carverPath = null;
        Path structurePath = null;
        Path featureFactsPath = null;
        for (int i = 0; i < args.length; i++) {
            if (args[i].equals("--intrinsics") && !intrinsic) intrinsic = true;
            else if (args[i].equals("--items-stock-slice") && !stockItems) stockItems = true;
            else if (args[i].equals("--experimental-command-parse") && !commandParse) commandParse = true;
            else if (args[i].equals("--experimental-block-entity") && !blockEntity) blockEntity = true;
            else if (args[i].equals("--experimental-world-folder") && !worldFolder) worldFolder = true;
            else if (args[i].equals("--text-literal-slice") && !literalText) literalText = true;
            else if (args[i].equals("--text-calx-utf8") && !calxText) calxText = true;
            else if (args[i].equals("--density-direct-slice") && !directDensity) directDensity = true;
            else if (args[i].equals("--datafix-saved-slice") && !savedDataFix) savedDataFix = true;
            else if (args[i].equals("--density-unary-slice") && !unaryDensity) unaryDensity = true;
            else if (args[i].equals("--datafix-flat-worldgen-slice") && !flatWorldgenFix) flatWorldgenFix = true;
            else if (args[i].equals("--density-arithmetic-slice") && !arithmeticDensity) arithmeticDensity = true;
            else if (args[i].equals("--datafix-structure-palette-slice") && !structurePaletteFix) structurePaletteFix = true;
            else if (args[i].equals("--density-rounding-slice") && !roundingDensity) roundingDensity = true;
            else if (args[i].equals("--density-power-slice") && !powerDensity) powerDensity = true;
            else if (args[i].equals("--datafix-progress-slice") && !progressFix) progressFix = true;
            else if (args[i].equals("--density-selector-slice") && !selectorDensity) selectorDensity = true;
            else if (args[i].equals("--datafix-legacy-progress-slice") && !legacyProgressFix) legacyProgressFix = true;
            else if (args[i].equals("--density-noise-slice") && !noiseDensity) noiseDensity = true;
            else if (args[i].equals("--datafix-scoreboard-slice") && !scoreboardFix) scoreboardFix = true;
            else if (args[i].equals("--density-extended-slice") && !extendedDensity) extendedDensity = true;
            else if (args[i].equals("--density-blended-slice") && !blendedDensity) blendedDensity = true;
            else if (args[i].equals("--datafix-legacy-worldgen-slice") && !legacyWorldgenFix) legacyWorldgenFix = true;
            else if (args[i].equals("--datafix-noise-worldgen-slice") && !noiseWorldgenFix) noiseWorldgenFix = true;
            else if (args[i].equals("--datafix-map-data-slice") && !mapDataFix) mapDataFix = true;
            else if (args[i].equals("--filefix-post-layout-slice") && !postLayoutFileFix) postLayoutFileFix = true;
            else if (args[i].equals("--filefix-split-level-slice") && !splitLevelFileFix) splitLevelFileFix = true;
            else if (args[i].equals("--filefix-legacy-level-slice") && !legacyLevelFileFix) legacyLevelFileFix = true;
            else if (args[i].equals("--packs-directory-slice") && !directoryPacks) directoryPacks = true;
            else if (args[i].equals("--registry-snapshot") && registryPath == null && i + 1 < args.length)
                registryPath = Path.of(args[++i]);
            else if (args[i].equals("--vanilla-bundle") && vanillaBundle == null && i + 1 < args.length)
                vanillaBundle = Path.of(args[++i]);
            else if (args[i].equals("--surface-assets") && surfacePath == null && i + 1 < args.length)
                surfacePath = Path.of(args[++i]);
            else if (args[i].equals("--carver-assets") && carverPath == null && i + 1 < args.length)
                carverPath = Path.of(args[++i]);
            else if (args[i].equals("--structure-assets") && structurePath == null && i + 1 < args.length)
                structurePath = Path.of(args[++i]);
            else if (args[i].equals("--features-stock-slice") && featureFactsPath == null && i + 1 < args.length)
                featureFactsPath = Path.of(args[++i]);
            else throw new IllegalArgumentException("usage: java calcite.oracle.Main [--intrinsics] [--items-stock-slice] [--registry-snapshot PATH] [--vanilla-bundle PATH] [--surface-assets PATH] [--carver-assets PATH] [--structure-assets PATH] [--features-stock-slice PATH] [--experimental-command-parse] [--experimental-block-entity] [--experimental-world-folder] [--text-literal-slice] [--text-calx-utf8] [--density-direct-slice] [--density-unary-slice] [--density-arithmetic-slice] [--density-rounding-slice] [--density-power-slice] [--density-selector-slice] [--density-noise-slice] [--density-blended-slice] [--density-extended-slice] [--datafix-saved-slice] [--datafix-flat-worldgen-slice] [--datafix-structure-palette-slice] [--datafix-progress-slice] [--datafix-legacy-progress-slice] [--datafix-scoreboard-slice] [--datafix-legacy-worldgen-slice] [--datafix-noise-worldgen-slice] [--datafix-map-data-slice] [--filefix-post-layout-slice] [--filefix-split-level-slice] [--filefix-legacy-level-slice] [--packs-directory-slice]");
        }
        if (structurePath != null && (surfacePath == null || vanillaBundle == null))
            throw new IllegalArgumentException("--structure-assets requires both --surface-assets and --vanilla-bundle");
        if (worldFolder && !"Linux".equalsIgnoreCase(System.getProperty("os.name"))
                && !System.getProperty("os.name").startsWith("Windows"))
            throw new IllegalArgumentException("--experimental-world-folder requires Linux or Windows");
        if (postLayoutFileFix || splitLevelFileFix || legacyLevelFileFix) FileFixPlatform.requireSupported();
        if (blockEntity && vanillaBundle == null)
            throw new IllegalArgumentException("--experimental-block-entity requires --vanilla-bundle");
        if (featureFactsPath != null && (surfacePath == null || carverPath == null))
            throw new IllegalArgumentException("--features-stock-slice requires --surface-assets and --carver-assets");
        if (directoryPacks && vanillaBundle == null)
            throw new IllegalArgumentException("--packs-directory-slice requires --vanilla-bundle");
        if(calxText && (!literalText || vanillaBundle == null))
            throw new IllegalArgumentException("--text-calx-utf8 requires --text-literal-slice and --vanilla-bundle");
        DirectoryPackProbe packs = directoryPacks ? DirectoryPackProbe.openStock(vanillaBundle) : null;
        RegistrySnapshotOracle registry = registryPath == null ? null : RegistrySnapshotOracle.open(registryPath);
        EnvironmentOracle environment = vanillaBundle == null ? null : EnvironmentOracle.open(vanillaBundle,literalText,extendedDensity);
        if (carverPath != null && surfacePath == null)
            throw new IllegalArgumentException("--carver-assets requires --surface-assets");
        SurfaceAssets surface = surfacePath == null ? null : SurfaceAssets.open(surfacePath);
        CarverAssets carvers = carverPath == null ? null : CarverAssets.open(carverPath);
        Structures structures = structurePath == null ? null
                : new Structures(StructureAssets.open(structurePath),JigsawPools.openStock(vanillaBundle));
        PlacedFeatureSlice features = featureFactsPath == null ? null
                : PlacedFeatureSlice.open(surface,carvers,featureFactsPath,structures==null?null:structures.definitions(),
                    structures==null?null:structures.pools(),vanillaBundle);
        run(new DataInputStream(new BufferedInputStream(System.in)),
                new DataOutputStream(new BufferedOutputStream(System.out)), intrinsic, registry, environment, packs, stockItems, commandParse, surface, carvers, structures, blockEntity, worldFolder, features, literalText, calxText, directDensity, savedDataFix, unaryDensity, flatWorldgenFix, arithmeticDensity, structurePaletteFix, roundingDensity, powerDensity, progressFix, selectorDensity, legacyProgressFix, noiseDensity, scoreboardFix, blendedDensity, extendedDensity, legacyWorldgenFix, noiseWorldgenFix, mapDataFix, postLayoutFileFix, splitLevelFileFix, legacyLevelFileFix);
    }

    static void run(DataInputStream in, DataOutputStream out, boolean intrinsic) throws IOException {
        run(in,out,intrinsic,null,null);
    }

    static void run(DataInputStream in, DataOutputStream out, boolean intrinsic, RegistrySnapshotOracle registry, EnvironmentOracle environment) throws IOException {
        run(in, out, intrinsic, registry, environment, null, false, false, null, null, null, false, false, null, false, false, false, false, false, false, false, false, false, false, false, false, false, false, false, false, false, false, false, false, false, false, false);
    }

    private static void run(DataInputStream in, DataOutputStream out, boolean intrinsic, RegistrySnapshotOracle registry,
                            EnvironmentOracle environment, DirectoryPackProbe packs, boolean stockItems, boolean commandParse, SurfaceAssets surface, CarverAssets carvers, Structures structures, boolean blockEntity, boolean worldFolder, PlacedFeatureSlice features, boolean literalText, boolean calxText, boolean directDensity, boolean savedDataFix, boolean unaryDensity, boolean flatWorldgenFix, boolean arithmeticDensity, boolean structurePaletteFix, boolean roundingDensity, boolean powerDensity, boolean progressFix, boolean selectorDensity, boolean legacyProgressFix, boolean noiseDensity, boolean scoreboardFix, boolean blendedDensity, boolean extendedDensity, boolean legacyWorldgenFix, boolean noiseWorldgenFix, boolean mapDataFix, boolean postLayoutFileFix, boolean splitLevelFileFix, boolean legacyLevelFileFix) throws IOException {
        var configured = new LinkedHashMap<>(PROBES);
        if (packs != null) configured.put("packs", 2);
        if (stockItems) configured.put("items", 1);
        if (commandParse) configured.put("command_parse", 1);
        if (blockEntity) configured.put("block_entity", 2);
        if (worldFolder) configured.put("world_folder", 6);
        if (registry != null) configured.put("registries",2);
        if (environment != null) configured.put("environment",1);
        if (surface != null) configured.put("surface",1);
        if (carvers != null) configured.put("carvers",1);
        if (structures != null) configured.put("structures",2);
        if (features != null) configured.put("features",10);
        if (literalText) configured.put("text",1);
        if (directDensity || unaryDensity || arithmeticDensity || roundingDensity || powerDensity || selectorDensity || noiseDensity || blendedDensity || extendedDensity) configured.put("density",1);
        if (savedDataFix || flatWorldgenFix || structurePaletteFix || progressFix || legacyProgressFix || scoreboardFix || legacyWorldgenFix || noiseWorldgenFix || mapDataFix) configured.put("datafix",2);
        if (postLayoutFileFix || splitLevelFileFix || legacyLevelFileFix) configured.put("filefix",3);
        boolean introduced = false;
        for (;;) {
            var f = read(in);
            if (f == null) return;
            switch (String.valueOf(f.header.get("type"))) {
                case "hello" -> {
                    if (introduced || !Long.valueOf(1).equals(f.header.get("protocol")))
                        throw new IOException("invalid rig hello");
                    introduced = true;
                    emit(out, Map.of("type", "hello", "protocol", 1, "adapter", "calcite-java",
                            "game_version", "26.4.1", "probes", configured,
                            "about", Map.of("java.vm.version", System.getProperty("java.vm.version"),
                                    "os.arch", System.getProperty("os.arch"),
                                    "config", intrinsic ? "intrinsics" : "strict-math",
                                    "text_json", calxText ? "calx-utf8" : "default")), List.of());
                }
                case "run" -> {
                    if (!introduced) throw new IOException("hello must precede run");
                    var result = handle(f, intrinsic, registry, environment, packs, stockItems, commandParse, surface, carvers, structures, blockEntity, worldFolder, features, literalText, calxText, directDensity, savedDataFix, unaryDensity, flatWorldgenFix, arithmeticDensity, structurePaletteFix, roundingDensity, powerDensity, progressFix, selectorDensity, legacyProgressFix, noiseDensity, scoreboardFix, blendedDensity, extendedDensity, legacyWorldgenFix, noiseWorldgenFix, mapDataFix, postLayoutFileFix, splitLevelFileFix, legacyLevelFileFix);
                    emit(out, result.header, result.blobs);
                }
                case "bye" -> {
                    if (!introduced) throw new IOException("hello must precede bye");
                    emit(out, Map.of("type", "bye"), List.of());
                    return;
                }
                default -> throw new IOException("unsupported rig message");
            }
        }
    }

    private static Frame handle(Frame f, boolean intrinsic, RegistrySnapshotOracle registry, EnvironmentOracle environment, DirectoryPackProbe packs, boolean stockItems, boolean commandParse, SurfaceAssets surface, CarverAssets carvers, Structures structures, boolean blockEntity, boolean worldFolder, PlacedFeatureSlice features, boolean literalText, boolean calxText, boolean directDensity, boolean savedDataFix, boolean unaryDensity, boolean flatWorldgenFix, boolean arithmeticDensity, boolean structurePaletteFix, boolean roundingDensity, boolean powerDensity, boolean progressFix, boolean selectorDensity, boolean legacyProgressFix, boolean noiseDensity, boolean scoreboardFix, boolean blendedDensity, boolean extendedDensity, boolean legacyWorldgenFix, boolean noiseWorldgenFix, boolean mapDataFix, boolean postLayoutFileFix, boolean splitLevelFileFix, boolean legacyLevelFileFix) throws IOException {
        var h = new LinkedHashMap<String,Object>();
        h.put("type", "result");
        h.put("id", f.header.get("id"));
        h.put("status", "ok");
        try {
            var input = Json.object(f.header.get("input"));
            String probe = string(f.header.get("probe"));
            return switch (probe) {
                case "packs" -> {
                    try {
                        if (packs == null) throw new UnsupportedOperationException("directory packs are not enabled");
                        byte[] transcript = packs.run(input, f.blobs, registry);
                        h.put("output", Map.of());
                        yield new Frame(h, List.of(transcript));
                    } catch (UnsupportedOperationException unsupported) {
                        h.put("status", "unimplemented");
                        h.put("message", unsupported.getMessage());
                        yield new Frame(h, List.of());
                    }
                }
                case "filefix" -> {
                    try {
                        h.put("output", PostLayoutFileFixOracle.run(input, f.blobs, postLayoutFileFix, splitLevelFileFix, legacyLevelFileFix));
                    } catch (UnsupportedOperationException unsupported) {
                        h.put("status", "unimplemented");
                        h.put("message", unsupported.getMessage());
                    }
                    yield new Frame(h, List.of());
                }
                case "datafix" -> {
                    try {
                        if ((flatWorldgenFix || legacyWorldgenFix || noiseWorldgenFix) && "world_gen_settings".equals(input.get("type"))) {
                            var decoded = SavedDataFixOracle.decode(input, f.blobs);
                            if (flatWorldgenFix && legacyWorldgenFix && noiseWorldgenFix)
                                h.put("output", GeneralWorldgenDataFixOracle.run(decoded));
                            else if (legacyWorldgenFix && decoded.version() < 2550)
                                h.put("output", LegacyWorldgenDataFixOracle.run(decoded));
                            else if (noiseWorldgenFix && decoded.version() >= 2550) {
                                try { h.put("output", NoiseWorldgenDataFixOracle.run(decoded)); }
                                catch (UnsupportedOperationException unsupported) {
                                    if (!flatWorldgenFix || NoiseWorldgenDataFixOracle.noiseOnly(decoded.root())) throw unsupported;
                                    h.put("output", FlatWorldgenDataFixOracle.run(decoded));
                                }
                            }
                            else if (flatWorldgenFix)
                                h.put("output", FlatWorldgenDataFixOracle.run(decoded));
                            else throw new UnsupportedOperationException("outside the enabled worldgen slices");
                        } else if (structurePaletteFix && "structure".equals(input.get("type"))) {
                            h.put("output", StructurePaletteDataFixOracle.run(input, f.blobs));
                        } else if ((progressFix || legacyProgressFix) && ("stats".equals(input.get("type")) || "advancements".equals(input.get("type")))) {
                            h.put("output", ProgressDataFixOracle.run(input, f.blobs, progressFix, legacyProgressFix));
                        } else if (scoreboardFix && "saved_data_scoreboard".equals(input.get("type"))) {
                            h.put("output", ScoreboardDataFixOracle.run(input, f.blobs));
                        } else if (mapDataFix && "saved_data_map_data".equals(input.get("type"))) {
                            h.put("output", MapDataFixOracle.run(input, f.blobs));
                        } else if (savedDataFix) {
                            h.put("output", SavedDataFixOracle.run(input, f.blobs));
                        } else throw new UnsupportedOperationException("outside the enabled datafix slices");
                        yield new Frame(h, List.of());
                    } catch (UnsupportedOperationException unsupported) {
                        h.put("status", "unimplemented");
                        h.put("message", unsupported.getMessage());
                        yield new Frame(h, List.of());
                    }
                }
                case "density" -> {
                    try {
                        if (blendedDensity && BlendedDensityProfile.accepts(input)) {
                            var result = DensityBlendedSlice.run(input, f.blobs);
                            h.put("output", result.output());
                            yield new Frame(h, result.blobs());
                        }
                        if (noiseDensity && NoiseDensityProfile.accepts(input)) {
                            var result = DensityNoiseSlice.run(input, f.blobs);
                            h.put("output", result.output());
                            yield new Frame(h, result.blobs());
                        }
                        if (selectorDensity && ArithmeticDensityProfile.acceptsSelector(input)) {
                            var result = DensitySelectorSlice.run(input, f.blobs);
                            h.put("output", result.output());
                            yield new Frame(h, result.blobs());
                        }
                        if (powerDensity && ArithmeticDensityProfile.acceptsPower(input)) {
                            var result = DensityPowerSlice.run(input, f.blobs);
                            h.put("output", result.output());
                            yield new Frame(h, result.blobs());
                        }
                        if (roundingDensity && ArithmeticDensityProfile.acceptsRounding(input)) {
                            var result = DensityRoundingSlice.run(input, f.blobs);
                            h.put("output", result.output());
                            yield new Frame(h, result.blobs());
                        }
                        if (arithmeticDensity && ArithmeticDensityProfile.accepts(input)) {
                            var result = DensityArithmeticSlice.run(input, f.blobs);
                            h.put("output", result.output());
                            yield new Frame(h, result.blobs());
                        }
                        if (unaryDensity && UnaryDensityProfile.accepts(input)) {
                            var result = DensityUnarySlice.run(input, f.blobs);
                            h.put("output", result.output());
                            yield new Frame(h, result.blobs());
                        }
                        if (extendedDensity) {
                            var result = DensityExtendedSlice.run(input,f.blobs,environment==null?null:environment.stockDensity());
                            h.put("output", result.output());
                            yield new Frame(h, result.blobs());
                        }
                        if (!directDensity) throw new UnsupportedOperationException("outside the enabled density slices");
                        var result = DirectDensityOracle.run(input, f.blobs);
                        h.put("output", result.output());
                        yield new Frame(h, result.blobs());
                    } catch (UnsupportedOperationException unsupported) {
                        h.put("status", "unimplemented");
                        h.put("message", unsupported.getMessage());
                        yield new Frame(h, List.of());
                    }
                }
                case "text" -> {
                    try {
                        if (!literalText) throw new UnsupportedOperationException("text requires --text-literal-slice");
                        var result = TextLiteralOracle.run(input,f.blobs,environment==null?null:environment.language(),
                                environment==null?null:environment.componentJson(),
                                calxText?BundledJsonTree.Decoding.CALX_UTF8:BundledJsonTree.Decoding.VANILLA_UTF16);
                        h.put("output", result.output());
                        yield new Frame(h, result.blobs());
                    } catch (UnsupportedOperationException unsupported) {
                        h.put("status", "unimplemented");
                        h.put("message", unsupported.getMessage());
                        yield new Frame(h, List.of());
                    }
                }
                case "features" -> {
                    if (features == null) {
                        h.put("status", "unimplemented");
                        h.put("message", "detached features require --features-stock-slice");
                        yield new Frame(h,List.of());
                    }
                    try {
                        long allocated=PROFILE_FEATURES?FeatureProfile.THREADS.getCurrentThreadAllocatedBytes():0;
                        long cpu=PROFILE_FEATURES?FeatureProfile.THREADS.getCurrentThreadCpuTime():0;
                        long started=PROFILE_FEATURES?System.nanoTime():0;
                        var result=features.run(input,f.blobs);
                        if(PROFILE_FEATURES) h.put("profile",Map.of(
                                "feature_ns",System.nanoTime()-started,
                                "feature_cpu_ns",FeatureProfile.THREADS.getCurrentThreadCpuTime()-cpu,
                                "feature_allocated_bytes",FeatureProfile.THREADS.getCurrentThreadAllocatedBytes()-allocated));
                        h.put("output",result.output());
                        yield new Frame(h,result.blobs());
                    } catch (UnsupportedOperationException missing) {
                        h.put("status","unimplemented");
                        h.put("message",missing.getMessage());
                        yield new Frame(h,List.of());
                    }
                }
                case "command_parse" -> {
                    if (!commandParse) {
                        h.put("status", "unimplemented");
                        h.put("message", "command_parse is parser-only and not fully ported");
                        yield new Frame(h,List.of());
                    }
                    if (!f.blobs.isEmpty()) throw new IllegalArgumentException("command_parse takes no blobs");
                    if (!(input.get("input") instanceof String text) || !(input.get("level") instanceof Long level)
                            || level<0 || level>4) throw new IllegalArgumentException("expected text and level 0 through 4");
                    try {
                        var parsed=CommandParser.parse(text,level.intValue(),
                                name -> {
                                    var names=registry==null ? null : registry.entryNames(name);
                                    return names==null && environment!=null ? environment.entryNames(name) : names;
                                });
                        h.put("output",parsed.output());
                        yield new Frame(h,parsed.blobs());
                    } catch (CommandParser.UnsupportedArgument unsupported) {
                        h.put("status","unimplemented");
                        h.put("message",unsupported.getMessage());
                        yield new Frame(h,List.of());
                    }
                }
                case "block_entity" -> {
                    if (!blockEntity) {
                        h.put("status", "unimplemented");
                        h.put("message", "detached block_entity requires opt-in and the verified local 26.4.1 bundle");
                        yield new Frame(h,List.of());
                    }
                    if (!f.blobs.isEmpty()) throw new IllegalArgumentException("block_entity takes no blobs");
                    try {
                        h.put("output",BlockEntitySaveOracle.run(input,environment));
                    } catch (UnsupportedOperationException unsupported) {
                        h.put("status","unimplemented");
                        h.put("message",unsupported.getMessage());
                    }
                    yield new Frame(h,List.of());
                }
                case "world_folder" -> {
                    if (!worldFolder) {
                        h.put("status", "unimplemented");
                        h.put("message", "world_folder requires the explicit detached oracle flag");
                        yield new Frame(h,List.of());
                    }
                    try {
                        byte[] transcript=WorldFolderOracle.run(input,f.blobs);
                        h.put("output",Map.of());
                        yield new Frame(h,List.of(transcript));
                    } catch (UnsupportedOperationException missing) {
                        h.put("status","unimplemented");
                        h.put("message",missing.getMessage());
                        yield new Frame(h,List.of());
                    } catch (IOException failure) {
                        h.put("status","error");
                        h.put("message",failure.getMessage()==null?failure.getClass().getSimpleName():failure.getMessage());
                        yield new Frame(h,List.of());
                    }
                }
                case "ping" -> {
                    var echo = new LinkedHashMap<String,Object>();
                    echo.put("echo", input.get("echo"));
                    h.put("output", echo);
                    yield new Frame(h, f.blobs);
                }
                case "math", "strictmath" -> {
                    h.put("output", Map.of());
                    yield new Frame(h, List.of(MathProbes.unaryOrBinary(string(input.get("fn")), f.blobs,
                            probe.equals("math") && intrinsic)));
                }
                case "ticks" -> {
                    if (!f.blobs.isEmpty()) throw new IllegalArgumentException("ticks takes no blobs");
                    h.put("output", Map.of());
                    yield new Frame(h, List.of(TicksOracle.run(input)));
                }

                case "tickets" -> {
                    if (!f.blobs.isEmpty()) throw new IllegalArgumentException("tickets takes no blobs");
                    h.put("output", Map.of());
                    yield new Frame(h, List.of(TicketsOracle.run(input)));
                }
                case "noise" -> {
                    var result = NoiseOracle.run(input, f.blobs);
                    h.put("output", result.output());
                    yield new Frame(h, result.blobs());
                }
                case "light" -> {
                    if (!f.blobs.isEmpty()) throw new IllegalArgumentException("light takes no blobs");
                    h.put("output", Map.of());
                    yield new Frame(h, List.of(LightOracle.run(input)));
                }
                case "environment" -> {
                    if (environment == null) {
                        h.put("status", "unimplemented");
                        h.put("message", "environment requires a verified local 26.4.1 vanilla bundle");
                        yield new Frame(h, List.of());
                    }
                    h.put("output", Map.of());
                    yield new Frame(h, List.of(environment.run(input, f.blobs)));
                }
                case "registries" -> {
                    if (registry == null) {
                        h.put("status", "unimplemented");
                        h.put("message", "registries requires a verified local 26.4.1 snapshot");
                        yield new Frame(h, List.of());
                    }
                    if (!f.blobs.isEmpty()) throw new IllegalArgumentException("registries takes no blobs");
                    var result = registry.run(input);
                    h.put("output", result.output());
                    yield new Frame(h, result.blobs());
                }
                case "nbt" -> {
                    var result = NbtOracle.run(input, f.blobs);
                    h.put("output", result.output());
                    yield new Frame(h, result.data());
                }
                case "biomes" -> {
                    var result = BiomesOracle.run(input, f.blobs);
                    h.put("output", result.output());
                    yield new Frame(h, result.blobs());
                }
                case "surface" -> {
                    if (surface == null) {
                        h.put("status", "unimplemented");
                        h.put("message", "surface requires a verified local 26.4.1 material export");
                        yield new Frame(h, List.of());
                    }
                    var result = SurfaceOracle.run(input, f.blobs, surface);
                    h.put("output", result.output());
                    yield new Frame(h, result.blobs());
                }
                case "carvers" -> {
                    if (carvers == null) {
                        h.put("status", "unimplemented");
                        h.put("message", "carvers requires verified local 26.4.1 material and carver exports");
                        yield new Frame(h, List.of());
                    }
                    var result = CarversOracle.run(input, f.blobs, surface, carvers);
                    h.put("output", result.output());
                    yield new Frame(h, result.blobs());
                }
                case "structures" -> {
                    if (structures == null) {
                        h.put("status", "unimplemented");
                        h.put("message", "structures requires verified local structure and surface exports and the official 26.4.1 bundle");
                        yield new Frame(h, List.of());
                    }
                    try {
                        var result = StructurePlacementOracle.run(input, f.blobs, structures.definitions,
                                surface,structures.pools);
                        h.put("output", result.output());
                        yield new Frame(h, result.blobs());
                    } catch(UnsupportedOperationException unsupported) {
                        h.put("status","unimplemented");
                        h.put("message",unsupported.getMessage());
                        yield new Frame(h,List.of());
                    }
                }
                case "terrain" -> {
                    var result = TerrainOracle.run(input, f.blobs);
                    h.put("output", result.output());
                    yield new Frame(h, result.blobs());
                }
                case "chunk" -> {
                    if (!f.blobs.isEmpty()) throw new IllegalArgumentException("chunk takes no blobs");
                    h.put("output", Map.of());
                    yield new Frame(h, List.of(ChunkOracle.run(input)));
                }
                case "collections" -> {
                    if (!f.blobs.isEmpty()) throw new IllegalArgumentException("collections takes no blobs");
                    h.put("output", Map.of());
                    yield new Frame(h, List.of(CollectionsOracle.run(input)));
                }
                case "allow_list" -> {
                    h.put("output", Map.of());
                    yield new Frame(h, List.of(AllowListOracle.run(input, f.blobs)));
                }
                case "distance" -> {
                    if (!f.blobs.isEmpty()) throw new IllegalArgumentException("`distance` takes no blobs");
                    h.put("output", Map.of());
                    yield new Frame(h, List.of(DistanceOracle.run(input)));
                }
                case "levels" -> {
                    if (!f.blobs.isEmpty()) throw new IllegalArgumentException("levels takes no blobs");
                    h.put("output", Map.of());
                    yield new Frame(h, List.of(LevelsOracle.run(input)));
                }
                case "block_state" -> {
                    if (!f.blobs.isEmpty()) throw new IllegalArgumentException("block_state takes no blobs");
                    h.put("output", BlockStateOracle.run(input));
                    yield new Frame(h, List.of());
                }
                case "spawn" -> {
                    if (!f.blobs.isEmpty()) throw new IllegalArgumentException("spawn takes no blobs");
                    h.put("output", Map.of());
                    yield new Frame(h, List.of(SpawnOracle.run(input)));
                }
                case "level_data" -> {
                    if (!f.blobs.isEmpty()) throw new IllegalArgumentException("level_data takes no blobs");
                    h.put("output", Map.of());
                    yield new Frame(h, List.of(LevelDataOracle.run(input)));
                }
                case "items" -> {
                    if (!stockItems) {
                        h.put("status", "unimplemented");
                        h.put("message", "items has no complete adapter; stock scalar slice is opt-in");
                        yield new Frame(h, List.of());
                    }
                    var result = ItemsStockOracle.run(input, f.blobs);
                    if (result.unsupported() != null) {
                        h.put("status", "unimplemented");
                        h.put("message", result.unsupported());
                        yield new Frame(h, List.of());
                    }
                    h.put("output", result.output());
                    yield new Frame(h, result.data());
                }
                case "entities_poi" -> {
                    if (!f.blobs.isEmpty()) throw new IllegalArgumentException("`entities_poi` takes no blobs");
                    h.put("output", Map.of());
                    yield new Frame(h, List.of(EntityPoiOracle.run(input)));
                }
                case "region" -> {
                    h.put("output", Map.of());
                    yield new Frame(h, List.of(RegionOracle.run(input, f.blobs)));
                }
                case "stats" -> {
                    if (!f.blobs.isEmpty()) throw new IllegalArgumentException("stats takes no blobs");
                    h.put("output", StatisticsOracle.run(input));
                    yield new Frame(h, List.of());
                }
                case "chunk_nbt" -> {
                    if (!f.blobs.isEmpty()) throw new IllegalArgumentException("`chunk_nbt` takes no blobs");
                    h.put("output", Map.of());
                    yield new Frame(h, List.of(ChunkNbtOracle.run(input)));
                }
                case "palette" -> {
                    if (!f.blobs.isEmpty()) throw new IllegalArgumentException("palette takes no blobs");
                    h.put("output", Map.of());
                    yield new Frame(h, List.of(PaletteOracle.run(input)));
                }
                case "rng" -> {
                    if (!f.blobs.isEmpty()) throw new IllegalArgumentException("rng takes no blobs");
                    var result = RngOracle.run(input);
                    h.put("output", result.output());
                    yield new Frame(h, List.of(result.data()));
                }
                case "mth" -> {
                    try {
                        var data = MathProbes.mth(string(input.get("fn")), f.blobs);
                        h.put("output", Map.of());
                        yield new Frame(h, List.of(data));
                    } catch (ArrayIndexOutOfBoundsException ex) {
                        h.put("output", Map.of("exception", "ArrayIndexOutOfBoundsException",
                                "error", "Index out of bounds for length 257"));
                        yield new Frame(h, List.of());
                    }
                }
                default -> {
                    h.put("status", "unimplemented");
                    h.put("message", "probe is not implemented in this Java adapter");
                    yield new Frame(h, List.of());
                }
            };
        } catch (RuntimeException ex) {
            h.put("status", "error");
            h.remove("output");
            h.put("message", ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage());
            return new Frame(h, List.of());
        }
    }

    private static String string(Object value) {
        if (value instanceof String s) return s;
        throw new IllegalArgumentException("expected string");
    }

    static Frame read(DataInputStream in) throws IOException {
        int first = in.read();
        if (first < 0) return null;
        int length = (first << 24) | (in.readUnsignedByte() << 16) | (in.readUnsignedByte() << 8) | in.readUnsignedByte();
        if (length < 1 || length > HEADER_LIMIT) throw new IOException("rig header length out of bounds");
        String json = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(readExact(in, length))).toString();
        Map<String,Object> h;
        try { h = Json.object(Json.parse(json)); }
        catch (IllegalArgumentException ex) { throw new IOException("invalid rig JSON", ex); }
        var body = new ArrayList<byte[]>();
        var lengths = h.getOrDefault("blobs", List.of());
        if (!(lengths instanceof List<?> sizes)) throw new IOException("invalid blob lengths");
        long total = 0;
        for (var size : sizes) {
            if (!(size instanceof Long n) || n < 0 || n > BLOB_TOTAL_LIMIT || (total += n) > BLOB_TOTAL_LIMIT)
                throw new IOException("rig blob length exceeds budget");
        }
        for (var size : sizes) body.add(readExact(in, ((Long)size).intValue()));
        return new Frame(h, body);
    }

    private static byte[] readExact(DataInputStream in, int len) throws IOException {
        byte[] bytes = in.readNBytes(len);
        if (bytes.length != len) throw new EOFException("truncated rig frame");
        return bytes;
    }

    static void emit(DataOutputStream out, Map<String, ?> header, List<byte[]> blobs) throws IOException {
        var h = new LinkedHashMap<String,Object>(header);
        h.put("blobs", blobs.stream().map(b -> b.length).toList());
        var json = Json.stringify(h).getBytes(StandardCharsets.UTF_8);
        out.writeInt(json.length);
        out.write(json);
        for (byte[] blob : blobs) out.write(blob);
        out.flush();
    }

    static record Frame(Map<String,Object> header, List<byte[]> blobs) {}
}
