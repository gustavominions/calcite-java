package calcite.runtime;

import calcite.plugin.PluginEvent;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Native state_notice coalescing for the trusted local Java SPI only.
 * The SPI uses names rather than guest ABI handles; numeric fields/cause match native.
 * The caller supplies rows before and after explicit accepted owner changes, not the passage of time. */
public final class StockStateNotices {
    public record Row(long time,int weather,int difficulty,boolean pvp,boolean spawning,boolean timeRunning){
        long field(int field){return switch(field){
            case 0->time;case 1->weather;case 2->difficulty;case 3->pvp?1:0;case 4->spawning?1:0;
            case 5->timeRunning?1:0;default->throw new IllegalArgumentException("unknown state field");
        };}
    }
    private record Key(String name,int field){}
    private record Change(int cause,Object before,Object after){}
    private final Map<Key,Change> pending=new LinkedHashMap<>();
    private void note(Key key,Object before,Object after,int cause){
        if(before.equals(after))return;
        var old=pending.get(key);
        if(old!=null){
            if(old.before.equals(after)){pending.remove(key);return;}
            before=old.before;
        }
        pending.put(key,new Change(cause,before,after));
    }
    public void changed(Map<String,Row> before,Map<String,Row> after,int cause,int mask){
        for(var entry:after.entrySet()){
            var old=before.get(entry.getKey());if(old==null)continue;
            for(int field=0;field<6;field++)if((mask&(1<<field))!=0)
                note(new Key(entry.getKey(),field),old.field(field),entry.getValue().field(field),cause);
        }
    }
    public void rule(String name,String before,String after,int cause){note(new Key("minecraft:"+name,-1),before,after,cause);}
    public List<PluginEvent> drain(){
        var events=new ArrayList<PluginEvent>(pending.size());
        for(var entry:pending.entrySet()){
            var key=entry.getKey();var change=entry.getValue();
            var fields=new HashMap<String,byte[]>();
            fields.put("cause",number(change.cause,4));
            String event;
            if(key.field<0){
                event="game_rule_change";fields.put("rule",text(key.name));
                fields.put("before",text((String)change.before));fields.put("after",text((String)change.after));
            }else{
                event="world_state_change";fields.put("world",text(key.name));fields.put("what",number(key.field,4));
                fields.put("before",number((long)change.before,8));fields.put("after",number((long)change.after,8));
            }
            events.add(new PluginEvent(event,PluginEvent.Scope.GLOBAL,false,fields,Set.of()));
        }
        pending.clear();return List.copyOf(events);
    }
    private static byte[] text(String value){return value.getBytes(StandardCharsets.UTF_8);}
    private static byte[] number(long value,int bytes){
        var b=ByteBuffer.allocate(bytes).order(ByteOrder.LITTLE_ENDIAN);
        if(bytes==4)b.putInt((int)value);else b.putLong(value);
        return b.array();
    }
}
