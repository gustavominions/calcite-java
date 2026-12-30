package calcite.world;

import java.nio.file.*;
import java.util.zip.GZIPOutputStream;

/** Regenerate the bounded saved post-process table from pinned feature facts. */
public final class GenerateSavedPostJoinFacts {
    public static void main(String[] args)throws Exception{
        var facts=StockFluidFacts.open(Path.of(args[0]));
        byte[] raw=SavedPostJoinFacts.generate(facts);
        if(args[1].equals("--check")){
            if(!java.util.Arrays.equals(raw,SavedPostJoinFacts.snapshot()))throw new AssertionError("pinned saved join table differs");
            System.out.println(raw.length+" exact stock saved join fact bytes");
            return;
        }
        try(var out=new GZIPOutputStream(Files.newOutputStream(Path.of(args[1])))){out.write(raw);}
    }
}
