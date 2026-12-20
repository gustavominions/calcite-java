package calcite.plugin;

import java.io.IOException;
import java.nio.file.Path;

/** Native files are admitted only through the operator's explicit native-plugin selection. */
public final class NativeBackendProvider implements CalciteV1BackendProvider {
    @Override public boolean supports(String kind) { return "native".equals(kind); }

    @Override public CalciteV1PluginRuntime.Factory factory(String id, Path file, long features) throws IOException {
        Path real = file.toRealPath();
        return () -> NativePluginBridge.open(real, true, features);
    }
}
