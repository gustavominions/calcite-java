package calcite.plugin.wasm;

import calcite.plugin.CohortPluginProvider;
import calcite.runtime.PreparedCohortService;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

/** ServiceLoader entry for explicitly selected WebAssembly modules. */
public final class ChicoryCohortProvider implements CohortPluginProvider {
    @Override public PreparedCohortService.AfterTick wrap(List<Module> modules, Path dataRoot,
            PreparedCohortService.AfterTick next) throws IOException {
        var loaded = new ArrayList<ChicoryPluginHost.Module>();
        var ids = new HashSet<String>();
        for (var module : modules) {
            if (!ids.add(module.id())) throw new IOException("duplicate WebAssembly plugin ID");
            try (var input = Files.newInputStream(module.file())) {
                byte[] bytes = input.readNBytes(GeneralWasmProfile.MAX_BYTES + 1);
                if (bytes.length > GeneralWasmProfile.MAX_BYTES) throw new IOException("WebAssembly plugin exceeds size limit");
                loaded.add(new ChicoryPluginHost.Module(module.id(), bytes, module.capabilities(), module.features()));
            }
        }
        return new ChicoryCohortRuntime(loaded, dataRoot, next);
    }
}
