package calcite.command;

import calcite.wire.PacketReader;
import calcite.wire.PlayCommandSuggestions;
import java.util.List;

/** Native #1808 scalar argument choices; see tools/reference/scalar_suggestions_fixture.calx. */
public final class StockScalarSuggestionsTest {
    private static void check(String input,int start,int end,String... choices)throws Exception {
        for(int permission:new int[]{2,3,4}) {
            var request=new PlayCommandSuggestions.Request(23,input);
            var reply=StockScalarSuggestions.suggestions(request,permission).orElseThrow();
            var expected=List.of(choices);
            if(reply.id()!=23||reply.start()!=start||reply.length()!=end-start||!reply.suggestions().equals(expected))
                throw new AssertionError(input+" -> "+reply);
            // Encode the real suggestion body, including the absence of tooltip data.
            var read=new PacketReader(reply.encode());
            if(read.varInt()!=PlayCommandSuggestions.RESPONSE||read.varInt()!=23||
                    read.varInt()!=start||read.varInt()!=end-start||read.varInt()!=expected.size())
                throw new AssertionError("suggestion response header: "+input);
            for(String choice:expected)if(!read.string(32767).equals(choice)||read.bool())
                throw new AssertionError("suggestion response body: "+input);
            read.finish();
        }
    }

    public static void main(String[] args)throws Exception {
        check("/gamemode ",10,10,"adventure", "creative", "spectator", "survival");
        check("/gamemode c",10,11,"creative");
        check("/gamemode C",10,11,"creative");
        check("/gamemode s",10,11,"spectator", "survival");
        check("/gamemode survival",0,0);
        check("/gamemode SURVIVAL",10,18,"survival");
        check("/gamemode r",0,0);
        check("gamemode ",9,9,"adventure", "creative", "spectator", "survival");
        check("/execute anchored ",18,18,"eyes", "feet");
        check("/execute anchored e",18,19,"eyes");
        check("/execute anchored EYES",18,22,"eyes");
        check("/execute anchored feet",0,0);
        check("/execute positioned 1 2 3 anchored ",35,35,"eyes", "feet");
        check("/execute in the_end anchored f",29,30,"feet");
        check("/execute anchored feet positioned 1 2 3 anchored e",49,50,"eyes");
        check("/execute anchored eyes run gamemode C",36,37,"creative");
        check("/execute run execute anchored ",30,30,"eyes", "feet");
        check("/time add ",0,0);
        check("/time add 1",11,11,"d", "s", "t");
        check("/time add -2",12,12,"d", "s", "t");
        check("/time add 0.5",13,13,"d", "s", "t");
        check("/time add .",0,0);
        check("/time add -",0,0);
        check("/time add 23s",0,0);
        check("/time add 23S",12,13,"s");
        check("/time add 2x",0,0);
        check("/time add 1.2.3",0,0);
        check("/time add +2",0,0);
        check("/time set 0",11,11,"d", "s", "t");
        check("/time set -1",12,12,"d", "s", "t");
        check("/time set 1d",0,0);
        check("/time of overworld add 0.25",27,27,"d", "s", "t");
        check("/time of minecraft:the_end set 1",32,32,"d", "s", "t");
        check("/weather clear 12",17,17,"d", "s", "t");
        check("/weather rain 0.5",17,17,"d", "s", "t");
        check("/weather thunder 5T",18,19,"t");
        check("/execute anchored eyes run time add -2",38,38,"d", "s", "t");
        check("/execute run weather rain 1",27,27,"d", "s", "t");
        check("/execute as \"あ\" anchored e",25,26,"eyes");
        for(int permission:new int[]{0,1,5}) for(String input:List.of(
                "/gamemode ","/execute anchored ","/time add 1","/weather clear 2"))
            if(StockScalarSuggestions.suggestions(new PlayCommandSuggestions.Request(1,input),permission).isPresent())
                throw new AssertionError("unexpected permission "+permission+" "+input);
        for(String input:List.of("/execute facing entity @s ","/execute positioned over motion_blocking anchored e",
                "/execute invalid anchored e","/execute run summon pig anchored e","/gamemode survival ",
                "/time of nonexistent add 1","/time add 1s ","/say /time add 1","/trigger ","/recipe give @s ",
                "/setblock ","/time add "+"x".repeat(32500)))
            if(StockScalarSuggestions.suggestions(new PlayCommandSuggestions.Request(1,input),2).isPresent())
                throw new AssertionError("unsupported route: "+input);
        System.out.println("39 native scalar completion fixtures and refusal/packet checks passed");
    }
}
