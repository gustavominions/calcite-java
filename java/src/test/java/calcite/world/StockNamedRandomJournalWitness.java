package calcite.world;

import java.nio.file.*;
import java.util.*;

/** Exact ordered receipts from the existing rescue journal, for the named-random callback test. */
public final class StockNamedRandomJournalWitness {
    private StockNamedRandomJournalWitness(){}
    public static List<byte[]> receipts(Path logs,String key)throws Exception{
        var records=new ArrayList<byte[]>();
        try(var files=Files.list(logs)){
            var journals=files.filter(f->f.getFileName().toString().matches("journal-[0-9]+\\.bin"))
                    .sorted(Comparator.comparingLong(f->Long.parseLong(f.getFileName().toString().split("[-.]")[1]))).toList();
            for(var journal:journals){
                var frames=RescueJournalFrames.read(Files.readAllBytes(journal));
                if(frames.problem()!=null||frames.torn()!=0)throw new AssertionError("unreadable journal");
                for(var batch:frames.batches())for(var record:batch.records())if(record.key().equals(key))records.add(record.payload());
            }
        }
        return List.copyOf(records);
    }
}
