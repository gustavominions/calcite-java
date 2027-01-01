package calcite.runtime;

import calcite.game.BlockPos;
import calcite.wire.NbtCodec.*;
import calcite.world.ChunkNbtDocument;
import calcite.world.SavedRandomSequences;
import java.util.LinkedHashMap;
import java.util.List;

/** A specific already admitted ordinary pending chest, its exact current
 * physical replacement (including any accepted same-column tick image),
 * and the actual named sequence's immutable preview. Only the owner package
 * can mint this cut. It neither lends the sequence nor publishes storage. */
public final class StockPendingChestSequenceCut {
    private final ChunkNbtDocument before,after;
    private final SavedRandomSequences.StockChestPreview<?> sequence;
    StockPendingChestSequenceCut(BlockPos pos,StockPendingChestPreparation.Result prepared,ChunkNbtDocument after){
        before=prepared.before();this.after=after;sequence=java.util.Objects.requireNonNull(prepared.sequence());
        var source=before.stockBlockEntityAt(pos).orElseThrow();
        var row=after.stockBlockEntityAt(pos).orElseThrow();
        if(!new StringTag(sequence.name()).equals(source.children().get("LootTable"))||
                source.children().containsKey("LootTableSeed")&&!new LongTag(0).equals(source.children().get("LootTableSeed"))||
                row.children().containsKey("LootTable")||row.children().containsKey("LootTableSeed")||
                !(row.children().get("Items") instanceof ListTag))
            throw new IllegalArgumentException("foreign stock chest sequence preview");
    }
    public SavedRandomSequences.StockChestPreview<?> sequence(){return sequence;}
    /** The ordinary live holder supplies LastUpdate and InhabitedTime.
     * Every other field, including all saved pending/accepted queues and
     * block-entity contents, must still be the exact chosen replacement. */
    public boolean matches(TicketedStockChunks.Storage.SaveRequest request)throws java.io.IOException{
        if(request.expected()!=before||!request.position().equals(before.position())||
                !request.position().equals(after.position())||!request.permit().get()||
                !sequence.current()||!java.util.Arrays.equals(request.updated().withTag(after.tag()).bytes(),after.bytes()))return false;
        var intended=new LinkedHashMap<>(after.tag().children());var actual=new LinkedHashMap<>(request.updated().tag().children());
        for(var key:List.of("LastUpdate","InhabitedTime")){intended.remove(key);actual.remove(key);}
        return intended.equals(actual);
    }
}
