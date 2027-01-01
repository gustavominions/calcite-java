package calcite.world;

import java.nio.file.*;
import java.util.*;
import java.io.*;

/** Physical native-format journal evidence for the actual stock chest use
 * test. No production mutation or generic journal exposure. */
public final class StockChestSequenceJournalProbe {
    private static final String RNG="data/minecraft/random_sequences.dat";
    public static int pairs(Path logs)throws IOException{
        int count=0;
        try(var files=Files.list(logs)){
            for(var path:files.filter(p->p.getFileName().toString().matches("journal-[0-9]+\\.bin")).toList()){
                var read=RescueJournalFrames.read(Files.readAllBytes(path));
                if(read.problem()!=null||read.torn()!=0)throw new IOException("unexpected incomplete journal");
                for(var batch:read.batches()){
                    var rows=batch.records();
                    if(rows.size()==2&&rows.getLast().key().equals(RNG)&&rows.getFirst().key().startsWith("dimensions/minecraft/the_end/region/"))count++;
                }
            }
        }
        return count;
    }
    public static void exactLatest(Path logs,Path world,byte[] terrain)throws IOException{
        RescueJournalFrames.Batch last=null;
        try(var files=Files.list(logs)){
            for(var path:files.filter(p->p.getFileName().toString().matches("journal-[0-9]+\\.bin")).sorted().toList()){
                var read=RescueJournalFrames.read(Files.readAllBytes(path));
                if(read.problem()!=null||read.torn()!=0)throw new IOException("unexpected incomplete journal");
                for(var batch:read.batches())if(batch.records().size()==2&&batch.records().getLast().key().equals(RNG)&&
                        batch.records().getFirst().key().startsWith("dimensions/minecraft/the_end/region/"))last=batch;
            }
        }
        if(last==null)throw new IOException("missing paired frame");
        var raw=last.records().getFirst().payload();
        if(raw.length<5||raw[4]!=2||!Arrays.equals(AnvilCompression.DEFLATE.decompress(Arrays.copyOfRange(raw,5,raw.length)),terrain)||
                !Arrays.equals(last.records().getLast().payload(),Files.readAllBytes(world.resolve(RNG))))
            throw new IOException("paired frame differs from physical files");
    }
    /** Real process cutoff after durable paired frame or terrain force,
     * before the RNG file and menu can be exposed. */
    public static void haltAt(SavedWorldStart owner,Path logs,boolean written,int code)throws IOException{
        owner.observeOrdinaryRegionFence((phase,file)->{
            if(phase==(written?SavedWorldStart.OrdinaryRegionFencePhase.SYNCED:SavedWorldStart.OrdinaryRegionFencePhase.JOURNALED)&&pairs(logs)>0)
                Runtime.getRuntime().halt(code);
        });
    }
}
