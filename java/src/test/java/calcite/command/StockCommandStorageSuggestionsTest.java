package calcite.command;

import calcite.wire.PacketReader;
import calcite.wire.PlayCommandSuggestions;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/** Native SUGGEST_STORAGE only for existing storage owner routes. */
public final class StockCommandStorageSuggestionsTest {
    private static final List<String> NAMES=List.of("fixture:alpha","fixture:beta_data","other:branch/path");
    private static void check(String text,int start,int end,String... choices)throws Exception{
        for(int level:new int[]{2,3,4}){
            var response=StockCommandStorageSuggestions.suggestions(new PlayCommandSuggestions.Request(63,text),level,()->NAMES).orElseThrow();
            if(response.start()!=start||response.length()!=end-start||!response.suggestions().equals(List.of(choices)))
                throw new AssertionError(text+": "+response);
            var r=new PacketReader(response.encode());
            if(r.varInt()!=PlayCommandSuggestions.RESPONSE||r.varInt()!=63||r.varInt()!=start||r.varInt()!=end-start||r.varInt()!=choices.length)
                throw new AssertionError("native resource packet header");
            for(String choice:choices)if(!r.string(32767).equals(choice)||r.bool())throw new AssertionError("native resource packet choice");
            r.finish();
        }
    }
    public static void main(String[] args)throws Exception{
        check("/data get storage ",18,18,"fixture:alpha","fixture:beta_data","other:branch/path");
        check("/data get storage fixture:alpha",0,0);
        check("/data get storage DATA",18,22,"fixture:beta_data");
        check("/data get storage path",18,22,"other:branch/path");
        check("/data get storage unknown",0,0);
        for(String text:List.of("/data merge storage fi","/data get storage fi","/data remove storage fi","/data modify storage fi",
                "/execute if data storage fi","/execute unless data storage fi","/execute store result storage fi","/execute store success storage fi",
                "/function fixture:macro with storage fi","/execute as \"あ\" run data get storage fi",
                "/execute positioned as @s run function fixture:macro with storage fi"))
            check(text,text.length()-2,text.length(),"fixture:alpha","fixture:beta_data");
        for(String suffix:List.of("insert 0 from","insert 0 string","prepend from","prepend string","append from","append string","set from","set string","merge from")){
            String text="/data modify storage fixture:alpha v "+suffix+" storage oth";
            check(text,text.length()-3,text.length(),"other:branch/path");
        }
        var reads=new AtomicInteger();
        for(String text:List.of("/data get entity @s ","/data get block 1 2 3 ","/data modify entity @s v set from storage fi",
                "/data modify storage fixture:alpha v merge string storage oth","/data modify storage fixture:alpha v compute storage fi",
                "/execute store result entity @s ","/function fixture:macro with entity fi","/execute positioned over world_surface run data get storage fi",
                "/data get storage #fi","/data get storage fixture/a:x","/data get storage fixture:alpha v"))
            if(StockCommandStorageSuggestions.suggestions(new PlayCommandSuggestions.Request(63,text),2,()->{
                reads.incrementAndGet();return NAMES;}).isPresent())throw new AssertionError("unsupported route "+text);
        for(int level:new int[]{0,1,5})if(StockCommandStorageSuggestions.suggestions(new PlayCommandSuggestions.Request(63,"/data get storage fi"),level,
                ()->{reads.incrementAndGet();return NAMES;}).isPresent())throw new AssertionError("permission");
        if(reads.get()!=0)throw new AssertionError("unneeded loaded-owner lookup");
        System.out.println("native SUGGEST_STORAGE 25 projected source-state rows, 75 exact packet/range cases, lazy lookup and refusal controls");
    }
}
