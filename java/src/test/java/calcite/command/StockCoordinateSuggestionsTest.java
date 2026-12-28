package calcite.command;

import calcite.wire.PacketReader;
import calcite.wire.PlayCommandSuggestions;
import java.util.List;

import static calcite.command.StockCoordinateSuggestions.Kind.*;

/** Exact coordinate-only choices from native test.commands / CAL-165, #1780. */
public final class StockCoordinateSuggestionsTest {
    private static void choices(StockCoordinateSuggestions.Kind kind,String suffix,String... expected) {
        var got=StockCoordinateSuggestions.complete(kind,suffix);
        if(!got.equals(List.of(expected)))throw new AssertionError(kind+" "+suffix+" -> "+got);
    }
    private static void reply(String text,int at,String... expected)throws Exception {
        var request=new PlayCommandSuggestions.Request(73,text);
        var result=StockCoordinateSuggestions.suggestions(request,2).orElseThrow();
        var want=List.of(expected);
        if(result.id()!=73||result.start()!=at||result.length()!=(want.isEmpty()?0:text.length()-at)
                ||!result.suggestions().equals(want))throw new AssertionError(text+" -> "+result);
        // Exercise the actual body encoder and UTF-16 replacement range.
        var read=new PacketReader(result.encode());
        if(read.varInt()!=PlayCommandSuggestions.RESPONSE||read.varInt()!=73||
                read.varInt()!=at||read.varInt()!=result.length()||read.varInt()!=want.size())
            throw new AssertionError("suggestions packet mismatch");
        for(String x:want)if(!read.string(32767).equals(x)||read.bool())throw new AssertionError("suggestion body");
        read.finish();
    }
    public static void main(String[] args)throws Exception {
        choices(BLOCK,"","~","~ ~","~ ~ ~");
        choices(BLOCK,"1","1 ~","1 ~ ~");
        choices(BLOCK,"1 ","1 ~","1 ~ ~");
        choices(BLOCK,"1 2","1 2 ~");
        choices(BLOCK,"1 2 3");
        choices(BLOCK,"^","^ ^","^ ^ ^");
        choices(BLOCK,"1.5");
        choices(VECTOR,"1.5","1.5 ~","1.5 ~ ~");
        choices(VECTOR_XZ,"","~","~ ~");
        choices(COLUMN,"1","1 ~");
        choices(COLUMN,"^","^ ^");
        choices(COLUMN,"^1 ","^1 ^");
        choices(COLUMN,"1.5");
        choices(COLUMN,"x");
        choices(VECTOR_XZ,"1.5","1.5 ~");
        choices(VECTOR_XZ,"^","^ ^");
        choices(VECTOR_XZ,"^1 ","^1 ^");
        choices(VECTOR_XZ,"~ ^");
        choices(BLOCK,"^1.5 ^","^1.5 ^ ^");
        choices(BLOCK,"~ ^");
        choices(BLOCK," ");
        reply("/setblock ",10,"~","~ ~","~ ~ ~");
        reply("/setblock 1",10,"1 ~","1 ~ ~");
        reply("/setblock 1 ",10,"1 ~","1 ~ ~");
        reply("/setblock 1 2",10,"1 2 ~");
        reply("/setblock 1 2 3",0);
        reply("/setblock ^",10,"^ ^","^ ^ ^");
        reply("/setblock 1.5",0);
        reply("/fill 1 2 3 ",12,"~","~ ~","~ ~ ~");
        reply("fill 1 2 3 ",11,"~","~ ~","~ ~ ~");
        reply("/clone 1 2 3 4 5 6 ",19,"~","~ ~","~ ~ ~");
        reply("/item replace block ^",20,"^ ^","^ ^ ^");
        reply("/execute positioned 1.5",20,"1.5 ~","1.5 ~ ~");
        reply("/execute if block 1 2",18,"1 2 ~");
        reply("/execute unless block ^",22,"^ ^","^ ^ ^");
        reply("/execute as @s positioned 1.5",26,"1.5 ~","1.5 ~ ~");
        reply("/execute positioned as @s positioned ^",37,"^ ^","^ ^ ^");
        reply("/execute anchored eyes if block 1 2",32,"1 2 ~");
        reply("/execute in minecraft:overworld unless block ^",45,"^ ^","^ ^ ^");
        reply("/execute positioned 1 2 3 run setblock 4",39,"4 ~","4 ~ ~");
        reply("/execute as @s run execute at @s run fill 1 2 3 ",48,"~","~ ~","~ ~ ~");
        reply("/execute as @s run clone 1 2 3 4 5 6 ",37,"~","~ ~","~ ~ ~");
        reply("/item replace entity @s weapon.mainhand from block 1",51,"1 ~","1 ~ ~");
        reply("/item fill block 1 2 3 container.0 from block ^",46,"^ ^","^ ^ ^");
        reply("/execute as @s run item modify block 1 2",37,"1 2 ~");
        reply("/particle minecraft:flame ",26,"~","~ ~","~ ~ ~");
        reply("/particle minecraft:flame 1.5",26,"1.5 ~","1.5 ~ ~");
        reply("/particle minecraft:flame 1 2 3 ^",32,"^ ^","^ ^ ^");
        reply("/particle minecraft:flame 1 2 3 -0.5 0",32,"-0.5 0 ~");
        reply("/execute at @s run particle minecraft:flame 1 2 3 ",50,"~","~ ~","~ ~ ~");
        reply("/execute positioned ",20,"as","over","~","~ ~","~ ~ ~");
        reply("/execute positioned a",20,"as");
        reply("/execute positioned AS",20,"as");
        reply("/execute positioned as",0);
        reply("/execute positioned o",20,"over");
        reply("/execute as @s positioned ",26,"as","over","~","~ ~","~ ~ ~");
        reply("/execute as @s run execute positioned a",38,"as");
        for(int level:new int[]{0,1,5})if(StockCoordinateSuggestions.suggestions(
                new PlayCommandSuggestions.Request(1,"/setblock "),level).isPresent())
            throw new AssertionError("ineligible coordinate route");
        for(String unrelated:List.of("/trigger ","/recipe give @s ","/teleport ","/setblock 1 2 3 stone","/say /setblock ","/execute if biome 1 2","/execute facing 1 2","/execute facing 1 2 3 run setblock 1","/execute as @s if loaded 1 2","/execute as @s run clone from minecraft:overworld 1","/item replace entity @s weapon.mainhand from entity @s"))
            if(StockCoordinateSuggestions.suggestions(new PlayCommandSuggestions.Request(1,unrelated),2).isPresent())
                throw new AssertionError("claimed another suggestion route: "+unrelated);
        System.out.println("native coordinate choices, multi-position owner routes, packet offsets and existing eligibility");
    }
}
