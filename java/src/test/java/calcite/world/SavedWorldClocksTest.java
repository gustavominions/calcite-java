package calcite.world;

import calcite.wire.NbtCodec.CompoundTag;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public final class SavedWorldClocksTest {
    private static CompoundTag compound(String snbt){return (CompoundTag)SnbtInspection.parse(snbt,true);}
    private static SavedWorldClocks load(String snbt){return SavedWorldClocks.load(Optional.of(compound(snbt)));}
    private static void eq(Object got,Object want){
        if(!Objects.equals(got,want))throw new AssertionError(got+" != "+want);
    }

    private static Map<String,SavedWorldClocks> states(){
        var rows=new LinkedHashMap<String,SavedWorldClocks>();
        rows.put("fresh",SavedWorldClocks.load(Optional.empty()));
        rows.put("empty",load("{}"));
        var clocks=load("""
            {overworld:{total_ticks:1000L,partial_tick:0.75f,rate:0.5f},
             "minecraft:the_end":{total_ticks:-5L,partial_tick:-0.25f,rate:1.25f,paused:1b}}
            """);
        rows.put("loaded",clocks);
        rows.put("frozen",clocks.tick(false,true));
        rows.put("rule-off",clocks.tick(true,false));
        for(int i=1;i<=3;i++){
            clocks=clocks.tick(true,true);
            rows.put("step-"+i,clocks);
        }
        rows.put("all-paused",load("""
            {"minecraft:overworld":{total_ticks:3L,paused:1b},
             "minecraft:the_end":{total_ticks:4L,paused:1b}}
            """).tick(true,true));
        rows.put("floor-float",load("""
            {"minecraft:overworld":{total_ticks:4L,partial_tick:-1.25f,rate:0.125f},
             "minecraft:the_end":{total_ticks:9L,partial_tick:0.99999994f,rate:1.5f}}
            """).tick(true,true));
        return rows;
    }

    public static void main(String[] args)throws Exception{
        var actual=states();
        try(var stream=SavedWorldClocksTest.class.getResourceAsStream("world-clock-owner-26.4.1.tsv");
            var input=new BufferedReader(new InputStreamReader(Objects.requireNonNull(stream),StandardCharsets.UTF_8))){
            eq(input.readLine(),"# pinned source 2246d8100a78d9ab7784a3907e5d95fb0e051c80: world/clocks.calx");
            int seen=0;
            for(String line;(line=input.readLine())!=null;){
                var fields=line.split("\t",5);
                eq(fields.length,5);
                var state=Objects.requireNonNull(actual.remove(fields[0]),fields[0]);
                try{
                    eq(state.dirty(),Boolean.parseBoolean(fields[1]));
                    eq(state.clocks().get(0).name(),"minecraft:overworld");
                    eq(state.clocks().get(1).name(),"minecraft:the_end");
                    eq(Integer.toUnsignedString(Float.floatToRawIntBits(state.clocks().get(0).partialTick())),fields[2]);
                    eq(Integer.toUnsignedString(Float.floatToRawIntBits(state.clocks().get(1).partialTick())),fields[3]);
                    eq(state.pack(),compound(fields[4]));
                }catch(AssertionError error){throw new AssertionError(fields[0],error);}
                seen++;
            }
            eq(seen,10);
            eq(actual.isEmpty(),true);
        }
        rejects("{overworld:{total_ticks:1L,rate:0f}}","invalid world clock partial tick or rate");
        rejects("{overworld:{total_ticks:1L},\"minecraft:overworld\":{total_ticks:2L}}","unsupported or duplicate");
        System.out.println("Saved owner clocks: ten pinned load/tick/pack snapshots and float bits");
    }

    private static void rejects(String snbt,String reason){
        try{load(snbt);throw new AssertionError("invalid clock was admitted");}
        catch(IllegalArgumentException error){
            if(!error.getMessage().startsWith(reason))throw error;
        }
    }
}
