package calcite.command;

import calcite.wire.PacketReader;
import calcite.wire.PlayCommandSuggestions;
import java.util.List;
import java.util.Set;

/** Native #1808 resource, enum and sibling literal choices. */
public final class StockNamedArgumentSuggestionsTest {
    private static final List<String> DIMENSIONS=List.of("minecraft:overworld","minecraft:the_nether","minecraft:the_end");
    private static final Set<String> CLOCKS=Set.of("minecraft:overworld","minecraft:the_end");

    private static void check(boolean subset,String input,int start,int end,String... choices)throws Exception {
        var dims=subset?List.of("minecraft:overworld"):DIMENSIONS;
        var clocks=subset?Set.of("minecraft:overworld"):CLOCKS;
        for(int permission:new int[]{2,3,4}) {
            var request=new PlayCommandSuggestions.Request(37,input);
            var reply=StockScalarSuggestions.suggestions(request,permission,()->dims,()->clocks).orElseThrow();
            var expected=List.of(choices);
            if(reply.id()!=37||reply.start()!=start||reply.length()!=end-start||!reply.suggestions().equals(expected))
                throw new AssertionError(input+" -> "+reply);
            var read=new PacketReader(reply.encode());
            if(read.varInt()!=PlayCommandSuggestions.RESPONSE||read.varInt()!=37||
                    read.varInt()!=start||read.varInt()!=end-start||read.varInt()!=expected.size())
                throw new AssertionError("suggestion packet header: "+input);
            for(String choice:expected)if(!read.string(32767).equals(choice)||read.bool())
                throw new AssertionError("suggestion packet body: "+input);
            read.finish();
        }
    }

