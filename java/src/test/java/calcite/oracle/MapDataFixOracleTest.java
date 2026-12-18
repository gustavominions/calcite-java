package calcite.oracle;

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.Named;
import calcite.world.SavedMapMigration;

import java.util.List;
import java.util.Map;

public final class MapDataFixOracleTest {
    public static void main(String[] args) throws Exception {
        String old = """
                {DataVersion:3807,data:{banners:[{Pos:{X:4294967298L,Y:60.75d,Z:-3s,unused:5},Color:"blue",Name:'{"text":"dock","bold":"true"}'}],
                frames:[{Pos:{X:-4,Y:63,Z:1},Rotation:90,EntityId:11}],previous:1}}
                """;
        check(old, "3807", """
                {DataVersion:3807,data:{banners:[{color:"blue",name:{bold:1b,text:"dock"},pos:[I;2,60,-3]}],frames:[{entity_id:11,pos:[I;-4,63,1],rotation:90}],previous:1}}
                """);
        check(old, "3808", """
                {DataVersion:3807,data:{banners:[{color:"blue",name:{bold:1b,text:"dock"},pos:{X:4294967298L,Y:60.75d,Z:-3s,unused:5}}],frames:[{entity_id:11,pos:[I;-4,63,1],rotation:90}],previous:1}}
                """);
        check("{DataVersion:2500,data:{dimension:-1.2d,colors:[B;1],frames:5}}", "2500",
                "{DataVersion:2500,data:{colors:[B;1B],dimension:\"minecraft:the_nether\",frames:[]}}");
        check("{data:{frames:[{Pos:{X:1,Y:2},Rotation:45},8],banners:[{Pos:{X:1,Y:2,Z:3},Color:\"red\"},\"raw\"]}}",
                "3806", "{data:{banners:[{color:\"red\",pos:{X:1,Y:2,Z:3}},\"raw\"],frames:[{pos:{X:1,Y:2},rotation:45},8]}}");
        refuse("{data:{dimension:-1}}", "2537");
        refuse("{data:{banners:[{Pos:{X:0,Y:1,Z:2}}]}}", "3813");
        refuse("{data:{banners:[{name:{text:\"x\",bold:\"true\"}}]}}", "4292");
        refuse("{data:{banners:[{name:{text:\"x\",hover_event:{action:\"show_item\",id:\"stone\"}}}]}}", "4291");

        var parsed = SavedDataFixOracle.decode(input(old, "3807"), List.of());
        var bytes = NbtCodec.writeNamed(new Named("", parsed.root()));
        var read = (CompoundTag)NbtCodec.readNamed(bytes, NbtCodec.DEFAULT_LIMITS).tag();
        var fixed = SavedMapMigration.upgrade(read, parsed.version(), label -> ScoreboardLabelFix.upgrade(label, 3807, false));
        var written = NbtCodec.writeNamed(new Named("", fixed));
        if (!read.equals(parsed.root()) || !NbtCodec.readNamed(written, NbtCodec.DEFAULT_LIMITS).tag().equals(fixed)
                || written.length == 0 || fixed.equals(read)) throw new AssertionError("typed map NBT migration did not round-trip");
        System.out.println("Map datafix: numeric dimensions, marker positions and names, legacy labels and binary NBT round-trip");
    }

    private static void check(String source, String version, String target) {
        var actual = MapDataFixOracle.run(input(source, version), List.of());
        if (!Map.of("snbt", target.strip()).equals(actual)) throw new AssertionError("expected " + target + ", got " + actual);
    }

    private static void refuse(String source, String version) {
        try {
            MapDataFixOracle.run(input(source, version), List.of());
            throw new AssertionError("accepted outside the map datafix slice: " + source + " at " + version);
        } catch (UnsupportedOperationException expected) { }
    }

    private static Map<String, Object> input(String snbt, String version) {
        return Map.of("type", "saved_data_map_data", "snbt", snbt, "version", version);
    }
}
