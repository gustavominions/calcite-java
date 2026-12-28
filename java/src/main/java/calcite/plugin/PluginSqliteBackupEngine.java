package calcite.plugin;

import java.io.IOException;
import java.nio.file.Path;
import java.util.function.BooleanSupplier;

/** Explicit operator-owned database backup backend, not a guest SQL interface.
 * Source and empty destination are chosen by PluginHost, never a guest. */
@FunctionalInterface
public interface PluginSqliteBackupEngine {
    /** The owner is the only issuer; the optional backend receives no
     * caller-selected source/destination path. */
    final class Request {
        private final Path source,destination;
        private final BooleanSupplier cancelled;
        Request(Path source,Path destination,BooleanSupplier cancelled){
            this.source=source;this.destination=destination;this.cancelled=cancelled;
        }
        public Path source(){return source;}
        public Path destination(){return destination;}
        public BooleanSupplier cancelled(){return cancelled;}
    }
    void copy(Request request)throws IOException;
}
