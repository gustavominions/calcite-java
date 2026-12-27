package calcite.runtime;

import java.nio.charset.StandardCharsets;
import java.util.*;

/** Exact native sleepers_needed arithmetic including signed wrap and f32 boundaries. */
public final class StockSleepQuorumTest {
    public static void main(String[] args)throws Exception{
        var rows=new ArrayList<String>();
        for(int active:new int[]{0,1,2,3,4,5,7,8,27,31,32,63,64,127,128,255,256,511,512,1024})
            for(int percent:new int[]{0,1,2,33,34,49,50,51,66,67,99,100,101,150,1000,16777215,16777216,16777217,1000000000,2147483647})
                rows.add(active+"|"+percent+"|"+PreparedCohortService.stockSleepersNeeded(active,percent));
        try(var fixture=Objects.requireNonNull(StockSleepQuorumTest.class.getResourceAsStream("/wire/stock-sleep-quorum-779.tsv"))){
            var expected=new String(fixture.readAllBytes(),StandardCharsets.US_ASCII).lines().toList();
            if(!rows.equals(expected))throw new AssertionError("native sleeper quorum differs");
        }
        System.out.println("native stock sleepers_needed: "+rows.size()+" rows exact, rounding/wrapping/f32 and 0..100+ quota");
    }
}
