package calcite.plugin;

/** Trusted JVM extension, discovered via META-INF/services/calcite.plugin.CalcitePlugin.
 * This SPI is not the native or WebAssembly calcite_v1 ABI. */
public interface CalcitePlugin {
    void onLoad(PluginContext context) throws Exception;

    default void onUnload(PluginContext context) throws Exception {}
}
