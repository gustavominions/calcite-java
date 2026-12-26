package calcite.world;

import calcite.data.JsonReader.NumberToken;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

/** A marker from the authenticated stock timeline registry, CAL-165/D314. */
public record StockTimeMarker(String clock,String name,int ticks,Integer period,boolean shown) {
    public StockTimeMarker{
        if(clock==null||name==null||period!=null&&period<=0)throw new IllegalArgumentException("invalid stock marker");
    }
    public boolean occursAt(long total){return period==null?total==ticks:total%period==ticks;}
    public long resolveTo(long total){
        if(period==null)return ticks;
        long duration=(long)ticks-total%period;
        return total+(duration>0?duration:period+duration);
    }

    static List<StockTimeMarker> read(Map<String,Map<?,?>> timelines)throws IOException{
        var result=new ArrayList<StockTimeMarker>();
        var seen=new HashSet<List<String>>();
        for(var timeline:timelines.keySet().stream().sorted().toList()){
            var fields=timelines.get(timeline);
            if(!(fields.get("time_markers") instanceof Map<?,?> rows))continue;
            if(!(fields.get("clock") instanceof String clock))throw new IOException("stock time marker clock missing");
            Integer period=fields.get("period_ticks")==null?null:integer(fields.get("period_ticks"));
            for(var entry:rows.entrySet()){
                if(!(entry.getKey() instanceof String name))throw new IOException("stock time marker name missing");
                Object value=entry.getValue();
                var object=value instanceof Map<?,?> map?map:null;
                int ticks=integer(object==null?value:object.get("ticks"));
                boolean shown=object!=null&&Boolean.TRUE.equals(object.get("show_in_commands"));
                if(!seen.add(List.of(clock,name)))throw new IOException("duplicate stock time marker");
                result.add(new StockTimeMarker(clock,name,ticks,period,shown));
            }
        }
        return List.copyOf(result);
    }
    private static int integer(Object value)throws IOException{
        try{
            if(value instanceof NumberToken token)return Integer.parseInt(token.text());
            if(value instanceof Long n)return Math.toIntExact(n);
            if(value instanceof Integer n)return n;
        }catch(ArithmeticException|NumberFormatException invalid){throw new IOException("invalid stock marker ticks",invalid);}
        throw new IOException("stock marker missing integer ticks");
    }
}
