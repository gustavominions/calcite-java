package calcite.world;

// Staged level metadata and saved-data migration for an exclusively locked world.
import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.zip.GZIPOutputStream;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Migrates metadata under the caller's exclusive session lock. Existing sidecars are never overwritten. */
final class WorldMetadataMigration {
    private WorldMetadataMigration() {}

    static void open(Path world, boolean preflight) throws IOException {
        open(world, preflight, false);
    }

    /** Called only on a newly created private copy after its legacy layout has been relocated. */
    static void openRelocatedCopy(Path world) throws IOException {
        open(world, false, true);
    }

    private static void open(Path world, boolean preflight, boolean relocatedCopy) throws IOException {
        var levelImage=WorldTimeFiles.Image.capture(world.resolve("level.dat"));
        var document=WorldTimeFiles.document(levelImage);
        openCaptured(world,preflight,relocatedCopy,levelImage,document);
    }

    /** Already captured and decoded by the exclusive ordinary stock startup
     * before fallback selection. Never reread a second root in that phase. */
    static void openCaptured(Path world,WorldTimeFiles.Image levelImage,NbtCodec.Named document)throws IOException{
        openCaptured(world,false,false,levelImage,document);
    }

    private static void openCaptured(Path world,boolean preflight,boolean relocatedCopy,
            WorldTimeFiles.Image levelImage,NbtCodec.Named document)throws IOException {
        if (!(document.tag() instanceof CompoundTag root) || !(root.children().get("Data") instanceof CompoundTag data))
            throw new IOException("level.dat must contain a Data compound");
        int from=LevelData.dataVersion(data);
        if (from==MinecraftProtocol.DATA_VERSION) return;
        if (from<99 || from>MinecraftProtocol.DATA_VERSION)
            throw new IOException("unsupported level data version: "+from);
        if (preflight) throw new IOException("legacy level metadata requires migration under an exclusive world open");
        if (data.children().containsKey("Player"))
            throw new IOException("embedded player data requires a separate world conversion");

        var targets=new LinkedHashMap<String,CompoundTag>();
        CompoundTag next;
        try {
            if (from<4772) {
                // Older directory layouts contain region and player files that must be moved separately.
                requireNoLegacyDirectories(world);
                CompoundTag packed;
                if (from<4770) {
                    var packedRoot=LegacyLevelMetadataPacking.pack(new CompoundTag(Map.of("Data",data)));
                    packed=(CompoundTag)packedRoot.children().get("Data");
                } else {
                    packed=from==4770 ? LegacyLevelMetadataPacking.upgradeLevelFields(data,from) : data;
                }
                var fields=new LinkedHashMap<>(packed.children());
                if (fields.get("WorldGenSettings") instanceof CompoundTag settings) {
                    fields.remove("WorldGenSettings");
                    settings=worldgen(settings,from);
                    fields.put("world_gen_settings",settings);
                } else if (fields.get("world_gen_settings") instanceof CompoundTag settings) {
                    fields.put("world_gen_settings",worldgen(settings,from));
                } else throw new IOException("legacy world has no readable generation settings");
                if (fields.get("CustomBossEvents") instanceof CompoundTag bosses)
                    fields.put("CustomBossEvents",SavedBossEventsMigration.upgradeEvents(bosses,from,4771));
                fields.put("DataVersion",new IntTag(4771));
                var plan=SplitLevelMetadataFileFix.plan(new CompoundTag(Map.of("Data",new CompoundTag(fields))),
                        System.currentTimeMillis());
                targets.putAll(plan.savedData());
                next=(CompoundTag)plan.level().children().get("Data");
                if (!targets.containsKey("data/minecraft/world_gen_settings.dat"))
                    throw new IOException("legacy world has no generation settings to extract");
                if (!relocatedCopy) requireOnlyPlannedStorage(world,targets);
            } else {
                next=PostLayoutWorldFileFix.stampVersion(data,System.currentTimeMillis());
                Path rulesPath=world.resolve(SavedGameRulesFileFix.PATH);
                validateExistingDirectories(world,rulesPath.getParent());
                var rulesImage=WorldTimeFiles.Image.capture(rulesPath);
                if (from<4899 && rulesImage.bytes()!=null) {
                    var rules=(CompoundTag)WorldTimeFiles.document(rulesImage).tag();
                    var fix=SavedGameRulesFileFix.plan(data,Optional.of(rules));
                    if (fix.replacement().isPresent()) {
                        // Retain the original envelope's unrecognized fields.
                        var fields=new HashMap<>(rules.children());
                        fields.putAll(fix.replacement().orElseThrow().children());
                        targets.put(SavedGameRulesFileFix.PATH,new CompoundTag(fields));
                    }
                }
            }
            LevelData.requireCurrent(next);
            LevelData.parse(next);
        } catch (UnsupportedOperationException | IllegalArgumentException invalid) {
            throw new IOException("unsupported legacy world metadata: "+invalid.getMessage(),invalid);
        }

        var rootFields=new LinkedHashMap<>(root.children());
        rootFields.put("Data",next);
        var levelBytes=NbtCodec.writeNamed(new Named(document.name(),new CompoundTag(rootFields)));
        var stages=new ArrayList<Stage>();
        try {
            for (var entry:targets.entrySet()) {
                Path target=world.resolve(entry.getKey()).normalize();
                if (!target.startsWith(world)) throw new IOException("metadata target outside world");
                directories(world,target.getParent());
                var existing=WorldTimeFiles.Image.capture(target);
                if (existing.bytes()!=null) {
                    var current=WorldTimeFiles.document(existing);
                    if (current.tag().equals(entry.getValue())) continue;
                    // Only the post-layout game-rule fix may replace an existing sidecar.
                    if (from<4772 || !entry.getKey().equals(SavedGameRulesFileFix.PATH))
                        throw new IOException("existing saved data conflicts with migration: "+entry.getKey());
                }
                stages.add(Stage.create(target,NbtCodec.writeNamed(new Named("",entry.getValue())),existing,true));
            }
            Path backup=world.resolve("level.dat.pre-migration");
            var backupImage=WorldTimeFiles.Image.capture(backup);
            if (backupImage.bytes()==null) stages.add(Stage.create(backup,levelImage.bytes(),backupImage,false));
            else if (!java.util.Arrays.equals(backupImage.bytes(),levelImage.bytes()))
                throw new IOException("a different pre-migration level backup already exists");
            stages.add(Stage.create(world.resolve("level.dat"),levelBytes,levelImage,true));
            // Publish the level last. Interrupted publication can reuse identical staged sidecars on reopening.
            for (var stage:stages) stage.original().verify();
            for (var stage:stages) stage.publish();
        } finally {
            IOException failure=null;
            for (var stage:stages) try { stage.close(); } catch (IOException ex) {
                if (failure==null) failure=ex; else failure.addSuppressed(ex);
            }
            if (failure!=null) throw failure;
        }
    }

