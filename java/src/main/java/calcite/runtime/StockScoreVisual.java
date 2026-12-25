package calcite.runtime;

import calcite.wire.NbtCodec.*;
import calcite.world.CommandSnbtPrefix;
import java.util.HashMap;
import java.util.List;
import java.util.Set;

/** Static stock scoreboard number formats. No selector resolution or events. */
final class StockScoreVisual {
    private static final List<String> STYLE=List.of("color","bold","italic","underlined","strikethrough","obfuscated");
    private static final Set<String> ALLOWED=Set.copyOf(STYLE);
    private StockScoreVisual(){}
    static Tag format(StockCommandInput input){
        if(!input.more())return null;
        String kind=input.take();
        var fields=new HashMap<String,Tag>();
        switch(kind){
            case "blank"->{}
            case "fixed"->fields.put("value",StockTeamText.read(input.take()));
            case "styled"->{
                String raw=input.take();
                var parsed=CommandSnbtPrefix.read(raw,0).orElseThrow(()->new IllegalArgumentException("invalid number style"));
                if(parsed.translation()!=null||parsed.end()!=raw.length()||
                        !(parsed.value() instanceof CompoundTag style)||!ALLOWED.containsAll(style.children().keySet()))
                    throw new IllegalArgumentException("unsupported number style");
                var component=new HashMap<>(style.children());
                component.put("text",new StringTag(""));
                Tag canonical=StockTeamText.canonical(new CompoundTag(component));
                if(canonical instanceof CompoundTag c)
                    for(String field:STYLE)if(c.children().containsKey(field))fields.put(field,c.children().get(field));
            }
            default->throw new IllegalArgumentException("unknown number format");
        }
        fields.put("type",new StringTag("minecraft:"+kind));
        return new CompoundTag(fields);
    }
}
