package calcite.command;

import calcite.wire.PacketReader;
import calcite.wire.PlayCommandSuggestions;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/** Native named loot-table resource completion, only projected give/loot path. */
public final class StockLootTableSuggestionsTest {
    private static final List<String> NAMES=List.of("minecraft:blocks/oak_stairs","minecraft:entities/pig",
            "minecraft:entities/piglin","minecraft:gameplay/cat_morning_gift","rig:dirt");
    private static void check(String input,int start,int end,List<String> names,String... expected)throws Exception{
        for(int level:new int[]{2,3,4}){
            var result=StockLootTableSuggestions.suggestions(new PlayCommandSuggestions.Request(83,input),level,()->names).orElseThrow();
            if(result.start()!=start||result.length()!=end-start||!result.suggestions().equals(List.of(expected)))
                throw new AssertionError(input+": "+result);
            var wire=new PacketReader(result.encode());
            if(wire.varInt()!=PlayCommandSuggestions.RESPONSE||wire.varInt()!=83||wire.varInt()!=start||wire.varInt()!=end-start||wire.varInt()!=expected.length)
                throw new AssertionError("packet header");
            for(String value:expected)if(!wire.string(32767).equals(value)||wire.bool())throw new AssertionError("packet choice");
            wire.finish();
        }
    }
    public static void main(String[] args)throws Exception{
        // Source commands.calx:2019, a synthetic native registry containing only rig:dirt.
        check("/loot give @s loot ",19,19,List.of("rig:dirt"),"rig:dirt");
        check("/loot give @s loot cat_morning",19,30,NAMES,"minecraft:gameplay/cat_morning_gift");
        check("/loot give @s loot MORNING_GIFT",19,31,NAMES,"minecraft:gameplay/cat_morning_gift");
        check("/loot give @s loot minecraft:entities/p",19,39,NAMES,"minecraft:entities/pig","minecraft:entities/piglin");
        check("/loot give @s loot minecraft:entities/pig",19,41,NAMES,"minecraft:entities/piglin");
        check("/loot give @s loot oak_st",19,25,NAMES,"minecraft:blocks/oak_stairs");
        check("/loot give @s loot unknown",0,0,NAMES);
        check("/loot give @s loot ",0,0,List.of());
        check("/execute as \"あ\" run loot give @s loot mo",38,40,NAMES,"minecraft:gameplay/cat_morning_gift");
        var lookups=new AtomicInteger();
        check("/loot replace entity @s hotbar.0 loot oak_st",38,44,NAMES,"minecraft:blocks/oak_stairs");
        check("/loot replace block 1 2 3 container.0 loot oak_st",43,49,NAMES,"minecraft:blocks/oak_stairs");
        for(String text:List.of("/loot give @s fish ","/loot give @s mine ","/loot spawn ~ ~ ~ loot ",
                "/loot give @s loot {pools:","/loot give @s loot 'minecraft:",
                "/execute positioned over world_surface run loot give @s loot ","/give @s diamond"))
            if(StockLootTableSuggestions.suggestions(new PlayCommandSuggestions.Request(83,text),2,()->{lookups.incrementAndGet();return NAMES;}).isPresent())
                throw new AssertionError("unsupported route "+text);
        for(int level:new int[]{0,1,5})if(StockLootTableSuggestions.suggestions(new PlayCommandSuggestions.Request(83,"/loot give @s loot "),level,
                ()->{lookups.incrementAndGet();return NAMES;}).isPresent())throw new AssertionError("permission");
        if(lookups.get()!=0)throw new AssertionError("unneeded loot registry lookup");
        System.out.println("native projected loot-table resource fixture, eight additional range/packet cases and zero-lookup refusals");
    }
}
