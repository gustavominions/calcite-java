package calcite.world;

import calcite.plugin.wasm.ChicoryEndpoint;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HexFormat;

/** Runs the very same encrypted TCP assertions using a bounded real Wasm module. */
public final class ChicorySlashCommandsTcpFixture {
    public static void main(String[] args)throws Exception{
        var wasm=HexFormat.of().parseHex(Files.readString(Path.of("fixtures/slash-commands.hex")).replaceAll("\\s",""));
        StockSlashCommandsTcpTest.run(ChicoryEndpoint.module("slashfixture",wasm));
    }
}
