package calcite.runtime;

import calcite.game.BlockPos;
import calcite.wire.NbtCodec.*;
import calcite.world.ChunkNbtDocument;
import calcite.world.ChunkPos;
import calcite.world.SavedRandomSequences;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;

/** A specific already admitted ordinary pending chest, its exact current
 * physical replacement and observed receiver queue images in one MCA.
 * A zero-seed chest includes its actual named sequence preview. Only the
 * owner package can mint this cut; it does not lend RNG or publish storage. */
public final class StockPendingChestSequenceCut {
    record Column(ChunkNbtDocument before,ChunkNbtDocument after){}
    private final List<Column> columns;
    private final SavedRandomSequences.StockChestPreview<?> sequence;
    StockPendingChestSequenceCut(BlockPos pos,StockPendingChestPreparation.Result prepared,ChunkNbtDocument after){
        this(pos,prepared,List.of(new Column(prepared.before(),after)));
    }
    StockPendingChestSequenceCut(BlockPos pos,StockPendingChestPreparation.Result prepared,List<Column> columns){
        this.columns=List.copyOf(columns);sequence=prepared.sequence();
        if(columns.isEmpty()||columns.size()>3||columns.size()==1&&sequence==null||
                columns.getFirst().before()!=prepared.before())throw new IllegalArgumentException("foreign stock chest column cut");
        var first=columns.getFirst();var before=first.before();var after=first.after();
        var source=before.stockBlockEntityAt(pos).orElseThrow();
        var row=after.stockBlockEntityAt(pos).orElseThrow();
        if(sequence!=null&&(!new StringTag(sequence.name()).equals(source.children().get("LootTable"))||
                source.children().containsKey("LootTableSeed")&&!new LongTag(0).equals(source.children().get("LootTableSeed")))||
                sequence==null&&(!(source.children().get("LootTableSeed") instanceof LongTag seed)||seed.value()==0)||
                row.children().containsKey("LootTable")||row.children().containsKey("LootTableSeed")||
                !(row.children().get("Items") instanceof ListTag)||!row.equals(prepared.after().stockBlockEntityAt(pos).orElseThrow()))
            throw new IllegalArgumentException("foreign stock pending chest preview");
        var seen=new HashSet<ChunkPos>();
        for(var column:columns){
            var at=column.before().position();
            if(!seen.add(at)||!at.equals(column.after().position())||at.regionX()!=before.position().regionX()||at.regionZ()!=before.position().regionZ())
                throw new IllegalArgumentException("foreign cross-region chest source");
            // A receiver-only column may change no terrain or block entity
            // field, only its exact ordinary queue/clock image.
            if(column!=first&&!withoutQueues(column.before()).equals(withoutQueues(column.after())))
                throw new IllegalArgumentException("receiver column contains other mutation");
        }
    }
    public SavedRandomSequences.StockChestPreview<?> sequence(){return sequence;}
    private static LinkedHashMap<String,Tag> withoutQueues(ChunkNbtDocument doc){
        var fields=new LinkedHashMap<>(doc.tag().children());
        for(var key:List.of("LastUpdate","InhabitedTime","block_ticks","fluid_ticks"))fields.remove(key);
        return fields;
    }
    /** Only the physical holder supplies LastUpdate/InhabitedTime. */
    public boolean matches(List<TicketedStockChunks.Storage.SaveRequest> requests)throws java.io.IOException{
        if(requests.size()!=columns.size()||sequence!=null&&!sequence.current())return false;
        for(int i=0;i<columns.size();i++){
            var column=columns.get(i);var request=requests.get(i);
            var before=column.before();var after=column.after();
            if(request.expected()!=before||!request.position().equals(before.position())||
                    !request.position().equals(after.position())||!request.permit().get()||
                    !java.util.Arrays.equals(request.updated().withTag(after.tag()).bytes(),after.bytes()))return false;
            var intended=new LinkedHashMap<>(after.tag().children());var actual=new LinkedHashMap<>(request.updated().tag().children());
            for(var key:List.of("LastUpdate","InhabitedTime")){intended.remove(key);actual.remove(key);}
            if(!intended.equals(actual))return false;
        }
        return true;
    }
    public boolean matches(TicketedStockChunks.Storage.SaveRequest request)throws java.io.IOException{return matches(List.of(request));}
}
