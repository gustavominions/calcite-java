package calcite.world;

import calcite.runtime.StockStopwatchCommand;
import calcite.wire.PacketReader;
import calcite.wire.PlayCommandSuggestions;
import java.nio.file.*;
import java.util.*;

/** Actual saved stopwatch owner; the original stock completion cap is after ordering. */
public final class StockStopwatchSuggestionCapTest {
    public static void main(String[] args)throws Exception {
        var root=Files.createTempDirectory("stopwatch-suggestion-cap");
        try {
            SavedWorldStartTest.setUp(root);
            try(var save=SavedWorldStart.open(root)) {
                var watches=save.prepareStockStopwatches();
                watches.handedMillis(1000);
                for(int n=1004;n>=0;n--)
                    if(!watches.create("test:watch/"+String.format(Locale.ROOT,"%04d",n)))
                        throw new AssertionError("duplicate fixture stopwatch");
                var owner=Optional.of(watches);
                var request=new PlayCommandSuggestions.Request(57,"/stopwatch query ");
                var response=StockStopwatchCommand.suggestions(request,2,owner).orElseThrow();
                var expected=watches.ids().stream().sorted().limit(1000).toList();
                if(response.start()!=17||response.length()!=0||!response.suggestions().equals(expected)||expected.size()!=1000)
                    throw new AssertionError("stopwatch cap/order");
                var reader=new PacketReader(response.encode());
                if(reader.varInt()!=PlayCommandSuggestions.RESPONSE||reader.varInt()!=57||
                        reader.varInt()!=17||reader.varInt()!=0||reader.varInt()!=1000)
                    throw new AssertionError("stopwatch response header");
                for(String name:expected)if(!reader.string(32767).equals(name)||reader.bool())
                    throw new AssertionError("stopwatch response body");
                reader.finish();
                var empty=StockStopwatchCommand.suggestions(new PlayCommandSuggestions.Request(58,"/stopwatch query missing"),2,owner).orElseThrow();
                if(empty.start()!=0||empty.length()!=0||!empty.suggestions().isEmpty())throw new AssertionError("empty native range");
                if(StockStopwatchCommand.suggestions(request,1,owner).isPresent()||
                        StockStopwatchCommand.suggestions(new PlayCommandSuggestions.Request(59,"/stopwatch create "),2,owner).isPresent())
                    throw new AssertionError("stopwatch eligibility changed");
                if(watches.ids().size()!=1005)throw new AssertionError("completion mutated watches");
            }
            System.out.println("Saved stopwatch owner: 1005 IDs, cap 1000, packet and empty range passed");
        } finally{
            try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}
        }
    }
}
