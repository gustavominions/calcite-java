package calcite.command;

// Native MIT Calcite command/dispatcher.calx ArgType.Loot / suggest_registry,
// CAL-165/#1808. Copyright (c) 2026 Aaen Studios.
import calcite.wire.PlayCommandSuggestions;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

/** Existing item modify block/player argument, selected admitted pack names only. */
public final class StockItemModifierSuggestions {
    private StockItemModifierSuggestions(){}
    public static Optional<PlayCommandSuggestions.Response> suggestions(PlayCommandSuggestions.Request request,
            int permission,Supplier<List<String>> names){
        if(permission<2||permission>4||request.command().length()>32500)return Optional.empty();
        String command=request.command(),text=command.startsWith("/")?command.substring(1):command;
        if(!text.startsWith("item modify ")&&!(text.startsWith("execute ")&&text.contains(" item modify ")))return Optional.empty();
        CommandParser.CompletionCursor at;
        try{at=CommandParser.completionCursor(command,permission,name->null);}
        catch(CommandParser.UnsupportedArgument unsupported){return Optional.empty();}
        var path=at.path();int offset=0;
        while(offset<path.size()&&StockCommandTree.supportedExecuteNode(path.get(offset)))offset++;
        var tail=path.subList(offset,path.size());
        boolean entity=at.parent()==1745&&tail.equals(List.of(1648,1742,1743,1744,1745));
        boolean block=at.parent()==1749&&tail.equals(List.of(1648,1742,1747,1748,1749));
        if(!entity&&!block)return Optional.empty();
        int start=at.start();String typed=command.substring(start);
        if(typed.indexOf(' ')>=0||typed.startsWith("{")||typed.startsWith("[")||typed.startsWith("#")
                ||typed.startsWith("\"")||typed.startsWith("'"))return Optional.empty();
        // The projected grammar contains other native slot-source arguments
        // which the current real item owner does not lend. Publish names only
        // for its physical ranges and recognized stock block/hand/craft slots.
        String before=command.substring(0,start).stripTrailing();
        String slot=before.substring(before.lastIndexOf(' ')+1);
        if(!admittedSlot(slot,block))return Optional.empty();
        return StockMaterialSuggestions.reply(request,start,StockMaterialSuggestions.resources(
                typed,names.get(),StockMaterialSuggestions.LIMIT));
    }
    private static boolean admittedSlot(String slot,boolean block){
        return slot.matches("hotbar\\.([0-8]|\\*)")
                ||slot.matches("inventory\\.([0-9]|1[0-9]|2[0-6]|\\*)")
                ||slot.matches(block?"container\\.([0-9]|[1-4][0-9]|5[0-3]|\\*)":"container\\.([0-9]|[12][0-9]|3[0-5]|\\*)")
                ||(block?slot.equals("contents"):slot.equals("weapon")||slot.equals("weapon.mainhand")
                        ||slot.equals("weapon.offhand")||slot.equals("player.cursor")||slot.equals("horse.chest")
                        ||slot.matches("player\\.crafting\\.[0-3]"));
    }
}
