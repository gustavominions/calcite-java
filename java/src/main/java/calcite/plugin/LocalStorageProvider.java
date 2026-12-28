package calcite.plugin;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Optional;

/** Optional trusted local Java SPI implemented by an already-loaded CalcitePlugin.
 * Not a guest registration, default capability, or native ABI advertisement. A host lends
 * only its existing exact pinned provider directory, with no host file import authority.
 */
public interface LocalStorageProvider extends CalcitePlugin {
    record Claim(String target,int format) {}
    Optional<Claim> localStorageClaim(String target);
    /** Read-only cold owner: the provider must not mutate its physical records in this session. */
    Reader openLocalStorageReader(Path directory,Claim claim)throws IOException;
    /** Separate explicit opt-in. Existing providers remain read-only. The host lends only
     * mutations already in its current durable journal, never a guest filesystem grant. */
    default Reader openLocalStorageWriter(Path directory,Claim claim)throws IOException{
        throw new IOException("local provider has not opted into journaled writes");
    }
    /** Local byte-wire reader only, with no reference to the game's host or guest import dispatcher. */
    interface Reader extends AutoCloseable {
        byte[] invoke(byte[] request)throws IOException;
        @Override void close()throws IOException;
    }
}
