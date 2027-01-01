package fixture.sessionreload;
import calcite.plugin.*;
public final class FailingRecordsPlugin implements CalcitePlugin {
    @Override public void onLoad(PluginContext c) throws Exception {
        c.write(PluginDataKey.global(PluginDataKey.Lifetime.SESSION,"count"),new byte[]{99});
        throw new java.io.IOException("intentional failed replacement");
    }
}
