package calcite.command;

import calcite.wire.PlayCommandSuggestions;
import java.util.*;
import java.util.function.Supplier;

/** Native ResourceOrIdArgument<Dialog>, for the existing registered dialog owner. */
public final class StockDialogSuggestions {
    private StockDialogSuggestions(){}
    public static Optional<PlayCommandSuggestions.Response> suggestions(PlayCommandSuggestions.Request request,int permission,
            Supplier<Set<String>> names){
        if(permission<2||permission>4||request.command().length()>32500)return Optional.empty();
        String input=request.command(),text=input.startsWith("/")?input.substring(1):input;
        if(!text.startsWith("dialog show ")&&!(text.startsWith("execute ")&&text.contains(" dialog show ")))return Optional.empty();
        CommandParser.CompletionCursor cursor;
        try{cursor=CommandParser.completionCursor(input,permission,name->name.equals("minecraft:dialog")
                ?names.get():StockGiveArguments.completionSnapshotNames(name));}
        catch(CommandParser.UnsupportedArgument unsupported){return Optional.empty();}
        var path=cursor.path();int offset=0;
        while(offset<path.size()&&StockCommandTree.supportedExecuteNode(path.get(offset)))offset++;
        if(!path.subList(offset,path.size()).equals(List.of(1312,1313,1314)))return Optional.empty();
        String typed=input.substring(cursor.start());
        var matches=names.get().stream().filter(id->!id.equals(typed)&&StockSuggestionMatches.resource(typed,id)).toList();
        return Optional.of(StockSuggestionOrder.response(request,cursor.start(),matches));
    }
}