    public static void main(String[] args)throws Exception {
        check(false,"/execute in ",12,12,"minecraft:overworld", "minecraft:the_end", "minecraft:the_nether");
        check(false,"/execute in o",12,13,"minecraft:overworld");
        check(false,"/execute in net",12,15,"minecraft:the_nether");
        check(false,"/execute in END",12,15,"minecraft:the_end");
        check(false,"/execute in minecraft:",12,22,"minecraft:overworld", "minecraft:the_end", "minecraft:the_nether");
        check(false,"/execute in minecraft:the_",12,26,"minecraft:the_end", "minecraft:the_nether");
        check(false,"/execute in minecraft:the_end",0,0);
        check(false,"/execute in the_end",12,19,"minecraft:the_end");
        check(false,"/execute in xyz",0,0);
        check(false,"execute in mi",11,13,"minecraft:overworld", "minecraft:the_end", "minecraft:the_nether");
        check(false,"/execute positioned 1 2 3 in n",29,30,"minecraft:the_nether");
        check(false,"/execute anchored eyes in ",26,26,"minecraft:overworld", "minecraft:the_end", "minecraft:the_nether");
        check(false,"/execute as \"あ\" in e",19,20,"minecraft:the_end");
        check(false,"/execute run execute in N",24,25,"minecraft:the_nether");
        check(false,"/time of ",9,9,"minecraft:overworld", "minecraft:the_end");
        check(false,"/time of ove",9,12,"minecraft:overworld");
        check(false,"/time of end",9,12,"minecraft:the_end");
        check(false,"/time of minecraft:",9,19,"minecraft:overworld", "minecraft:the_end");
        check(false,"/time of minecraft:the_end",0,0);
        check(false,"/time of the_end",9,16,"minecraft:the_end");
        check(false,"/time of MINECRAFT:OVERWORLD",9,28,"minecraft:overworld");
        check(false,"/time of nonexistent",0,0);
        check(false,"/execute anchored eyes run time of E",35,36,"minecraft:the_end");
        check(false,"/waypoint modify @s color ",26,26,"aqua", "black", "blue", "dark_aqua", "dark_blue", "dark_gray", "dark_green", "dark_purple", "dark_red", "gold", "gray", "green", "hex", "light_purple", "red", "reset", "white", "yellow");
        check(false,"/waypoint modify @s color r",26,27,"dark_red", "red", "reset");
        check(false,"/waypoint modify @s color dark_",26,31,"dark_aqua", "dark_blue", "dark_gray", "dark_green", "dark_purple", "dark_red");
        check(false,"/waypoint modify @s color b",26,27,"black", "blue", "dark_blue");
        check(false,"/waypoint modify @s color HEX",26,29,"hex");
        check(false,"/waypoint modify @s color RED",26,29,"dark_red", "red");
        check(false,"/waypoint modify @s color red",26,29,"dark_red");
        check(false,"/waypoint modify Steve color p",29,30,"dark_purple", "light_purple");
        check(false,"/waypoint modify @s color h",26,27,"hex");
        check(false,"/waypoint modify @s color x",0,0);
        check(false,"/waypoint modify @s color hex ",30,30,"F00", "FF0000");
        check(false,"/waypoint modify @s color hex F",30,31,"F00", "FF0000");
        check(false,"/waypoint modify @s color hex ff",30,32,"FF0000");
        check(false,"/waypoint modify @s color hex F00",0,0);
        check(false,"/waypoint modify @s color hex f00",30,33,"F00");
        check(false,"/waypoint modify @s color hex FF0000",0,0);
        check(false,"/execute run waypoint modify @s color hex f",42,43,"F00", "FF0000");
        check(true,"/execute in ",12,12,"minecraft:overworld");
        check(true,"/execute in n",0,0);
        check(true,"/execute in end",0,0);
        check(true,"/execute in o",12,13,"minecraft:overworld");
        check(true,"/time of ",9,9,"minecraft:overworld");
        check(true,"/time of end",0,0);
        check(true,"/time of ove",9,12,"minecraft:overworld");
        var deniedNames=(java.util.function.Supplier<List<String>>)()->{throw new AssertionError("unexpected dimensions lookup");};
        var deniedClocks=(java.util.function.Supplier<Set<String>>)()->{throw new AssertionError("unexpected clock lookup");};
        // No owner lookup on unrelated, rejected or ineligible requests.
        for(int permission:new int[]{0,1,5})for(String input:List.of(
                "/execute in ","/time of ","/waypoint modify @s color "))
            if(StockScalarSuggestions.suggestions(new PlayCommandSuggestions.Request(1,input),permission,
                    deniedNames,deniedClocks).isPresent())throw new AssertionError("permission changed");
        for(String input:List.of("/say hi","/trigger ","/recipe give @s ","/execute facing entity @s ",
                "/execute positioned over motion_blocking in e","/waypoint list ","/waypoint modify @s style "))
            if(StockScalarSuggestions.suggestions(new PlayCommandSuggestions.Request(1,input),2,
                    deniedNames,deniedClocks).isPresent())throw new AssertionError("unported route: "+input);
        // Other scalar arguments must not fetch the world/registry names either.
        if(!StockScalarSuggestions.suggestions(new PlayCommandSuggestions.Request(1,"/waypoint modify @s color hex "),2,
                deniedNames,deniedClocks).orElseThrow().suggestions().equals(List.of("F00","FF0000")))
            throw new AssertionError("hex not independent");
        var named=StockScalarSuggestions.suggestions(new PlayCommandSuggestions.Request(1,"/time of "),2,
                deniedNames,()->Set.of("minecraft:overworld","custom:clock")).orElseThrow();
        if(!named.suggestions().equals(List.of("minecraft:overworld")))
            throw new AssertionError("unsupported custom clock advertised");
        if(!StockScalarSuggestions.suggestions(new PlayCommandSuggestions.Request(1,"/time of "),2,
                deniedNames,Set::of).orElseThrow().suggestions().isEmpty())
            throw new AssertionError("missing clocks fabricated");
        if(!calcite.runtime.StockExecuteCommand.completionDimensions(null).isEmpty())
            throw new AssertionError("missing dimensions fabricated");
        System.out.println("47 native named argument choices, partial owner sets, packet and lazy lookup checks passed");
    }
}
