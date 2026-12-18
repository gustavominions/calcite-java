package calcite.oracle;

import calcite.wire.NbtCodec.ByteTag;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.LongTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.NbtCodec.Tag;
import calcite.world.LegacyWorldgenSettings;

import java.util.List;
import java.util.Map;
import java.util.Set;

public final class LegacyWorldgenDataFixOracleTest {
    public static void main(String[] args) {
        var noise = migrate("{DataVersion:2549,RandomSeed:-9223372036854775808L,generatorName:\"LaRgEbIoMeS\","
                + "MapFeatures:0d,BonusChest:0.5f,unused:9}", "2549");
        check(new LongTag(Long.MIN_VALUE), field(noise, "seed"));
        check(new ByteTag((byte)0), field(noise, "generate_features"));
        check(new ByteTag((byte)1), field(noise, "bonus_chest"));
        check(Set.of("seed", "dimensions", "generate_features", "bonus_chest"), noise.children().keySet());
        check(new StringTag("minecraft:large_biomes"), field(noise, "dimensions", "minecraft:overworld", "generator", "settings"));
        check(new StringTag("minecraft:overworld"), field(noise, "dimensions", "minecraft:overworld", "generator", "biome_source", "preset"));
        check(new LongTag(Long.MIN_VALUE), field(noise, "dimensions", "minecraft:the_nether", "generator", "biome_source", "seed"));
        check(new StringTag("minecraft:the_end"), field(noise, "dimensions", "minecraft:the_end", "generator", "biome_source", "type"));
        var custom = migrate("{RandomSeed:3.7d,generatorName:\"customized\",generatorOptions:\"old\",legacy_custom_options:\"keep\"}", "2230");
        check(new LongTag(3), field(custom, "seed"));
        check(new StringTag("keep"), field(custom, "legacy_custom_options"));
        var debug = migrate("{generatorName:\"DEBUG_ALL_BLOCK_STATES\"}", "1519");
        check(new CompoundTag(Map.of("type", new StringTag("minecraft:debug"))),
                field(debug, "dimensions", "minecraft:overworld", "generator"));

        refuse("{generatorName:\"flat\"}", "2230");
        refuse("{generatorName:\"buffet\"}", "2230");
        refuse("{dimensions:{}}", "2230");
        refuse("{seed:0L}", "2230");
        refuse("{}", "1518");
        refuse("{}", "2550");
        System.out.println("Legacy world presets: three typed dimensions, historic seeds and flags, bounded scope");
    }

    private static Object field(CompoundTag root, String... names) {
        Tag value = root;
        for (String name : names) value = ((CompoundTag)value).children().get(name);
        return value;
    }

    private static void check(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError("expected " + expected + ", got " + actual);
    }

    private static CompoundTag migrate(String snbt, String version) {
        var input = Map.<String, Object>of("type", "world_gen_settings", "snbt", snbt, "version", version);
        var decoded = SavedDataFixOracle.decode(input, List.of());
        return LegacyWorldgenSettings.upgrade(decoded.root(), decoded.version());
    }

    private static void refuse(String snbt, String version) {
        try {
            migrate(snbt, version);
            throw new AssertionError("accepted an unsupported legacy world: " + snbt + " at " + version);
        } catch (UnsupportedOperationException expected) { }
    }
}
