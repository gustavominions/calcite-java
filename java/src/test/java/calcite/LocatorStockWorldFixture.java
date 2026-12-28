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
    public static PreparedCohortService.TicketedWorldFactory configuredFactory(Path assets,PinnedVanillaRegistrySnapshot registry,
            LiveBlockPublications publications,TickRate rate,calcite.config.OrderedProperties properties)throws IOException{
        var factory=new OnlineWorldFactory(assets,registry,publications,(where,edit)->{},rate::runs,true);
        factory.stockScheduling(calcite.config.StockSchedulingSettings.here(properties,false));
        factory.stockChunkRate(calcite.config.StockChunkSendSettings.load(properties));
        return factory;
    }
    public static PreparedCohortService.TicketedWorldFactory recordingFactory(Path assets,PinnedVanillaRegistrySnapshot registry,
            LiveBlockPublications publications,TickRate rate,calcite.runtime.ReplayInputTape tape)throws IOException{
        var factory=new OnlineWorldFactory(assets,registry,publications,(where,edit)->{},rate::runs,true);
        factory.withReplaySeeds(tape);return factory;
    }
}
