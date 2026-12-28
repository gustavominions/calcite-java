package calcite.runtime;

import calcite.wire.NbtCodec.*;
import java.util.*;

/** Immutable saved tag membership for already admitted stock bodies. A malformed
 * tag field is not a known absence; an empty test does not inspect the field. */
final class StockSelectorTags {
    private static final StockSelectorTags EMPTY=new StockSelectorTags(Set.of()),INVALID=new StockSelectorTags(null);
    private final Set<String> tags;
    private StockSelectorTags(Set<String> tags){this.tags=tags;}
    static StockSelectorTags read(CompoundTag body){
        var raw=body.children().get("Tags");
        if(raw==null)return EMPTY;
        if(!(raw instanceof ListTag list)||list.elements().size()>1024)return INVALID;
        if(list.elements().isEmpty())return EMPTY;
        var tags=new HashSet<String>();
        for(var entry:list.elements()){
            if(!(entry instanceof StringTag text))return INVALID;
            tags.add(text.value());
        }
        return new StockSelectorTags(Set.copyOf(tags));
    }
    static final class Tests {
        private final String[] names;
        private final boolean[] inverted;
        private final java.util.function.Predicate<UUID> scoreboard;
        Tests(List<String> values){this(values,null);}
        Tests(List<String> values,java.util.function.Predicate<UUID> scoreboard){
            this.scoreboard=scoreboard;
            names=new String[values.size()];inverted=new boolean[names.length];
            for(int i=0;i<names.length;i++){
                String t=values.get(i);inverted[i]=t.startsWith("!");names[i]=inverted[i]?t.substring(1):t;
            }
        }
        int match(StockSelectorTags body,UUID uuid){
            int result=match(body);return result==1&&scoreboard!=null&&!scoreboard.test(uuid)?0:result;
        }
        int match(StockSelectorTags body){
            if(names.length==0)return 1;
            if(body.tags==null)return -1;
            for(int i=0;i<names.length;i++)
                if((names[i].isEmpty()?body.tags.isEmpty():body.tags.contains(names[i]))==inverted[i])return 0;
            return 1;
        }
    }
}
