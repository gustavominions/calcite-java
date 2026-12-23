package calcite.world;
import calcite.plugin.wasm.ChicoryEndpoint;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HexFormat;
public final class ChicoryPluginSuggestionsTcpFixture{
    public static void main(String[] args)throws Exception{
        var wasm=HexFormat.of().parseHex(Files.readString(Path.of("fixtures/plugin-suggestions.hex")).replaceAll("\\s",""));
        StockPluginSuggestionsTcpTest.run(ChicoryEndpoint.module("suggest",wasm));
    }
}
