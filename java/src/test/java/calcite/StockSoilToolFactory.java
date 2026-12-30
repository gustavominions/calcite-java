package calcite;

import calcite.runtime.LiveBlockPublications;
import calcite.runtime.PreparedCohortService;
import calcite.runtime.TickRate;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import java.nio.file.Path;
import java.io.IOException;

/** Actual production stock factory with independent level entropy pinned for the native witness. */
public final class StockSoilToolFactory {
    public static PreparedCohortService.TicketedWorldFactory create(Path assets,PinnedVanillaRegistrySnapshot registry,
            LiveBlockPublications publications,TickRate rate)throws IOException{
        return new OnlineWorldFactory(assets,registry,publications,(where,edit)->{},rate::runs,true,false,dimension->7241L);
    }
}
