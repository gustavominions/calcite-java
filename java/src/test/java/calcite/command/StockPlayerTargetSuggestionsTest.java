package calcite.command;

import calcite.wire.PacketReader;
import calcite.wire.PlayCommandSuggestions;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/** Native Hint.Name only, not the unsupported mixed or selector-tooltip hints. */
public final class StockPlayerTargetSuggestionsTest {
    private static final List<String> NAMES=List.of("Bot","Mate","Mine_Craft");
    private static void check(String command,int start,int end,List<String> names,String... choices)throws Exception{
        for(int level:new int[]{2,3,4}){
            var response=StockPlayerTargetSuggestions.suggestions(new PlayCommandSuggestions.Request(95,command),level,()->names).orElseThrow();
            if(response.start()!=start||response.length()!=end-start||!response.suggestions().equals(List.of(choices)))
                throw new AssertionError(command+": "+response);
            var reader=new PacketReader(response.encode());
            if(reader.varInt()!=PlayCommandSuggestions.RESPONSE||reader.varInt()!=95||reader.varInt()!=start||reader.varInt()!=end-start||reader.varInt()!=choices.length)
                throw new AssertionError("packet header");
            for(String choice:choices)if(!reader.string(32767).equals(choice)||reader.bool())throw new AssertionError("plain hint packet");
            reader.finish();
        }
    }
    public static void main(String[] args)throws Exception{
        // Original native commands.calx:1997: known Bot and Mate.
        check("/gamemode creative m",19,20,List.of("Bot","Mate"),"Mate");
        check("/gamemode creative MATE",19,23,NAMES,"Mate");
        check("/gamemode creative craft",19,24,NAMES,"Mine_Craft");
        check("/gamemode creative Mate",0,0,NAMES);
        check("/gamemode creative nowhere",0,0,NAMES);
        for(String command:List.of("/give bo","/clear bo","/recipe give bo","/recipe take bo","/loot give bo",
                "/item replace entity bo","/item fill entity bo","/item override entity bo","/item modify entity bo",
                "/item replace entity @s weapon.mainhand from entity bo","/item replace block 1 2 3 container.0 from entity bo",
                "/item fill entity @s hotbar.0 from entity bo","/item fill block 1 2 3 container.0 from entity bo",
                "/item override entity @s weapon.mainhand from entity bo","/item override block 1 2 3 container.0 from entity bo",
                "/execute as bo","/execute at bo","/execute positioned as bo","/execute rotated as bo",
                "/execute as \"あ\" run give bo"))
            check(command,command.length()-2,command.length(),NAMES,"Bot");
        var lookups=new AtomicInteger();
        for(String command:List.of("/gamemode creative ","/gamemode creative @","/gamemode creative @e","/gamemode creative @a",
                "/give @p","/give @s diamond","/gamemode survival \"M","/execute if entity bo","/execute facing entity bo",
                "/execute positioned over world_surface run give bo","/loot spawn ~ ~ ~ loot bo","/item replace block 1 2 3 container.0 with bo",
                "/recipe give @s bo","/msg bo","/team join team bo"))
            if(StockPlayerTargetSuggestions.suggestions(new PlayCommandSuggestions.Request(95,command),2,
                    ()->{lookups.incrementAndGet();return NAMES;}).isPresent())throw new AssertionError("unsupported route: "+command);
        for(int level:new int[]{0,1,5})if(StockPlayerTargetSuggestions.suggestions(new PlayCommandSuggestions.Request(95,"/gamemode creative m"),level,
                ()->{lookups.incrementAndGet();return NAMES;}).isPresent())throw new AssertionError("permission");
        if(lookups.get()!=0)throw new AssertionError("unneeded or unowned roster lookup");
        System.out.println("native plain profile-name source fixture, 24 additional source-state rows at levels 2/3/4; exact packet ranges, lazy roster/refusals");
    }
}
