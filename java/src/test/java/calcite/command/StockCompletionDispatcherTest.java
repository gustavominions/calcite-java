package calcite.command;

import calcite.wire.*;
import java.util.*;

/** Existing actual projected tree, generic/custom sibling union, native ranges and wire cap. */
public final class StockCompletionDispatcherTest {
    private static final List<String> RECIPES=List.of("minecraft:oak_planks","minecraft:stick");
    private static CommandTreePacket.Tree tree(int level,boolean clocks){
        return StockCommandTree.withTickControls(StockCommandTree.withDialogs(
                StockCommandTree.withClockTimelines(StockCommandTree.withTimeMarkers(StockCommandTree.player(level),level,clocks),level,clocks),level),level);
    }
    private static PlayCommandSuggestions.Response answer(String input,int level,boolean clocks){
        var req=new PlayCommandSuggestions.Request(91,input);
        var owned=StockCoordinateSuggestions.suggestions(req,level)
                .or(()->StockRecipeArguments.suggestions(req,level,RECIPES))
                .or(()->StockScalarSuggestions.suggestions(req,level))
                .orElse(new PlayCommandSuggestions.Response(91,0,0,List.of()));
        return StockCompletionDispatcher.mergeProjected(req,level,tree(level,clocks),
                r->Set.of("minecraft:overworld","minecraft:the_end"),owned);
    }
    private static void row(String input,int level,int start,String... choices){
        var r=answer(input,level,true);
        if(r.start()!=start||r.length()!=(choices.length==0?0:input.length()-start)
                ||!r.suggestions().equals(List.of(choices)))throw new AssertionError(input+": "+r);
    }
    public static void main(String[] args)throws Exception{
        row("/",0,1,"help","list","random","trigger");
        row("/ti",2,1,"time");
        row("/ti",4,1,"tick","time");
        row("/time ",4,6,"add","of","pause","query","rate","resume","set");
        row("/dialog ",4,8,"clear","show");
        row("/time query ",4,12,"gametime","time");
        row("/execute as @s run ti",4,19,"tick","time");
        row("/execute as \"あ\" run time query ",4,31,"gametime","time");
        row("/recipe give @s ",4,16,"*","minecraft:oak_planks","minecraft:stick");
        row("/execute as @s run recipe give @s ",4,34,"*","minecraft:oak_planks","minecraft:stick");
        row("/recipe take @s oak",4,16,"minecraft:oak_planks");
        row("/recipe give @s *",4,0);
        row("/recipe give @s ",0,0);
        row("/loot give @s mine 1 2 3 main",4,25,"mainhand");
        row("/loot give @s mine 1 2 3 off",4,25,"offhand");
        row("/execute positioned ",4,20,"as","over","~","~ ~","~ ~ ~");
        row("/summon ",4,0);
        row("/op ",4,0);
        row("/dialog clear @s ",4,0);
        row("/dialog ",1,0);
        row("/time of overworld query ",4,25,"time");
        var tool=answer("/loot give @s mine 1 2 3 ",4,true);
        var all=new ArrayList<>(StockGiveArguments.completionItemNames());all.add("mainhand");all.add("offhand");all.sort(Comparator.naturalOrder());
        if(tool.suggestions().size()!=1000||!tool.suggestions().equals(all.subList(0,1000)))
            throw new AssertionError("tool sibling merge/cap:"+tool.suggestions().size());
        var input="/time set 1";
        var req=new PlayCommandSuggestions.Request(42,input);
        var marker=new PlayCommandSuggestions.Response(42,10,1,List.of("minecraft:1morning"));
        var merged=StockSuggestionOrder.mergedResponse(req,List.of(StockSuggestionOrder.part(marker),StockScalarSuggestions.timeUnits(req,10)));
        if(merged.start()!=10||merged.length()!=1||!merged.suggestions().equals(List.of("1d","1s","1t","minecraft:1morning")))
            throw new AssertionError("independent generic suffix/custom resource children: "+merged);
        // A real projected literal merges with an existing bare-translatable choice.
        var q="/execute positioned ";
        var argument=new PlayCommandSuggestions.Response(1,20,0,List.of("~"),Map.of(0,"argument.entity.selector.self"));
        var mixed=StockCompletionDispatcher.mergeProjected(new PlayCommandSuggestions.Request(1,q),4,tree(4,true),r->Set.of(),argument);
        if(!mixed.suggestions().equals(List.of("as","over","~"))||!mixed.tooltipKeys().equals(Map.of(2,"argument.entity.selector.self")))
            throw new AssertionError(mixed);
        System.out.println("global stock projected children: 24 source-state dispatch/cap/range/tooltip checks");
    }
}
