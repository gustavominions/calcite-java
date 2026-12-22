package calcite.world;

import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public final class UpstreamSaveGuardsTest {
    private static final ChunkPos POS = new ChunkPos(0,0);
    private static final SavedChunkFeed.Dimension BOUNDS = new SavedChunkFeed.Dimension(0,1,false);

    public static void main(String[] args) throws Exception {
        Path dir = Files.createTempDirectory("chunk-save-guards");
        try {
            emptySaves(dir);
            corruptSections(dir);
            liveRetrogen();
        } finally {
            try (var paths = Files.walk(dir)) {
                for (var p : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(p);
            }
        }
        System.out.println("UpstreamSaveGuardsTest: four codecs, five corrupt sections, live retrogen");
    }

    private static void emptySaves(Path dir) throws Exception {
        var old = new byte[]{10,0,0,0};
        var second = new ChunkPos(1,0);
        try (var region = AnvilRegionFile.open(dir,0,0,true)) {
            region.write(POS,old,AnvilCompression.STORED,35);
            var before = Files.readAllBytes(dir.resolve(POS.regionFilename()));
            for (var codec : AnvilCompression.values()) {
                var empty = codec.compress(new byte[0]);
                assert codec.emptySave(empty);
                assert !codec.emptySave(codec.compress(old));
                assert !codec.emptySave(new byte[]{1,2,3});
                if (codec != AnvilCompression.STORED) {
                    var suffix = Arrays.copyOf(empty, empty.length+3);
                    suffix[suffix.length-1]=71;
                    assert codec.emptySave(suffix) : codec;
                }
                refuse(() -> region.writePreflightCompressed(POS,empty,codec,36));
                refuse(() -> region.writePreflightBatch(List.of(
                        new AnvilRegionFile.EncodedChunk(second,codec.compress(old)),
                        new AnvilRegionFile.EncodedChunk(POS,empty)),codec,36));
                refuse(() -> region.write(POS,new byte[0],codec,36));
                assert !region.hasChunk(second);
                assert Arrays.equals(region.read(POS).orElseThrow(),old) && region.timestamp(POS)==35;
                assert Arrays.equals(before, Files.readAllBytes(dir.resolve(POS.regionFilename())));
            }
        }
    }

    private static void corruptSections(Path dir) throws Exception {
        var feed = SavedChunkFeed.vanilla(dir,BOUNDS,(chunk,tag)->Optional.empty());
        String[][] fields = {
                {"block_states","air","stone"}, {"biomes","plains","desert"},
                {"biomes","plains","desert","forest"}, {"noise_biomes","plains","desert"},
                {"noise_biomes","plains","desert","forest"}};
        long[][] words = { new long[256], null, new long[128], null, new long[2] };
        words[0][0]=2; words[2][127]=3L<<62; words[4][1]=3L<<62;
        for(int i=0;i<fields.length;i++) {
            var names=Arrays.stream(fields[i]).skip(1).<Tag>map(StringTag::new).toList();
            var container=new HashMap<String,Tag>();
            container.put("palette",new ListTag(8,names));
            if(words[i]!=null)container.put("data",new LongArrayTag(words[i]));
            var section=new ChunkSectionNbt(new CompoundTag(Map.of("Y",new ByteTag((byte)0),
                    fields[i][0],new CompoundTag(container))));
            var doc=ChunkNbtDocument.createFull(POS,0).withSection(section);
            var root=new HashMap<>(doc.tag().children());
            root.put("isLightOn",new ByteTag((byte)1));
            doc=doc.withTag(new CompoundTag(root));
            try(var region=AnvilRegionFile.open(dir,0,0,false)) { doc.writeTo(region,AnvilCompression.DEFLATE,40+i); }
            var before=Files.readAllBytes(dir.resolve(POS.regionFilename()));
            refuse(()->feed.read(POS));
            assert Arrays.equals(before,Files.readAllBytes(dir.resolve(POS.regionFilename())));
        }
        // Selection needn't inspect padding: 64 real noise biome slots at 3 bits use just one slot in word four.
        var six=List.<Tag>of(new StringTag("plains"),new StringTag("desert"),new StringTag("forest"),
                new StringTag("ocean"),new StringTag("river"),new StringTag("beach"));
        var valid=new ChunkSectionNbt(new CompoundTag(Map.of("Y",new ByteTag((byte)0),"noise_biomes",
                new CompoundTag(Map.of("palette",new ListTag(8,six),"data",new LongArrayTag(new long[]{0,0,0,~7L}))))));
        valid.validatePalette(RuntimePalette.Kind.NOISE_BIOMES,VanillaWorldRegistries.v26_4_1().biomes());
    }

    private static void liveRetrogen() throws Exception {
        var doc=ChunkNbtDocument.createFull(POS,0);
        var root=new HashMap<>(doc.tag().children());
        root.put("status",new StringTag("minecraft:noise_biomes"));
        root.put("isLightOn",new ByteTag((byte)1));
        var retro=new HashMap<String,Tag>();
        retro.put("target_status",new StringTag("full"));
        retro.put("statuses_to_rerun",new ListTag(8,List.of(new StringTag("biomes"))));
        retro.put("has_below_zero_retrogen", new DoubleTag(-0.0));
        root.put("retrogen",new CompoundTag(retro));
        assert LegacyBiomeRetrogen.finish(doc.withTag(new CompoundTag(root)),BOUNDS,1).isPresent();
        retro.put("has_below_zero_retrogen",new FloatTag(0.5f));
        root.put("retrogen",new CompoundTag(retro));
        assert LegacyBiomeRetrogen.finish(doc.withTag(new CompoundTag(root)),BOUNDS,1).isEmpty();
        retro.put("statuses_to_rerun",new ListTag(8,List.of(new StringTag("terrain"),new StringTag("features"))));
        root.put("retrogen",new CompoundTag(retro));
        assert LegacyProtoCompletion.supported(doc.withTag(new CompoundTag(root)));
    }

    @FunctionalInterface private interface IO { void run() throws IOException; }
    private static void refuse(IO io) throws IOException {
        try {io.run();throw new AssertionError("accepted invalid data");}
        catch(IOException expected) {}
    }
}
