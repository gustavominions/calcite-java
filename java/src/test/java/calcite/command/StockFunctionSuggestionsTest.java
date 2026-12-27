package calcite.command;

import calcite.wire.PacketReader;
import calcite.wire.PlayCommandSuggestions;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

/** Native function/tag and schedule-clear resource matching in actual projected routes. */
public final class StockFunctionSuggestionsTest {
    private static final List<String> FUNCTIONS=List.of("#fixture:empty","#fixture:group","#other:sub/group_two",
            "fixture:alpha","fixture:beta_data","other:branch/path");
    private static final Set<String> WAITING=Set.of("fixture:alpha","other:branch/path","#fixture:group","invalid name");
    private static void check(String text,int start,String... choices)throws Exception{
        for(int level:new int[]{2,3,4}){
            var response=StockFunctionSuggestions.suggestions(new PlayCommandSuggestions.Request(81,text),level,
                    ()->FUNCTIONS,()->WAITING).orElseThrow();
            int length=choices.length==0?0:text.length()-start;
            if(response.start()!=start||response.length()!=length||!response.suggestions().equals(List.of(choices)))
                throw new AssertionError(text+": "+response);
            var r=new PacketReader(response.encode());
            if(r.varInt()!=PlayCommandSuggestions.RESPONSE||r.varInt()!=81||r.varInt()!=start||
                    r.varInt()!=length||r.varInt()!=choices.length)throw new AssertionError("native response header");
            for(String choice:choices)if(!r.string(32767).equals(choice)||r.bool())throw new AssertionError("native choice");
            r.finish();
        }
    }
    public static void main(String[] args)throws Exception{
        for(String root:List.of("/function ","/schedule function ","/execute as @s run function ",
                "/execute as \"あ\" run schedule function ")){
            check(root,root.length(),FUNCTIONS.toArray(String[]::new));
            check(root+"fi",root.length(),"fixture:alpha","fixture:beta_data");
            check(root+"#",root.length(),"#fixture:empty","#fixture:group","#other:sub/group_two");
            check(root+"#GROUP",root.length(),"#fixture:group","#other:sub/group_two");
            check(root+"DATA",root.length(),"fixture:beta_data");
            check(root+"fixture:alpha",0);
            check(root+"#fixture:group",0);
            check(root+"path",root.length(),"other:branch/path");
            check(root+"unknown",0);
        }
        for(String root:List.of("/schedule clear ","/execute as @s run schedule clear ")){
            check(root,root.length(),"fixture:alpha","other:branch/path");
            check(root+"fi",root.length(),"fixture:alpha");
            check(root+"PATH",root.length(),"other:branch/path");
            check(root+"fixture:alpha",0);
            check(root+"unknown",0);
        }
        var reads=new AtomicInteger();
        for(String text:List.of("/execute if function ","/execute unless function ","/debug function ",
                "/execute positioned over world_surface run function ","/function fixture:alpha ",
                "/function fixture:alpha with storage fi","/schedule function fixture:alpha 2t",
                "/schedule clear #fi","/function #foo#bar","/function fi/xt:bar","/function foo:bar:baz"))
            if(StockFunctionSuggestions.suggestions(new PlayCommandSuggestions.Request(81,text),2,
                    ()->{reads.incrementAndGet();return FUNCTIONS;},()->{reads.incrementAndGet();return WAITING;}).isPresent())
                throw new AssertionError("unsupported "+text);
        for(int level:new int[]{0,1,5})if(StockFunctionSuggestions.suggestions(new PlayCommandSuggestions.Request(81,"/function "),level,
                ()->{reads.incrementAndGet();return FUNCTIONS;},()->{reads.incrementAndGet();return WAITING;}).isPresent())
            throw new AssertionError("permissions");
        if(reads.get()!=0)throw new AssertionError("unneeded owner read");
        var large=java.util.stream.IntStream.range(0,1003)
                .mapToObj(i->String.format(java.util.Locale.ROOT,"fixture:f%04d",i)).toList();
        var catalog=StockFunctionSuggestions.suggestions(new PlayCommandSuggestions.Request(81,"/function "),2,
                ()->large,()->{throw new AssertionError("unneeded queue");}).orElseThrow();
        var waiting=StockFunctionSuggestions.suggestions(new PlayCommandSuggestions.Request(81,"/schedule clear "),2,
                ()->{throw new AssertionError("unneeded catalog");},()->Set.copyOf(large)).orElseThrow();
        if(!catalog.suggestions().equals(large.subList(0,1000))||!waiting.suggestions().equals(large.subList(0,1000)))
            throw new AssertionError("stock 1000-entry sorted limit");
        System.out.println("native function/tag/schedule 46 source-state rows, 138 packet bodies/ranges, lazy lookup and refusal");
    }
}
