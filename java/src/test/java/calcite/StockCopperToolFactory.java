package calcite;

import calcite.runtime.LiveBlockPublications;
import calcite.runtime.PreparedCohortService;
import calcite.runtime.TickRate;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.world.LiveChunkEditor;
import java.nio.file.Path;
import java.io.IOException;
import java.util.function.BiConsumer;

/** Actual stock factory with a recorded outward physical edit sink. */
public final class StockCopperToolFactory {
    public static PreparedCohortService.TicketedWorldFactory create(Path assets,PinnedVanillaRegistrySnapshot registry,
            LiveBlockPublications publications,TickRate rate,BiConsumer<String,LiveChunkEditor.Edit> edits)throws IOException{
        return new OnlineWorldFactory(assets,registry,publications,edits,rate::runs,true,false,dimension->7241L);
    }
}
