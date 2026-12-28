package calcite.command;

import calcite.wire.PlayCommandSuggestions;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

/** Native slot-source choices through the live server's stock completion dispatcher. */
public final class StockSlotSuggestionsTest {
    private static final String HASH="dfd0a1e0b3df1759adecc701af5eb46d2ba3ea15ffba49dddb03372f22fc988d";
    record Row(String prefix,String typed) {}
    static final List<Row> ROWS=List.of(
        new Row("/item replace entity @s ",""),
        new Row("/item replace entity @s ","container."),
        new Row("/item replace entity @s ","container.1"),
        new Row("/item replace entity @s ","HOTBAR."),
        new Row("/item replace entity @s ","hotbar.0"),
        new Row("/item replace entity @s ","main"),
        new Row("/item replace entity @s ","*"),
        new Row("/item replace entity @s ","0"),
        new Row("/item replace entity @s ","PLAYER."),
        new Row("/item replace entity @s ","horse."),
        new Row("/item replace entity @s ","unknown"),
        new Row("/item replace entity @s ","minecraft:"),
        new Row("/item replace entity @s hotbar.0 from entity @s ","inventory."),
        new Row("/item replace entity @s hotbar.0 from block 1 2 3 ","contents"),
        new Row("/item replace block 1 2 3 ","container."),
        new Row("/item replace block 1 2 3 container.0 from entity @s ","weapon."),
        new Row("/item replace block 1 2 3 container.0 from block 1 2 3 ","container.5"),
        new Row("/item fill entity @s ","armor."),
        new Row("/item fill entity @s hotbar.* from entity @s ","hotbar."),
        new Row("/item fill entity @s hotbar.* from block 1 2 3 ","4"),
        new Row("/item fill block 1 2 3 ","container."),
        new Row("/item fill block 1 2 3 container.* from entity @s ","player."),
        new Row("/item fill block 1 2 3 container.* from block 1 2 3 ","27"),
        new Row("/item override entity @s ","weapon."),
        new Row("/item override entity @s hotbar.0 from entity @s ","inventory."),
        new Row("/item override entity @s hotbar.0 from block 1 2 3 ","container.4"),
        new Row("/item override block 1 2 3 ","container."),
        new Row("/item override block 1 2 3 container.0 from entity @s ","head"),
        new Row("/item override block 1 2 3 container.0 from block 1 2 3 ","container."),
        new Row("/item modify entity @s ","inventory."),
        new Row("/item modify block 1 2 3 ","container."),
        new Row("/execute if items entity @s ","weapon."),
        new Row("/execute unless items entity @s ","armor."),
        new Row("/execute anchored feet run item replace entity @s ","hotbar."),
        new Row("/item replace entity \"あ\" ","weapon."),
        new Row("item replace entity @s ","armor.")
    );
    static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    public static void main(String[] args)throws Exception{
        var trace=new StringBuilder();int count=0;
        for(var row:ROWS){
            String input=row.prefix()+row.typed();var request=new PlayCommandSuggestions.Request(++count,input);
            var reply=StockScalarSuggestions.suggestions(request,2).orElseThrow(()->new AssertionError("missing: "+input));
            eq(reply.id(),count);if(!reply.suggestions().isEmpty()){
                eq(reply.start(),row.prefix().length());eq(reply.length(),row.typed().length());
            }
            trace.append(reply.start()+":"+(reply.start()+reply.length())+":"+String.join("|",reply.suggestions())+"\n");
            var packet=new calcite.wire.PacketReader(reply.encode());
            eq(packet.varInt(),PlayCommandSuggestions.RESPONSE);eq(packet.varInt(),count);
            eq(packet.varInt(),reply.start());eq(packet.varInt(),reply.length());eq(packet.varInt(),reply.suggestions().size());
            for(String choice:reply.suggestions()){eq(packet.string(32767),choice);eq(packet.bool(),false);}
            packet.finish();
        }
        eq(CommandSlotArgument.sourceNames().size(),165);
        // No added execution permissions or arbitrary registry completions.
        for(int level:List.of(0,1,5))for(var row:ROWS)
            eq(StockScalarSuggestions.suggestions(new PlayCommandSuggestions.Request(1,row.prefix()+row.typed()),level).isEmpty(),true);
        for(String input:List.of("/execute if items block 1 2 3 ","/execute if slots entity @s ",
                "/say item replace entity @s ","/item replace entity @s hotbar.0 "))
            eq(StockScalarSuggestions.suggestions(new PlayCommandSuggestions.Request(1,input),2).isEmpty(),true);
        // Original native #1808 test: ItemSlot accepts only one slot.
        var entity=StockScalarSuggestions.suggestions(new PlayCommandSuggestions.Request(81,"/loot replace entity @s weapon"),2).orElseThrow();
        eq(entity.start(),24);eq(entity.length(),6);eq(entity.suggestions(),List.of("weapon.mainhand","weapon.offhand"));
        var all=StockScalarSuggestions.suggestions(new PlayCommandSuggestions.Request(82,"/loot replace entity @s "),2).orElseThrow();
        eq(all.suggestions().size(),156);eq(all.suggestions(),CommandSlotArgument.singleNames());
        eq(StockScalarSuggestions.suggestions(new PlayCommandSuggestions.Request(83,"/loot replace entity @s weapon.*"),2).orElseThrow().suggestions(),List.of());
        String actual=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(trace.toString().getBytes(StandardCharsets.US_ASCII)));
        if(args.length==1&&args[0].equals("--witness"))System.out.print(trace);
        eq(actual,HASH);
        if(args.length==0)System.out.println("36 native stock slot source suggestion rows exact; 165 choices, owner path and refusal checks: "+HASH);
    }
}
