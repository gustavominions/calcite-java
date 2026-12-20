package calcite.world;

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.ByteTag;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.IntTag;
import calcite.wire.NbtCodec.ListTag;
import calcite.wire.NbtCodec.LongTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.NbtCodec.Tag;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;

public final class SavedWorldWritePlanTest {
    private static final ChunkPos CENTER = new ChunkPos(-32,0), WEST = new ChunkPos(-33,0);
    private static final BlockPos BORDER = new BlockPos(-512,-58,0), WEST_EDGE = new BlockPos(-513,-58,0),
            UPPER = new BlockPos(-506,-30,7);
    private static final SavedChunkFeed.Dimension DIM = new SavedChunkFeed.Dimension(-64,3,true);
    private static final StringTag KEEP = new StringTag("arbitrary extension data");

    public static void main(String[] args) throws Exception {
        Path fixture = Files.createTempDirectory("calcite-explicit-save");
        try {
            Path outputs = args.length == 2 && args[0].equals("--emit") ? Path.of(args[1]) : null;
            exercise(fixture, outputs);
            refuseExternalCodecBeforeAnyWrite(fixture.resolve("codec"));
            keepOldSectorsThroughBatch(fixture.resolve("batch"));
            System.out.println("SavedWorldWritePlanTest: exact Calx batch sectors, cross-region reopen and strict stale/read-only/codec preflight");
        } finally {
            try (var files = Files.walk(fixture)) {
                for (var f : files.sorted(Comparator.reverseOrder()).toList()) Files.delete(f);
            }
        }
    }

