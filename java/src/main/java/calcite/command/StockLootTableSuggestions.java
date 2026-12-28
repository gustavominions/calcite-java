package calcite.command;

// Native MIT Calcite command/dispatcher.calx suggest_registry, CAL-165/#1808.
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.PlayCommandSuggestions;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

/** Existing projected loot give/loot named operand, not a new loot route. */
public final class StockLootTableSuggestions {
    private StockLootTableSuggestions(){}
    public static Optional<PlayCommandSuggestions.Response> suggestions(PlayCommandSuggestions.Request request,
            int permission,Supplier<List<String>> sortedNames){
        if(permission<2||permission>4||request.command().length()>32500)return Optional.empty();
        String command=request.command(),text=command.startsWith("/")?command.substring(1):command;
        // A projected nested loot root must still have its separating space.
        // Skip the extra pinned-cursor parse for unrelated execute requests.
        if(!text.startsWith("loot ")&&!(text.startsWith("execute ")&&text.contains(" loot ")))return Optional.empty();
        CommandParser.CompletionCursor cursor;
        try{cursor=CommandParser.completionCursor(command,permission,name->null);}
        catch(CommandParser.UnsupportedArgument unsupported){return Optional.empty();}
        var path=cursor.path();int offset=0;
        while(offset<path.size()&&StockCommandTree.supportedExecuteNode(path.get(offset)))offset++;
        var tail=path.subList(offset,path.size());
        boolean selected=switch(cursor.parent()){
            case 1860 -> tail.equals(List.of(1765,1852,1853,1860));
            case 1776 -> tail.equals(List.of(1765,1766,1767,1768,1769,1776));
            case 1792 -> tail.equals(List.of(1765,1766,1767,1768,1769,1785,1792));
            case 1810 -> tail.equals(List.of(1765,1766,1801,1802,1803,1810));
            case 1826 -> tail.equals(List.of(1765,1766,1801,1802,1803,1819,1826));
            default -> false;
        };
        if(!selected)return Optional.empty();
        int start=cursor.start();String typed=command.substring(start);
        // Named resource alternatives only. The actual existing inline
        // table parser is not a resource-name suggestion visitor.
        if(typed.indexOf(' ')>=0||typed.startsWith("{")||typed.startsWith("[")||typed.startsWith("\"")||typed.startsWith("'"))
            return Optional.empty();
        return StockMaterialSuggestions.reply(request,start,StockMaterialSuggestions.resources(
                typed,sortedNames.get(),StockMaterialSuggestions.LIMIT));
    }
}
