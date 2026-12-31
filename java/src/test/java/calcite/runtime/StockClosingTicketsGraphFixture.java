package calcite.runtime;

import calcite.game.ChunkTickets;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** Existing actual physical owner/active graph, no new ticket or
 * generated chunk for the terminal serialization receipt. */
public final class StockClosingTicketsGraphFixture {
    private StockClosingTicketsGraphFixture(){}
    public record Cut(SavedWorldStart.StockTicketSave writer,
                      Map<Long,Long> timers,ChunkTickets.ClosingPersistentSnapshot snapshot){}
    private static final class Immediate extends java.util.concurrent.AbstractExecutorService{
        public void execute(Runnable task){task.run();}
        public void shutdown(){}
        public List<Runnable> shutdownNow(){return List.of();}
        public boolean isShutdown(){return false;}
        public boolean isTerminated(){return false;}
        public boolean awaitTermination(long duration,TimeUnit unit){return false;}
    }
    public static Cut close(SavedWorldStart save,Path world,String dimension,boolean age)throws IOException{
        var file=world.resolve("data/minecraft/world_gen_settings.dat");
        var doc=NbtCodec.readNamed(AnvilCompression.GZIP.decompress(Files.readAllBytes(file)),NbtCodec.DEFAULT_LIMITS);
        var gen=(CompoundTag)((CompoundTag)doc.tag()).children().get("data");
        var store=save.openStockChunkStorage(dimension,gen,SavedChunkTicks.stockOwner(),FreshStockLighting::project);
        var input=save.prepareStockChunkTickets(dimension);
        var loaded=TicketSavedData.stockTickets(input.data());
        var writer=TicketSavedData.portalSave(input,loaded).orElseThrow();
        var bounds=save.realms().stream().filter(r->r.name().equals(dimension)).findFirst().orElseThrow().bounds();
        try(var level=new TicketedStockLevel(2,2,store,p->{throw new AssertionError("closing ticket fixture requested new generation");},
                new Immediate(),bounds.hasSky(),SavedChunkTicks.stockOwner(),()->0L,bounds)){
            level.restoreTickets(loaded.tickets());
            if(age){
                TicketedStockReadinessTest.install(level,new ChunkPos(0,0));
                level.ageTickets(true); // existing stock ready-owner countdown only
            }
            var timers=level.portalTicketTimers();var placement=level.regionPlacement(0);var full=Set.copyOf(level.fullDemand());
            var candidate=level.ordinaryClosingPersistentSnapshot().orElseThrow();
            if(!timers.equals(level.portalTicketTimers())||!placement.equals(level.regionPlacement(0))||!full.equals(Set.copyOf(level.fullDemand())))
                throw new AssertionError("detached terminal snapshot altered actual graph");
            // Same actual source owner as ordinary shutdown; no new holder
            // or ticket is requested during projection or store drain.
            return new Cut(writer,timers,candidate);
        }
    }
}