    private static void exercise(Path fixture, Path exports) throws Exception {
        Path source = Files.createDirectories(fixture.resolve("original"));
        var registry = VanillaWorldRegistries.v26_4_1();
        for (int x=-33; x<=-31; x++) for (int z=-1; z<=1; z++) make(source,new ChunkPos(x,z),registry);
        var feed = feed(source);
        var baseline = capture(source);
        var owner = SavedLightingWorld.open(feed,CENTER).orElseThrow();
        require(owner.prepareSave().chunks().isEmpty(), "opening a lit save does not rewrite anything");
        owner.replaceBlock(BORDER,9099).orElseThrow();
        owner.replaceBlock(UPPER,1).orElseThrow();
        require(owner.lightValue(false,WEST_EDGE)==14, "west region receives edited block light");
        var plan = owner.prepareSave();
        require(plan.chunks().containsAll(List.of(CENTER,WEST)), "center and west neighboring chunk are planned");
        require(plan.chunks().stream().map(SavedWorldWritePlan.Region::containing).distinct().count() >= 2, "cross-region plan");
        unchanged(source,baseline);
        owner.replaceBlock(BORDER,0).orElseThrow();
        require(owner.lightValue(false,WEST_EDGE)==0, "a later edit is not part of the detached plan");

        Path stale = copy(source,fixture.resolve("stale"));
        ChunkPos last = plan.chunks().getLast();
        try (var region = AnvilRegionFile.open(stale,last.regionX(),last.regionZ(),false)) {
            var doc = ChunkNbtDocument.readFrom(region,last).orElseThrow();
            var tags = new LinkedHashMap<>(doc.tag().children());
            tags.put("LastUpdate",new LongTag(888));
            doc.withTag(new CompoundTag(tags)).writeTo(region,AnvilCompression.GZIP,181);
        }
        var staleBefore = capture(stale);
        try (var files = new OpenRegions(stale,plan,false)) {
            try { plan.writeTo(files.handles,AnvilCompression.DEFLATE,543); throw new AssertionError("stale write accepted"); }
            catch (IOException expected) { require(expected.getMessage().contains("no longer matches"), "stale write diagnostic"); }
        }
        unchanged(stale,staleBefore);

        Path target = copy(source,fixture.resolve("target"));
        var targetBefore = capture(target);
        try (var files = new OpenRegions(target,plan,true)) {
            try { plan.writeTo(files.handles,AnvilCompression.DEFLATE,543); throw new AssertionError("wrote read-only handles"); }
            catch (IOException expected) { require(expected.getMessage().contains("read-only"), "read-only preflight"); }
        }
        unchanged(target,targetBefore);
        try (var files = new OpenRegions(target,plan,false)) {
            var incomplete = new LinkedHashMap<>(files.handles);
            incomplete.remove(SavedWorldWritePlan.Region.containing(last));
            try { plan.writeTo(incomplete,AnvilCompression.DEFLATE,543); throw new AssertionError("partial missing target accepted"); }
            catch (IOException expected) { require(expected.getMessage().contains("missing owned region"), "missing preflight"); }
            unchanged(target,targetBefore);
            plan.writeTo(files.handles,AnvilCompression.DEFLATE,543);
            for (var p : plan.chunks()) require(files.handles.get(SavedWorldWritePlan.Region.containing(p)).timestamp(p)==543,
                    "updated header timestamp");
            try { plan.writeTo(files.handles,AnvilCompression.DEFLATE,543); throw new AssertionError("stale plan replay succeeded"); }
            catch (IOException expected) { require(expected.getMessage().contains("no longer matches"), "repeat commit requires rebase"); }
        }

        var reopenedFeed = feed(target);
        var reopened = SavedLightingWorld.open(reopenedFeed,CENTER).orElseThrow();
        require(reopened.lightValue(false,WEST_EDGE)==14 && reopened.lightValue(true,new BlockPos(-512,-59,0))==14,
                "disk preserves incremental cross-boundary light and sky shadow");
        var after = reopenedFeed.readLoaded(CENTER).orElseThrow();
        var prior = feed.readLoaded(CENTER).orElseThrow();
        require(after.world().block(BORDER.x()&15,BORDER.y(),BORDER.z()&15)==9099
                && after.world().block(UPPER.x()&15,UPPER.y(),UPPER.z()&15)==1,"palette writes survive a fresh read");
        require(after.world().height(WorldChunk.Heightmap.OCEAN_FLOOR,UPPER.x()&15,UPPER.z()&15)==UPPER.y()+1
                && after.world().height(WorldChunk.Heightmap.WORLD_SURFACE,UPPER.x()&15,UPPER.z()&15)==UPPER.y()+1,
                "server and client heightmaps agree");
        var tag = after.originalDocument().tag();
        require(tag.children().get("calcite:foreign").equals(KEEP)
                && tag.children().get("block_entities").equals(prior.originalDocument().tag().children().get("block_entities")),
                "preserves unknown metadata and private block entities");
        Map<String, Tag> section = after.originalDocument().section(-4).orElseThrow().tag().children();
        require(section.get("calcite:section").equals(KEEP)
                && ((CompoundTag)section.get("block_states")).children().get("calcite:palette").equals(KEEP),
                "patched sections and palettes keep ancillary fields");
        Map<String, Tag> freshUpper = after.originalDocument().section(-2).orElseThrow().tag().children();
        require(freshUpper.containsKey("block_states") && freshUpper.containsKey("biomes"), "new section includes both disk palettes");
        require(after.originalDocument().tag().children().get("isLightOn").equals(new ByteTag((byte)1)), "still marked lit");
        require(reopened.snapshot(CENTER).orElseThrow().blockEntities().isEmpty(), "original private NBT is not shared");
        unchanged(source,baseline);
        for (int x=-33; x<=-31; x++) for (int z=-1; z<=1; z++) {
            var p = new ChunkPos(x,z);
            byte[] current = readBytes(target,p);
            if (!plan.chunks().contains(p)) require(Arrays.equals(readBytes(source,p),current), "untouched chunk binary preserved");
        }
        if (exports != null) {
            Files.createDirectories(exports);
            Files.write(exports.resolve("center.nbt"),readBytes(target,CENTER));
            Files.write(exports.resolve("west.nbt"),readBytes(target,WEST));
        }
    }

