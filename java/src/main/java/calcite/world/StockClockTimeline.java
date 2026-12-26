package calcite.world;

import calcite.data.JsonReader.NumberToken;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Verified vanilla ClockTimeline projection; signed remainder/division are Java's, not floorMod. */
public record StockClockTimeline(String name,String clock,Integer period) {
    public StockClockTimeline{
        if(name==null||clock==null||period!=null&&period<=0)throw new IllegalArgumentException("invalid stock timeline");
    }
    public long currentTicks(long total){return period==null?total:total%period;}
    public int periodCount(long total){return period==null?0:(int)(total/period);}

    static List<StockClockTimeline> read(Map<String,Map<?,?>> timelines)throws IOException{
        var result=new ArrayList<StockClockTimeline>();
        for(String id:timelines.keySet().stream().sorted().toList()){
            var fields=timelines.get(id);
            if(!(fields.get("clock") instanceof String clock))throw new IOException("stock timeline clock missing");
            Object number=fields.get("period_ticks");
            Integer period=null;
            if(number!=null){
                try{
                    if(number instanceof NumberToken token)period=Integer.parseInt(token.text());
                    else if(number instanceof Long n)period=Math.toIntExact(n);
                    else if(number instanceof Integer n)period=n;
                    else throw new IOException("stock timeline period is not an integer");
                }catch(ArithmeticException|NumberFormatException invalid){throw new IOException("invalid stock timeline period",invalid);}
            }
            result.add(new StockClockTimeline(id,clock,period));
        }
        return List.copyOf(result);
    }
}
