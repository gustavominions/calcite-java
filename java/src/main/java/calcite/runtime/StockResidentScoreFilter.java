package calcite.runtime;

import java.util.*;

/** Native non-player selector scoreboard predicates. No mutation or selection
 * target is exposed, and a missing score never means a stored zero. */
record StockResidentScoreFilter(String team,boolean inverted,Map<String,Range> scores){
    record Range(Integer lo,Integer hi){
        Range{if(lo!=null&&hi!=null&&lo>hi)throw new IllegalArgumentException("inverted score range");}
        boolean matches(int value){return (lo==null||value>=lo)&&(hi==null||value<=hi);}
        static Range parse(String text){
            int at=text.indexOf("..");
            if(at<0){int n=number(text);return new Range(n,n);}
            String a=text.substring(0,at),b=text.substring(at+2);
            if(a.isEmpty()&&b.isEmpty())throw new IllegalArgumentException("empty score range");
            return new Range(a.isEmpty()?null:number(a),b.isEmpty()?null:number(b));
        }
        private static int number(String text){if(!text.matches("-?[0-9]+"))throw new IllegalArgumentException("score");return Integer.parseInt(text);}
    }
    StockResidentScoreFilter{scores=Map.copyOf(scores);}
    boolean active(){return team!=null||!scores.isEmpty();}
    static Map<String,Range> parseScores(String text){
        if(!text.startsWith("{")||!text.endsWith("}"))throw new IllegalArgumentException("scores");
        var out=new LinkedHashMap<String,Range>();String body=text.substring(1,text.length()-1);
        if(body.isBlank())return Map.of();
        for(String entry:body.split(",",-1)){
            var pair=entry.split("=",-1);
            if(pair.length!=2||!pair[0].trim().matches("[a-zA-Z0-9_.+-]+")||out.putIfAbsent(pair[0].trim(),Range.parse(pair[1].trim()))!=null)
                throw new IllegalArgumentException("score objective");
        }
        return out;
    }
}