    private static void refuseExternalCodecBeforeAnyWrite(Path dir) throws Exception {
        var inline = new byte[]{10,0,0,0};
        var oldExternal = new byte[256 * AnvilRegionFile.SECTOR_BYTES];
        var newExternal = new byte[oldExternal.length];
        new Random(7).nextBytes(oldExternal);
        new Random(8).nextBytes(newExternal);
        require(AnvilCompression.DEFLATE.compress(newExternal).length + 5 > 255 * AnvilRegionFile.SECTOR_BYTES,
                "fixture stays external");
        try (var first = AnvilRegionFile.open(dir,CENTER.regionX(),CENTER.regionZ(),true);
             var second = AnvilRegionFile.open(dir,WEST.regionX(),WEST.regionZ(),true)) {
            first.write(CENTER,inline,AnvilCompression.STORED,1);
            second.write(WEST,oldExternal,AnvilCompression.STORED,1);
            var before = capture(dir);
            var plan = new SavedWorldWritePlan(List.of(
                    new SavedWorldWritePlan.Entry(CENTER,SavedWorldWritePlan.digest(inline),new byte[]{10,0,1,65,0}),
                    new SavedWorldWritePlan.Entry(WEST,SavedWorldWritePlan.digest(oldExternal),newExternal)));
            try {
                plan.writeTo(Map.of(SavedWorldWritePlan.Region.containing(CENTER),first,
                        SavedWorldWritePlan.Region.containing(WEST),second),AnvilCompression.DEFLATE,2);
                throw new AssertionError("accepted an unsafe external codec change");
            } catch (IOException expected) {
                require(expected.getMessage().contains("cannot change compression"), "external codec preflight diagnostic");
            }
            unchanged(dir,before);
        }
    }

    private static void keepOldSectorsThroughBatch(Path dir) throws Exception {
        // Pinned Calx test/region.calx: two replacements, neither can use the other's old bytes.
        var a = new ChunkPos(33,-2);
        var b = new ChunkPos(34,-2);
        var c = new ChunkPos(63,-32);
        byte[] small = new byte[10_000];
        for (int i = 0; i < small.length; i++) small[i] = (byte)(97 + i % 7);
        byte[] wide = noise(7, 9000), wider = noise(8, 13000);
        var path = dir.resolve("r.1.-1.mca");
        try (var region = AnvilRegionFile.open(dir,1,-1,false)) {
            region.write(a,small,AnvilCompression.DEFLATE,1000);
            region.write(b,wide,AnvilCompression.STORED,1001);
            // Keep the same one-sector initial layout even with Java's stored-block LZ4 writer.
            region.write(c,small,AnvilCompression.DEFLATE,1002);
            region.write(b,wider,AnvilCompression.GZIP,1003);
            region.write(a,small,AnvilCompression.DEFLATE,1004);
            var old = ByteBuffer.wrap(Files.readAllBytes(path));
            require(old.getInt(a.regionIndex() * 4) == (3 << 8 | 1), "expected replaceable gap");
            require(old.getInt(c.regionIndex() * 4) == (6 << 8 | 1), "original neighbor's sector");
            var plan = new SavedWorldWritePlan(List.of(
                    new SavedWorldWritePlan.Entry(a,SavedWorldWritePlan.digest(small),wide),
                    new SavedWorldWritePlan.Entry(c,SavedWorldWritePlan.digest(small),small)));
            plan.writeTo(Map.of(SavedWorldWritePlan.Region.containing(a),region),AnvilCompression.STORED,1005);
            var published = ByteBuffer.wrap(Files.readAllBytes(path));
            require(published.getInt(a.regionIndex() * 4) == (11 << 8 | 3)
                    && published.getInt(c.regionIndex() * 4) == (14 << 8 | 3)
                    && published.getInt(b.regionIndex() * 4) == (7 << 8 | 4)
                    && published.capacity() == 17 * AnvilRegionFile.SECTOR_BYTES,
                    "old slots held until the complete native batch is published");
            for (int i = 2 * AnvilRegionFile.SECTOR_BYTES; i < 11 * AnvilRegionFile.SECTOR_BYTES; i++)
                require(old.get(i) == published.get(i), "older sectors unchanged before batch releases them");
            require(region.timestamp(a) == 1005 && region.timestamp(c) == 1005 && region.timestamp(b) == 1003,
                    "one timestamp for every batch member and none for the untouched member");
            require(Arrays.equals(region.read(a).orElseThrow(),wide) && Arrays.equals(region.read(c).orElseThrow(),small)
                    && Arrays.equals(region.read(b).orElseThrow(),wider), "both replacements and the untouched slot reopen");
            var next = new ChunkPos(32,-1);
            region.write(next,new byte[]{1,2,3},AnvilCompression.STORED,1006);
            require(ByteBuffer.wrap(Files.readAllBytes(path)).getInt(next.regionIndex() * 4) == (2 << 8 | 1),
                    "old slots are available to the following batch");
        }
    }

    private static byte[] noise(long seed, int n) {
        var bytes = new byte[n];
        for (int i = 0; i < n; i++) {
            seed = seed * 6364136223846793005L + 1442695040888963407L;
            bytes[i] = (byte)(seed >>> 56);
        }
        return bytes;
    }

