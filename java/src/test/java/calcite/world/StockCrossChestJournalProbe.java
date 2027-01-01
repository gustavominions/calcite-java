package calcite.world;

import java.nio.file.*;
import java.util.*;
import java.io.*;

/** Exact one-frame physical evidence for already-held three columns of
 * the one MCA. No production journal/target admission. */
public final class StockCrossChestJournalProbe {
    public static final List<ChunkPos> COLUMNS=List.of(new ChunkPos(0,0),new ChunkPos(1,0),new ChunkPos(0,1));
    private static final String RNG="data/minecraft/random_sequences.dat";
    private static List<String> keys(boolean sequence){
        var out=new ArrayList<String>();
        for(var at:COLUMNS)out.add("dimensions/minecraft/the_end/region/c."+at.x()+"."+at.z()+".chunk");
        if(sequence)out.add(RNG);
        return out;
    }
    private static List<RescueJournalFrames.Batch> cuts(Path logs,boolean sequence)throws IOException{
        var out=new ArrayList<RescueJournalFrames.Batch>();
        try(var files=Files.list(logs)){
            for(var f:files.filter(p->p.getFileName().toString().matches("journal-[0-9]+\\.bin")).sorted().toList()){
                var read=RescueJournalFrames.read(Files.readAllBytes(f));if(read.problem()!=null||read.torn()!=0)throw new IOException("unexpected journal corruption");
                for(var batch:read.batches())if(batch.records().stream().map(RescueJournalFrames.Record::key).toList().equals(keys(sequence)))out.add(batch);
            }
        }
        return out;
    }
    public static int count(Path logs,boolean sequence)throws IOException{return cuts(logs,sequence).size();}
    public static void exact(Path logs,Path world,Map<ChunkPos,byte[]> physical,boolean sequence)throws IOException{
        var rows=cuts(logs,sequence).getLast().records();
        for(int i=0;i<COLUMNS.size();i++){
            var raw=rows.get(i).payload();
            if(raw.length<5||raw[4]!=2||!Arrays.equals(AnvilCompression.DEFLATE.decompress(Arrays.copyOfRange(raw,5,raw.length)),physical.get(COLUMNS.get(i))))
                throw new IOException("physical chest receiver row differs from one journal frame");
        }
        if(sequence&&!Arrays.equals(rows.getLast().payload(),Files.readAllBytes(world.resolve(RNG))))throw new IOException("physical sequence differs from group frame");
    }
    public static void haltAt(SavedWorldStart owner,Path logs,boolean sequence,boolean written,int code)throws IOException{
        owner.observeOrdinaryRegionFence((phase,file)->{
            if(phase==(written?SavedWorldStart.OrdinaryRegionFencePhase.SYNCED:SavedWorldStart.OrdinaryRegionFencePhase.JOURNALED)&&count(logs,sequence)>0)
                Runtime.getRuntime().halt(code);
        });
    }
}
