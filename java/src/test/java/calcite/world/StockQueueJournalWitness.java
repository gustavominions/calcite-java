package calcite.world;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;

/** Test-only witness on the actual ordinary saved-region lane and active
 * source journal. Installation precedes the real online storage owner. */
public final class StockQueueJournalWitness {
    private final Path logs;
    private final Path region;
    private List<ChunkPos> source=List.of();
    private byte[] original;
    private long tick;
    private AnvilRegionFile held;
    private List<byte[]> rows=List.of();
    private int phases;
    private boolean armed;
    public StockQueueJournalWitness(SavedWorldStart owner,Path logs,Path region)throws IOException{
        this.logs=logs;this.region=region;
        owner.observeOrdinaryRegionFence(this::observe);
    }
    public void arm(List<ChunkPos> positions,long tick)throws IOException{
        if(positions.size()!=4||phases!=0)throw new AssertionError("invalid actual queue source roster");
        source=List.copyOf(positions);this.tick=tick;armed=true;
        original=Files.readAllBytes(region.resolve(positions.getFirst().regionFilename()));
    }
    private String key(ChunkPos pos){return "dimensions/minecraft/overworld/region/c."+pos.x()+"."+pos.z()+".chunk";}
    private List<byte[]> journal()throws IOException{
        var matching=new ArrayList<RescueJournalFrames.Batch>();
        try(var files=Files.list(logs)){
            for(var path:files.filter(p->p.getFileName().toString().matches("journal-[0-9]+\\.bin")).toList()){
                var parsed=RescueJournalFrames.read(Files.readAllBytes(path));
                if(parsed.problem()!=null||parsed.torn()!=0)throw new AssertionError("incomplete active native queue source");
                for(var batch:parsed.batches())if(batch.tick()==tick&&batch.records().stream().anyMatch(r->
                        r.tick()==tick&&r.key().equals(key(source.getFirst()))))matching.add(batch);
            }
        }
        if(matching.size()!=1)throw new AssertionError("native full queue source absent "+matching.size());
        var batch=matching.getFirst();
        if(batch.records().size()!=source.size())throw new AssertionError("not one exact queue batch");
        var exact=new ArrayList<byte[]>();
        for(int i=0;i<source.size();i++){
            var row=batch.records().get(i);if(row.tick()!=tick||!row.key().equals(key(source.get(i))))
                throw new AssertionError("native queue source order differs");
            exact.add(row.payload());
        }
        return List.copyOf(exact);
    }
    private void observe(SavedWorldStart.OrdinaryRegionFencePhase phase,AnvilRegionFile file)throws IOException{
        if(!armed||phases==3)return;
        if(phase.ordinal()!=phases)throw new AssertionError("out-of-order physical queue fence");
        var exact=journal();
        if(phase==SavedWorldStart.OrdinaryRegionFencePhase.JOURNALED){
            if(file.late()||!Arrays.equals(original,Files.readAllBytes(region.resolve(source.getFirst().regionFilename()))))
                throw new AssertionError("queue intent was not durable before body");
            held=file;rows=exact;
        }else{
            if(file!=held||file.late()!=(phase==SavedWorldStart.OrdinaryRegionFencePhase.WRITTEN))
                throw new AssertionError("queue fence not on same retained descriptor");
            for(int i=0;i<source.size();i++)if(!Arrays.equals(rows.get(i),exact.get(i))
                    ||!Arrays.equals(rows.get(i),file.readJournalRecord(source.get(i)).orElseThrow()))
                throw new AssertionError("queue native intent/held file differs");
        }
        phases++;
    }
    public void verified()throws IOException{
        if(phases!=3)throw new AssertionError("actual queue group did not complete three phases: "+phases);
        try(var file=AnvilRegionFile.openReadOnly(region,source.getFirst().regionX(),source.getFirst().regionZ())){
            for(int i=0;i<source.size();i++)if(!Arrays.equals(rows.get(i),file.readJournalRecord(source.get(i)).orElseThrow()))
                throw new AssertionError("queue completed physical receipt differs");
        }
    }
}
