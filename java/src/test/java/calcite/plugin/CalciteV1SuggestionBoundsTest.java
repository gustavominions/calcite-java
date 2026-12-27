package calcite.plugin;

import calcite.wire.*;
import java.util.*;
import static calcite.wire.NbtCodec.*;

public final class CalciteV1SuggestionBoundsTest {
    public static void main(String[] args)throws Exception{
        var request=new PlayCommandSuggestions.Request(7,"//edit undo un");
        var options=new ArrayList<Tag>();
        options.add(str("un"));options.add(str("undo-z"));options.add(str("undo-z"));options.add(str("Undo-A"));
        for(int i=4;i<257;i++)options.add(str("x"+String.format(Locale.ROOT,"%03d",i)));
        var r=CalciteV1Commands.suggestionResponse(request,12,NbtCodec.writeNetwork(new ListTag(8,options)));
        eq(r.id(),7);eq(r.start(),12);eq(r.length(),2);eq(r.suggestions().size(),254);
        eq(r.suggestions().getFirst(),"Undo-A");eq(r.suggestions().get(1),"undo-z");
        check(!r.suggestions().contains("un")&&!r.suggestions().contains("x256"),"duplicate, typed option or 257th escaped bound");
        var skip=new PlayCommandSuggestions.Request(8,"//greedy foo ba");
        var shifted=CalciteV1Commands.suggestionResponse(skip,9,NbtCodec.writeNetwork(new CompoundTag(Map.of(
                "from",new IntTag(4),"options",new ListTag(8,List.of(str("bar"),str("ba"),str("baz")))))));
        eq(shifted,new PlayCommandSuggestions.Response(8,13,2,List.of("bar","baz")));
        eq(CalciteV1Commands.suggestionResponse(request,12,new byte[]{99}),new PlayCommandSuggestions.Response(7,0,0,List.of()));
        eq(CalciteV1Commands.suggestionResponse(request,12,new byte[1_048_577]),new PlayCommandSuggestions.Response(7,0,0,List.of()));
        var clipped=CalciteV1Commands.suggestionResponse(request,12,NbtCodec.writeNetwork(new CompoundTag(Map.of(
                "from",new IntTag(Integer.MAX_VALUE),"options",new ListTag(8,List.of(str("append")))))));
        eq(clipped,new PlayCommandSuggestions.Response(7,14,0,List.of("append")));
        // Native lower_root sorts Unicode scalars, not raw UTF-16.
        // This is on the actual bounded guest output parser/collector.
        var unicode=new PlayCommandSuggestions.Request(9,"//greedy a");
        eq(CalciteV1Commands.suggestionResponse(unicode,9,NbtCodec.writeNetwork(new ListTag(8,List.of(
                str("😀"),str("𐐀"),str("\uE000"),str("b"),str("a"),str("𐐀"))))),
                new PlayCommandSuggestions.Response(9,9,1,List.of("b","\uE000","𐐀","😀")));
        var split=new PlayCommandSuggestions.Request(10,"//greedy a😀");
        eq(CalciteV1Commands.suggestionResponse(split,9,NbtCodec.writeNetwork(new CompoundTag(Map.of(
                "from",new IntTag(2),"options",new ListTag(8,List.of(str("?"),str("word"))))))),
                new PlayCommandSuggestions.Response(10,11,1,List.of("word")));
        System.out.println("CalciteV1SuggestionBoundsTest: exact 256 input cap, UTF-16 replacement range, dedup, typed suppression, bounded malformed output");
    }
    private static StringTag str(String s){return new StringTag(s);}
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static void check(boolean a,String m){if(!a)throw new AssertionError(m);}
}
