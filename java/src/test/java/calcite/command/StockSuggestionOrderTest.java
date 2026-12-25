package calcite.command;

import calcite.command.StockSuggestionOrder.Choice;
import calcite.wire.PacketReader;
import calcite.wire.PlayCommandSuggestions;
import java.util.*;
import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;

/** Original #1790 fixture plus range and Unicode behavior. */
public final class StockSuggestionOrderTest {
    private static List<Choice> rows(String input,int start,String... texts) {
        return Arrays.stream(texts).map(t->Choice.text(start,input.length(),t)).toList();
    }
    private static void check(StockSuggestionOrder.Suggestions result,int start,int end,String expected) {
        if(result.start()!=start||result.end()!=end||!String.join("|",result.texts()).equals(expected))
            throw new AssertionError(result);
    }
    private static String sha(List<String> names)throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(String.join("|",names).getBytes(StandardCharsets.UTF_8)));
    }
    private static void create(String input,int start,String expected,String... names) {
        check(StockSuggestionOrder.create(input,rows(input,start,names)),start,input.length(),expected);
    }
    public static void main(String[] args)throws Exception {
        String tag="tag @s remove ",obj="scoreboard objectives remove ";
        create(tag,14,"Bar|BAR|bar|Foo|FOO|fOo|foo","Foo","foo","FOO","fOo","Bar","bar","BAR");
        create(tag,14,"BAR|Bar|bar|FOO|Foo|fOo|foo","BAR","bar","Bar","fOo","FOO","foo","Foo");
        create(obj,29,"deaths|Deaths|kills|Kills|KILLS","Kills","kills","KILLS","Deaths","deaths");
        create(tag,14,"Tag0|tag0|Tag1|tag1|Tag2|tag2|tag3|Tag3|tag4|Tag4|tag5|Tag5|tag6|Tag6|Tag7|tag7|Tag8|tag8|Tag9|tag9","Tag0","tag0","Tag1","tag1","Tag2","tag2","Tag3","tag3","Tag4","tag4","Tag5","tag5","Tag6","tag6","Tag7","tag7","Tag8","tag8","Tag9","tag9");
        check(StockSuggestionOrder.merge(obj,List.of(
                StockSuggestionOrder.create(obj,rows(obj,29,"Kills","kills","KILLS")),
                StockSuggestionOrder.create(obj,rows(obj,29,"kIlls","Deaths","deaths")))),29,29,"deaths|Deaths|kIlls|kills|Kills|KILLS");
        create(tag,14,"Bar|Foo|FOO|foo","Foo","Foo","foo","FOO","foo","Bar");
        check(StockSuggestionOrder.create("15",List.of(Choice.integer(0,2,10),Choice.integer(0,2,2),Choice.text(0,2,"15"))),0,2,"10|15|2");
        var many=new ArrayList<Choice>();
        for(int i=0;i<60;i++)many.add(i%2==0?Choice.integer(0,1,i):Choice.text(0,1,Integer.toString(i)));
        check(StockSuggestionOrder.create("1",many),0,1,"0|1|11|13|17|2|23|25|29|3|30|31|32|37|4|42|43|44|46|48|49|5|50|51|52|54|55|56|57|6|24|40|58|7|8|10|12|14|15|16|18|19|20|21|22|26|27|28|33|34|35|36|38|39|41|45|47|53|59|9");
        var ranges=StockSuggestionOrder.create("ABCDE",List.of(Choice.text(1,2,"X"),Choice.integer(2,4,10),Choice.text(1,4,"x10"),Choice.text(1,4,"X10")));
        check(ranges,1,4,"B10|x10|X10|XCD");
        if(ranges.choices().stream().anyMatch(c->c.number()!=null))throw new AssertionError("widened integer metadata retained");
        check(StockSuggestionOrder.create("a😀z",List.of(Choice.text(1,3,"Z"),Choice.text(3,4,"q"))),1,4,"Zz|😀q");
        create(tag,14,"A|a|i|İ|É|é|あ||𐐨|𐐀|😀","あ","É","é","İ","i","𐐀","𐐨","","A","a","😀");
        check(StockSuggestionOrder.create(tag,List.of()),0,0,"");
        check(StockSuggestionOrder.merge(tag,List.of()),0,0,"");
        if(StockSuggestionOrder.merge("ABCDE",List.of(ranges))!=ranges)throw new AssertionError("single merge changed");
        var names=new ArrayList<String>();
        for(int i=0;i<3000;i++){int n=(i*7919)%2000;names.add(i%3==0?"Pack:Shop/"+n:"pack:shop/"+n);}
        var made=StockSuggestionOrder.create(tag,rows(tag,14,names.toArray(String[]::new)));
        var less=StockSuggestionOrder.create(tag,rows(tag,14,names.subList(500,1500).toArray(String[]::new)));
        var exact_thousands=made;
        if(exact_thousands.choices().size()!=2667||!sha(exact_thousands.texts()).equals("40a0b72f3d27233909162a164626d7e967bc60174bf3c53c7d9158e784f997ff"))
            throw new AssertionError("thousands");
        var exact_thousands_merged=StockSuggestionOrder.merge(tag,List.of(made,less));
        if(exact_thousands_merged.choices().size()!=2667||!sha(exact_thousands_merged.texts()).equals("40a0b72f3d27233909162a164626d7e967bc60174bf3c53c7d9158e784f997ff"))
            throw new AssertionError("thousands-merged");
        var response=StockSuggestionOrder.response(new PlayCommandSuggestions.Request(82,tag),14,names);
        if(response.suggestions().size()!=1000||!sha(response.suggestions()).equals("88d0e45245d6edf03a87d9401a4287f18f43c7419b35eb4feead73c3c02d294e"))
            throw new AssertionError("native cap after merge/order");
        var r=new PacketReader(response.encode());
        if(r.varInt()!=PlayCommandSuggestions.RESPONSE||r.varInt()!=82||r.varInt()!=14||r.varInt()!=0||r.varInt()!=1000)
            throw new AssertionError("packet header");
        for(String name:response.suggestions())if(!r.string(32767).equals(name)||r.bool())
            throw new AssertionError("packet suggestion");
        r.finish();
        System.out.println("Native #1790 ties, range expansion, mixed numbers, Unicode, 2667 choices and cap passed");
    }
}
