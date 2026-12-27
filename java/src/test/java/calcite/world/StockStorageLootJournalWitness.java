package calcite.world;

import java.nio.file.*;
import java.util.*;

/** Inspect physical committed command-storage journal receipts for the runtime mining fixture. */
public final class StockStorageLootJournalWitness {
    private StockStorageLootJournalWitness(){}
    public static void verify(Path logs,Path saved,int expected)throws Exception{
        verifyKey(logs,saved,"data/lent/command_storage.dat",expected);
    }
    public static void verifyKey(Path logs,Path saved,String key,int expected)throws Exception{
        var records=new ArrayList<RescueJournalFrames.Record>();
        try(var files=Files.list(logs)){
            for(Path journal:files.filter(f->f.getFileName().toString().matches("journal-[0-9]+\\.bin")).sorted().toList()){
                var frames=RescueJournalFrames.read(Files.readAllBytes(journal));
                if(frames.problem()!=null||frames.torn()!=0)throw new AssertionError("storage journal unreadable");
                for(var batch:frames.batches())for(var record:batch.records())
                    if(record.key().equals(key))records.add(record);
            }
        }
        if(records.size()!=expected||!Arrays.equals(records.getLast().payload(),Files.readAllBytes(saved)))
            throw new AssertionError("storage receipt count or latest payload differs: "+records.size());
    }
}