    private static CompoundTag worldgen(CompoundTag settings,int from) {
        if (from<1506 && settings.children().get("generatorName") instanceof StringTag name) {
            var fields=new LinkedHashMap<>(settings.children());
            var options=fields.get("generatorOptions");
            String kind=name.value().toLowerCase(Locale.ROOT);
            if (kind.equals("flat")) {
                if (options!=null && !(options instanceof StringTag)) throw new IllegalArgumentException("invalid flat options");
                fields.put("generatorOptions",LegacyFlatOptions.decode(options instanceof StringTag s?s.value():"",Math.max(1343,from)));
            } else if (kind.equals("buffet") && options instanceof StringTag s) {
                var decoded=LegacyBuffetOptions.decode(s.value());
                if (decoded==null) fields.remove("generatorOptions"); else fields.put("generatorOptions",decoded);
            }
            settings=new CompoundTag(fields);
        }
        var fixed=from>=4541 ? settings : HistoricalWorldgenSettings.upgrade(settings,Math.max(1343,from),4541);
        if (from>=2550 && fixed.children().containsKey("generate_features")) {
            var fields=new LinkedHashMap<>(fixed.children());
            fields.put("generate_structures",fields.remove("generate_features"));
            return new CompoundTag(fields);
        }
        return fixed;
    }

    private static void requireNoLegacyDirectories(Path world) throws IOException {
        for (String name:new String[]{"region","entities","poi","DIM-1","DIM1","playerdata","advancements","stats","resources.zip"})
            if (Files.exists(world.resolve(name),NOFOLLOW_LINKS))
                throw new IOException("legacy world storage requires a separate conversion: "+name);
    }

    private static void requireOnlyPlannedStorage(Path world,Map<String,CompoundTag> targets) throws IOException {
        for (String dir:new String[]{"data","dimensions"}) {
            Path base=world.resolve(dir);
            if (!Files.exists(base,NOFOLLOW_LINKS)) continue;
            try (var paths=Files.walk(base)) {
                var entries=paths.iterator();
                while (entries.hasNext()) {
                    Path path=entries.next();
                    var attrs=Files.readAttributes(path,BasicFileAttributes.class,NOFOLLOW_LINKS);
                    if (attrs.isDirectory()) continue;
                    String key=world.relativize(path).toString().replace('\\','/');
                    if (!attrs.isRegularFile() || !targets.containsKey(key))
                        throw new IOException("legacy storage requires a separate conversion: "+key);
                }
            }
        }
    }

    private static void directories(Path world,Path parent) throws IOException {
        Path path=world;
        for (Path part:world.relativize(parent)) {
            path=path.resolve(part);
            try {
                if (!Files.readAttributes(path,BasicFileAttributes.class,NOFOLLOW_LINKS).isDirectory())
                    throw new IOException("metadata directory is not a real directory: "+path);
            } catch (NoSuchFileException missing) { Files.createDirectory(path); }
        }
    }

    private static void validateExistingDirectories(Path world,Path parent) throws IOException {
        Path path=world;
        for (Path part:world.relativize(parent)) {
            path=path.resolve(part);
            try {
                if (!Files.readAttributes(path,BasicFileAttributes.class,NOFOLLOW_LINKS).isDirectory())
                    throw new IOException("metadata directory is not a real directory: "+path);
            } catch (NoSuchFileException missing) { return; }
        }
    }

    private record Stage(Path temporary,Path target,WorldTimeFiles.Image original) implements AutoCloseable {
        static Stage create(Path target,byte[] bytes,WorldTimeFiles.Image original,boolean gzip) throws IOException {
            if (bytes.length>NbtCodec.DEFAULT_LIMITS.bytes() && gzip) throw new IOException("metadata exceeds NBT budget");
            Path tmp=Files.createTempFile(target.getParent(),".calcite-metadata-",".pending");
            try {
                if (gzip) try (var out=new GZIPOutputStream(Files.newOutputStream(tmp))) { out.write(bytes); }
                else Files.write(tmp,bytes);
                try (var channel=FileChannel.open(tmp,StandardOpenOption.WRITE,NOFOLLOW_LINKS)) { channel.force(true); }
                return new Stage(tmp,target,original);
            } catch (IOException | RuntimeException failure) {
                try { Files.deleteIfExists(tmp); } catch (IOException cleanup) { failure.addSuppressed(cleanup); }
                throw failure;
            }
        }
        void publish() throws IOException {
            Files.move(temporary,target,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        }
        @Override public void close() throws IOException { Files.deleteIfExists(temporary); }
    }
}
