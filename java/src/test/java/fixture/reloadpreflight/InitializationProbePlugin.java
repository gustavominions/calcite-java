package fixture.reloadpreflight;
import calcite.plugin.*;
import java.nio.file.*;

public final class InitializationProbePlugin implements CalcitePlugin {
    static {mark("init");}
    public InitializationProbePlugin(){mark("ctor");}
    private static void mark(String label){
        try{Files.writeString(Path.of(System.getProperty("calcite.reload.fixture.marker")),label+"\n",
                StandardOpenOption.CREATE,StandardOpenOption.APPEND);}
        catch(java.io.IOException failure){throw new java.io.UncheckedIOException(failure);}
    }
    @Override public void onLoad(PluginContext c)throws Exception{
        mark("load");
        throw new java.io.IOException("intentional activation failure");
    }
}
