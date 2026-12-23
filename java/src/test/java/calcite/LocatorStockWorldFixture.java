package calcite;

import calcite.runtime.LiveBlockPublications;
import calcite.runtime.PreparedCohortService;
import calcite.runtime.TickRate;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import java.nio.file.Path;
import java.io.IOException;

/** Expose the actual stock factory to the encrypted world fixture without a public server. */
public final class LocatorStockWorldFixture {
    public static PreparedCohortService.TicketedWorldFactory factory(Path assets,PinnedVanillaRegistrySnapshot registry,
            LiveBlockPublications publications,TickRate rate)throws IOException{
        return new OnlineWorldFactory(assets,registry,publications,(where,edit)->{},rate::runs,true);
    }
}
