package calcite.oracle;

import calcite.data.JsonReader;
import calcite.world.EnvironmentOracle;
import calcite.world.BundledJsonTree.Decoding;

import java.nio.file.Path;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

public final class TextSurrogateOracleTest {
    public static void main(String[] args)throws Exception{
        literal("\\uD83D","�","080003efbfbd");
        literal("\\uDE00","�","080003efbfbd");
        literal("\\uD83D\\uDE00","😀","080006eda0bdedb880");
        literal("\\uD83Da\\uDE00","�a�","080007efbfbd61efbfbd");
        literal("\\\\uD83D","\\uD83D","0800065c7544383344");
        try {
            JsonReader.parseDocument("\"\\uD83D\"");
            throw new AssertionError("saved documents must still reject an unpaired surrogate");
        } catch(IllegalArgumentException invalid) {
            if(!invalid.getMessage().contains("surrogate"))throw invalid;
        }
        if(args.length > 0) {
            var assets=EnvironmentOracle.open(Path.of(args[0]),true);
            calx(assets);
            bundled(assets,"\\uD83D","?","080003eda0bd");
            bundled(assets,"\\uDE00","?","080003edb880");
            bundled(assets,"\\uD83D\\uDE00","😀","080006eda0bdedb880");
            bundled(assets,"\\uD83Da\\uDE00","?a?","080007eda0bd61edb880");
            bundled(assets,"\\\\uD83D","\\uD83D","0800065c7544383344");
        }
        System.out.println("detached text preserves NBT units and projects UTF-8 output");
    }

    private static void calx(EnvironmentOracle assets)throws Exception {
        bundled(assets,"\\uD83D","�","080003efbfbd",Decoding.CALX_UTF8);
        bundled(assets,"\\uDE00","�","080003efbfbd",Decoding.CALX_UTF8);
        bundled(assets,"\\uD83D\\uDE00","😀","080006eda0bdedb880",Decoding.CALX_UTF8);
        bundled(assets,"\\uD83Da\\uDE00","�a�","080007efbfbd61efbfbd",Decoding.CALX_UTF8);
        bundled(assets,"\\\\uD83D","\\uD83D","0800065c7544383344",Decoding.CALX_UTF8);
        var data=assets.componentJson().read("{'\\uD83D':1,'\\uDE00':2,'\\uD83D':3,'nested':['x\\uDE00']}",Decoding.CALX_UTF8);
        if(!data.value().equals(Map.of("�",new JsonReader.NumberToken("3"),"nested",List.of("x�"))))
            throw new AssertionError("keys must be converted in source order before deduplication");
    }

    private static void bundled(EnvironmentOracle assets,String escaped,String plain,String wire)throws Exception {
        bundled(assets,escaped,plain,wire,Decoding.VANILLA_UTF16);
    }

    private static void bundled(EnvironmentOracle assets,String escaped,String plain,String wire,Decoding decoding)throws Exception {
        var result=TextLiteralOracle.run(Map.of("json","{\"text\":\""+escaped+"\"}"),List.of(),
                assets.language(),assets.componentJson(),decoding);
        if(!result.output().equals(Map.of("plain",plain,"json",Json.stringifyStableComponent(plain)))
                ||result.blobs().size()!=1||!HexFormat.of().formatHex(result.blobs().getFirst()).equals(wire))
            throw new AssertionError("unexpected bundled Unicode text projection: "+escaped);
    }

    private static void literal(String escaped,String plain,String wire)throws Exception{
        var result=TextLiteralOracle.run(Map.of("json","{\"text\":\""+escaped+"\"}"),List.of());
        if(!result.output().equals(Map.of("plain",plain,"json",Json.stringifyStableComponent(plain)))
                ||result.blobs().size()!=1||!HexFormat.of().formatHex(result.blobs().getFirst()).equals(wire))
            throw new AssertionError("unexpected Unicode text projection: "+escaped);
    }
}