    private static SavedChunkFeed feed(Path directory) {
        return SavedChunkFeed.vanilla(directory,DIM,(p,b) -> Optional.empty());
    }

    private static void make(Path dir, ChunkPos p, VanillaWorldRegistries registry) throws Exception {
        var blocks = new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,registry.blockStates().size(),0);
        blocks.set(0,0,0,661);
        ChunkNbtDocument doc = ChunkNbtDocument.createFull(p,-4);
        for (int y=-5; y<=-3; y++) {
            var sec = ChunkSectionNbt.create(y).withLight(true,new NibbleLayer(15));
            if (y==-4) {
                sec=sec.withPalette(RuntimePalette.Kind.BLOCK_STATES,registry.blockStates(),blocks);
                var fields=new LinkedHashMap<>(sec.tag().children());
                fields.put("calcite:section",KEEP);
                var container=new LinkedHashMap<>(((CompoundTag)fields.get("block_states")).children());
                container.put("calcite:palette",KEEP);
                fields.put("block_states",new CompoundTag(container));
                sec=new ChunkSectionNbt(new CompoundTag(fields));
            }
            doc=doc.withSection(sec);
        }
        var tags = new LinkedHashMap<>(doc.tag().children());
        tags.put("isLightOn",new ByteTag((byte)1));
        tags.put("calcite:foreign",KEEP);
        if (p.equals(CENTER)) {
            var entity = new CompoundTag(Map.<String,Tag>of("id",new StringTag("minecraft:chest"),
                    "x",new IntTag(-511), "y",new IntTag(-63), "z",new IntTag(1), "Items",new ListTag(0,List.of())));
            tags.put("block_entities",new ListTag(10,List.of(entity)));
        }
        try (var file=AnvilRegionFile.open(dir,p.regionX(),p.regionZ(),false)) {
            doc.withTag(new CompoundTag(tags)).writeTo(file,AnvilCompression.DEFLATE,123);
        }
    }

    private static byte[] readBytes(Path directory, ChunkPos p) throws IOException {
        try (var file = AnvilRegionFile.openReadOnly(directory,p.regionX(),p.regionZ())) {
            return file.read(p).orElseThrow();
        }
    }

    private static Path copy(Path source, Path target) throws IOException {
        Files.createDirectories(target);
        try (var files=Files.list(source)) {
            for (var f : files.toList()) Files.copy(f,target.resolve(f.getFileName()));
        }
        return target;
    }

    private static Map<Path,byte[]> capture(Path directory) throws IOException {
        var result = new LinkedHashMap<Path,byte[]>();
        try (var files=Files.list(directory)) {
            for (var f : files.sorted().toList()) result.put(f.getFileName(),Files.readAllBytes(f));
        }
        return result;
    }

    private static void unchanged(Path directory, Map<Path,byte[]> expected) throws IOException {
        var actual=capture(directory);
        require(actual.keySet().equals(expected.keySet()),"no files or sidecars added");
        for (var e : expected.entrySet()) require(Arrays.equals(e.getValue(), actual.get(e.getKey())),"untouched file "+e.getKey());
    }

    private static final class OpenRegions implements AutoCloseable {
        final Map<SavedWorldWritePlan.Region,AnvilRegionFile> handles=new LinkedHashMap<>();
        OpenRegions(Path dir,SavedWorldWritePlan plan,boolean readOnly) throws IOException {
            try {
                for (var region : plan.chunks().stream().map(SavedWorldWritePlan.Region::containing).distinct().toList()) {
                    var file = readOnly ? AnvilRegionFile.openReadOnly(dir,region.x(),region.z())
                            : AnvilRegionFile.open(dir,region.x(),region.z(),true);
                    handles.put(region,file);
                }
            } catch (IOException failure) {
                try { close(); } catch (IOException closeFailure) { failure.addSuppressed(closeFailure); }
                throw failure;
            }
        }
        @Override public void close() throws IOException {
            IOException failures = null;
            for (var file : handles.values()) try { file.close(); }
            catch (IOException ex) { if (failures == null) failures=ex; else failures.addSuppressed(ex); }
            if (failures != null) throw failures;
        }
    }

    private static void require(boolean ok, String why) { if (!ok) throw new AssertionError(why); }
}
