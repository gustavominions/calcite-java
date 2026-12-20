package calcite.plugin;

import java.io.IOException;
import java.nio.file.Path;

/** ServiceLoader boundary for optional, explicitly selected ABI runtimes. */
public interface CalciteV1BackendProvider {
    boolean supports(String kind);

    /** Prepare a backend for an operator-approved file. Opening occurs on the cohort owner. */
    CalciteV1PluginRuntime.Factory factory(String id, Path file, long features) throws IOException;
}
