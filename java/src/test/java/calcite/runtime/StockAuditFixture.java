package calcite.runtime;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import java.nio.file.Path;
import java.io.IOException;
/** Test-only entry to the private proof runner. */
public final class StockAuditFixture {
    public static ReplayDriver.Report run(Path log,Path privateWorld,PinnedVanillaRegistrySnapshot registry,ReplayDriver.Factory factory)throws IOException{
        return ReplayDriver.runStockAudit(log,privateWorld,registry,factory);
    }
}
