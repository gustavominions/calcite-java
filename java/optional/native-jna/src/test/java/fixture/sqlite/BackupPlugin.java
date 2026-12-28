package fixture.sqlite;

import calcite.plugin.CalcitePlugin;
import calcite.plugin.PluginContext;

/** No guest SQL operation; trusted host's fixed database is prepared by fixture. */
public final class BackupPlugin implements CalcitePlugin {
    @Override public void onLoad(PluginContext context){}
}
