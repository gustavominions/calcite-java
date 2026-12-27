package calcite.command;

import calcite.wire.PlayCommandSuggestions;
import java.util.*;
import java.util.function.Supplier;

/** Existing stock execute if/unless predicate, selected deterministic names only. */
public final class StockSelectedPredicateSuggestions {
    private StockSelectedPredicateSuggestions(){}
    private static boolean path(CommandParser.CompletionCursor cursor){
        return (cursor.parent()==91||cursor.parent()==163)&&!cursor.path().isEmpty()&&cursor.path().getFirst()==50
                &&cursor.path().stream().allMatch(StockCommandTree::supportedExecuteNode);
    }
    public static Optional<PlayCommandSuggestions.Response> suggestions(PlayCommandSuggestions.Request request,int permission,
                                                                          Supplier<List<String>> selectedNames){
        if(permission<2||permission>4||request.command().length()>32500)return Optional.empty();
        String command=request.command(),text=command.startsWith("/")?command.substring(1):command;
        if(!text.startsWith("execute ")||!text.contains(" predicate "))return Optional.empty();
        try{
            // First parse with no registry access. An earlier predicate
            // stops there; only that existing projected argument justifies
            // building the bounded read-only catalogue.
            var initial=CommandParser.completionCursor(command,permission,name->null);
            if(!path(initial))return Optional.empty();
            var names=selectedNames.get();
            var at=CommandParser.selectedPredicateCompletionCursor(command,permission,Set.copyOf(names));
            if(!path(at))return Optional.empty();
            int start=Math.min(at.start(),command.length());String typed=command.substring(start);
            // No nested inline predicate, tag, or other argument scope.
            if(typed.indexOf(' ')>=0||typed.indexOf('{')>=0||typed.indexOf('[')>=0||typed.startsWith("#"))return Optional.empty();
            var found=new ArrayList<String>();
            for(String name:names)if(!name.equals(typed)&&StockSuggestionMatches.resource(typed,name))found.add(name);
            return Optional.of(StockSuggestionOrder.response(request,start,found));
        }catch(CommandParser.UnsupportedArgument refused){return Optional.empty();}
    }
}
