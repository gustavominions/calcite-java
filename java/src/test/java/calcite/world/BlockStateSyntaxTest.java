package calcite.world;

import java.util.Map;

public final class BlockStateSyntaxTest {
    private BlockStateSyntaxTest() {}

    public static void main(String[] args) {
        var registries = VanillaWorldRegistries.v26_4_1();
        int n = registries.blockStates().size();
        for (int state = 0; state < n; state++) {
            String command = registries.commandText(state);
            var parsed = BlockStateSyntax.parse(registries, command, false);
            check(parsed.state() == state && parsed.cursor() == command.length(), "command round trip " + state);
            String nbt = BlockStateSyntax.encodeFull(registries, state);
            check(BlockStateSyntax.decodePalette(registries, nbt) == state, "full palette round trip " + state);
        }
        var intProperty = BlockStateSyntax.parse(registries, "note_block[note=+07]", false);
        check(intProperty.given().equals(Map.of("note", "7")), "integer property normalization");
        check(BlockStateSyntax.parse(registries, ":stone tail", false).cursor() == 6, "empty namespace defaults");
        var quoted = BlockStateSyntax.parse(registries, "oak_stairs[\"facing\"='east']", false);
        check(quoted.given().equals(Map.of("facing", "east")), "quoted command syntax");
        var nested = BlockStateSyntax.parse(registries, "chest{Z:[I;3,2],A:{count:2b,name:'x'}}tail", true);
        check(nested.cursor() == 38 && nested.blockEntitySnbt().equals("{A:{count:2b,name:\"x\"},Z:[I;3,2]}"),
                "nested block entity SNBT and remaining input");
        var array = BlockStateSyntax.parse(registries, "chest{Y:[B;1b,2b],X:[L;4L]}", true);
        check(array.blockEntitySnbt().equals("{X:[L;4L],Y:[B;1B,2B]}"), "typed array rendering");
        var invalid = BlockStateOracle.run(Map.of("op", "parse", "input", "foo/bar:x", "nbt", true));
        check(invalid.equals(Map.of("exception", "CommandSyntaxException", "error", "Invalid ID at position 0: <--[HERE]")),
                "native identifier error contract");
        var invalidSnbt = BlockStateOracle.run(Map.of("op", "parse", "input", "chest{Items:[}", "nbt", true));
        check(invalidSnbt.equals(Map.of("exception", "CommandSyntaxException", "error",
                "Expected literal B at position 13: ...st{Items:[<--[HERE]")), "farther SNBT error cursor");
        check(BlockStateSyntax.decodePalette(registries, "{Name:\"minecraft:stone\"}") == 0,
                "legacy palette keys do not enter new codec");
        System.out.println("Block state syntax: " + n + " command and full-palette round trips, native cursor and NBT vectors");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
