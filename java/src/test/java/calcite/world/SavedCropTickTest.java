package calcite.world;

import calcite.wire.NbtCodec.ByteTag;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.PlayBlockActionPackets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public final class SavedCropTickTest {
    private static final BlockPos CROP = new BlockPos(8, -60, 8);
    private static final ChunkPos CENTER = CROP.chunk();
    private static final ChunkSectionNbt.Registry REGISTRY = VanillaWorldRegistries.v26_4_1().blockStates();

    // tools/native/crop_tick.calx: crop age moisture crowd sky block seed active state result raw_seed
    private static final String VECTORS = """
            wheat 0 7 0 15 0 1 true 6867 6868 205723924636679
            wheat 6 7 1 15 0 1 true 6873 6874 205723924636679
            wheat 7 7 0 15 0 1 false 6874 6874 25214903916
            wheat 0 7 0 8 0 1 true 6867 6867 25214903916
            wheat 0 7 0 8 9 1 true 6867 6868 205723924636679
            wheat 0 0 0 15 0 2 true 6867 6867 205799569348430
            wheat 0 0 0 15 0 9 true 6867 6868 205522205405343
            wheat 0 7 2 15 0 1 true 6867 6867 205723924636679
            wheat 0 7 3 15 0 1 true 6867 6867 205723924636679
            wheat 0 7 4 15 0 1 true 6867 6868 205723924636679
            wheat 0 -1 0 15 0 8 true 6867 6867 205547420309260
            carrots 5 7 0 15 0 1 true 12820 12821 205723924636679
            potatoes 6 0 0 15 0 9 true 12829 12830 205522205405343
            beetroots 0 7 0 15 0 0 true 17617 17617 205749139540596
            beetroots 2 7 0 15 0 2 true 17619 17620 82578161320001
            beetroots 2 7 0 8 0 1 true 17619 17619 205723924636679
            beetroots 3 7 0 15 0 1 false 17620 17620 25214903916
            torchflower_crop 0 7 0 15 0 2 true 17603 17604 82578161320001
            torchflower_crop 1 7 0 15 0 2 true 17604 3815 82578161320001
            """;

    public static void main(String[] args) throws Exception {
        var base = Files.createTempDirectory("calcite-crops");
        try {
            int index = 0;
            for (String line : VECTORS.strip().lines().toList()) {
                check(base.resolve(Integer.toString(index++)), line.split(" "));
            }
            assert index == 19;
        } finally {
            try (var files = Files.walk(base)) {
                for (var file : files.sorted(Comparator.reverseOrder()).toList()) Files.delete(file);
            }
        }
        System.out.println("Saved crop ticks: 19 pinned native state and RNG matches; edits encoded and reopened");
    }

    private static void check(Path dir, String[] trial) throws Exception {
        var crop = trial[0];
        int age = Integer.parseInt(trial[1]), moisture = Integer.parseInt(trial[2]), crowd = Integer.parseInt(trial[3]);
        int sky = Integer.parseInt(trial[4]), block = Integer.parseInt(trial[5]);
        long seed = Long.parseLong(trial[6]);
        int before = Integer.parseInt(trial[8]), after = Integer.parseInt(trial[9]);
        long endingSeed = Long.parseLong(trial[10]);
        assert before == property(crop, "age", age);
        prepare(dir, crop, before, moisture, crowd, sky, block);

        var feed = SavedChunkFeed.vanilla(dir, new SavedChunkFeed.Dimension(-64, 24, true),
                (chunk, entity) -> Optional.empty());
        var world = SavedLightingWorld.open(feed, CENTER).orElseThrow();
        assert world.blockState(CROP) == before;
        assert world.lightValue(true, CROP) == sky;
        assert world.lightValue(false, CROP) == block;
        var random = new WorldgenRandom.Legacy(seed);
        try {
            world.tickCrop(new BlockPos(16, -60, 8), random);
            throw new AssertionError("ticked another owner's column");
        } catch (IllegalArgumentException outside) {
            assert random.rawSeed() == new WorldgenRandom.Legacy(seed).rawSeed();
        }
        var edit = world.tickCrop(CROP, random);
        assert random.rawSeed() == endingSeed : String.join(" ", trial);
        assert world.blockState(CROP) == after : String.join(" ", trial);

        var save = world.prepareSave();
        if (before != after) {
            var changed = edit.orElseThrow();
            assert changed.previousState() == before;
            var message = PlayBlockActionPackets.readResponse(PlayBlockActionPackets.writeResponse(changed.block()));
            assert message.equals(new PlayBlockActionPackets.Update(CROP.pack(), after));
            assert save.chunks().equals(List.of(CENTER));
            try (var region = AnvilRegionFile.open(dir, CENTER.regionX(), CENTER.regionZ(), true)) {
                save.writeTo(Map.of(SavedWorldWritePlan.Region.containing(CENTER), region), AnvilCompression.DEFLATE, 5);
            }
        } else assert edit.isEmpty() && save.chunks().isEmpty();
        var reopened = SavedLightingWorld.open(feed, CENTER).orElseThrow();
        assert reopened.blockState(CROP) == after;
    }

    private static void prepare(Path dir, String crop, int before, int moisture, int crowd, int sky, int light) throws Exception {
        var blocks = new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES, REGISTRY.size(), 0);
        int below = moisture >= 0 ? property("farmland", "moisture", moisture)
                : REGISTRY.decode(new StringTag("minecraft:grass_block"));
        for (int x = 7; x <= 9; x++) for (int z = 7; z <= 9; z++) blocks.set(x, 3, z, below);
        blocks.set(8, 4, 8, before);
        if (crowd == 1 || crowd == 2 || crowd == 4) blocks.set(7, 4, 8, property(crop, "age", 0));
        if (crowd == 2) blocks.set(8, 4, 9, property(crop, "age", 0));
        if (crowd == 3) blocks.set(9, 4, 9, property(crop, "age", 0));
        if (crowd == 4) blocks.set(9, 4, 9, property("carrots", "age", 0));
        var section = ChunkSectionNbt.create(-4)
                .withPalette(RuntimePalette.Kind.BLOCK_STATES, REGISTRY, blocks)
                .withLight(true, new NibbleLayer(sky)).withLight(false, new NibbleLayer(light));
        for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) {
            var pos = new ChunkPos(x, z);
            var doc = ChunkNbtDocument.createFull(pos, -4);
            if (pos.equals(CENTER)) doc = doc.withSection(section);
            var root = new LinkedHashMap<>(doc.tag().children());
            root.put("isLightOn", new ByteTag((byte)1));
            try (var anvil = AnvilRegionFile.open(dir, pos.regionX(), pos.regionZ(), true)) {
                doc.withTag(new CompoundTag(root)).writeTo(anvil, AnvilCompression.DEFLATE, 0);
            }
        }
    }

    private static int property(String block, String property, int value) {
        return REGISTRY.decode(new CompoundTag(Map.of("id", new StringTag("minecraft:" + block),
                "properties", new CompoundTag(Map.of(property, new StringTag(Integer.toString(value)))))));
    }
}
