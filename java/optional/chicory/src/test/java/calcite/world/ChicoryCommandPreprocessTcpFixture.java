package calcite.world;
import calcite.plugin.wasm.ChicoryEndpoint;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HexFormat;
public final class ChicoryCommandPreprocessTcpFixture{
    public static void main(String[] args)throws Exception{
        var wasm=HexFormat.of().parseHex(Files.readString(Path.of("fixtures/command-preprocess.hex")).replaceAll("\\s",""));
        StockCommandPreprocessTcpTest.run(ChicoryEndpoint.module("editor",wasm));
    }
}
