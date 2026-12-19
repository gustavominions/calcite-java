package calcite.plugin;

import calcite.runtime.PreparedCohortService;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;

/** Optional runtime provider for operator-approved Calcite ABI modules. */
public interface CohortPluginProvider {
    record Module(String id, Path file, long capabilities, long features) {
        public Module { Objects.requireNonNull(id); Objects.requireNonNull(file); }
    }

    PreparedCohortService.AfterTick wrap(List<Module> modules, Path dataRoot,
                                         PreparedCohortService.AfterTick next) throws IOException;
}
