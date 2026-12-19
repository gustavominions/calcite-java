package calcite.oracle;

import calcite.world.EnvironmentOracle;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

public final class TextSyntaxOracleTest {
    public static void main(String[] args) throws Exception {
        if (args.length != 1) {
            System.err.println("SKIP: provide the verified 26.4.1 bundle");
            System.exit(77);
        }
        var assets=EnvironmentOracle.open(Path.of(args[0]),true);
        var part="Failed to parse either. First: ";
        check(assets,"{\"type\":\"selector\",\"selector\":\"@e[limit=0]\"}",
                "Invalid selector component: @e[limit=0]: Limit must be at least 1 at position 9: @e[limit=<--[HERE]");
        check(assets,"{\"selector\":\"@x\"}","No matching codec found");
        check(assets,"{\"type\":\"nbt\",\"nbt\":\"a b\",\"storage\":\"x\"}",
                "Invalid NBT path: a b: Trailing data found 'a[ b]'");
        check(assets,"{\"type\":\"nbt\",\"nbt\":\"x\",\"source\":\"block\",\"block\":\"~ ^ ~\"}",
                "Invalid coordinates path: ~ ^ ~: Cannot mix world and local coordinates (everything must either use ^ or not)"
                        +" at position 2: ~ <--[HERE]");
        check(assets,"{\"type\":\"nbt\",\"nbt\":\"x\",\"block\":\"~ ^ ~\"}","No matching codec found");
        check(assets,"{\"type\":\"nbt\",\"nbt\":\"x\",\"source\":\"entity\",\"entity\":\"@x\"}",
                "Invalid selector component: @x: Unknown selector type '@x' at position 1: @<--[HERE]");
        check(assets,"{\"type\":\"selector\",\"selector\":\"@e[limit=0]\",\"separator\":5}",
                part+part+"Not a string: 5; Second: Not a json array: 5; Second: Not a JSON object: 5;"
                        +" Invalid selector component: @e[limit=0]: Limit must be at least 1 at position 9: @e[limit=<--[HERE]");
        var valid=run(assets,"{\"selector\":\"@e\"}");
        if(!valid.output().get("plain").equals("@e")||valid.blobs().size()!=1) throw new AssertionError(valid);
        try {
            run(assets,"{\"type\":\"selector\",\"selector\":\"@x\",\"click_event\":{}}");
            throw new AssertionError("non-passive input accepted");
        } catch(UnsupportedOperationException expected) { }
        System.out.println("passive text syntax: seven errors, one valid selector, one unsupported action");
    }

    private static void check(EnvironmentOracle assets,String json,String problem) throws Exception {
        String part="Failed to parse either. First: ";
        String expected=part+part+"Not a string: "+json+"; Second: Not a json array: "+json+"; Second: "+problem;
        var result=run(assets,json);
        if(!result.output().equals(Map.of("error",expected))||!result.blobs().isEmpty()) throw new AssertionError(result);
    }

    private static TextLiteralOracle.Result run(EnvironmentOracle assets,String json) throws Exception {
        return TextLiteralOracle.run(Map.of("json",json),List.of(),assets.language(),assets.componentJson());
    }
}
