package calcite.command;

// Supported stock scoreboard arguments from MIT Calcite command/dispatcher.calx (#1808).
import calcite.wire.PlayCommandSuggestions;
import java.util.*;
import java.util.function.Supplier;

/** Native generic Objective, Operation and Criteria providers for already owned command paths. */
public final class StockScoreboardSuggestions {
    private static final List<String> OPERATIONS=List.of("=","+=","-=","*=","/=","%=","<",">","><");
    private StockScoreboardSuggestions(){}
    public static Optional<PlayCommandSuggestions.Response> suggestions(
            PlayCommandSuggestions.Request request,int permission,Supplier<List<String>> objectiveNames,
            Supplier<List<String>> criteria){
        if(permission<2||permission>4||request.command().length()>32500)return Optional.empty();
        String command=request.command(),text=command.startsWith("/")?command.substring(1):command;
        if(!text.startsWith("scoreboard ")&&!text.startsWith("execute "))return Optional.empty();
        CommandParser.CompletionCursor at;
        try{at=CommandParser.completionCursor(command,permission,r->null);}
        catch(CommandParser.UnsupportedArgument unavailable){return Optional.empty();}
        var path=at.path();int offset=0;
        while(offset<path.size()&&StockCommandTree.supportedExecuteNode(path.get(offset)))offset++;
        var tail=path.subList(offset,path.size());
        int parent=at.parent();Supplier<List<String>> source=objectiveNames;
        boolean match=switch(parent){
            case 2072 -> tail.equals(List.of(2068,2069,2071,2072));
            case 2075,2090 -> tail.equals(List.of(2068,2069,parent));
            case 2093 -> tail.equals(List.of(2068,2069,2092,2093));
            case 2099,2103,2106,2110,2114,2133 -> tail.equals(List.of(2068,2095,parent-1,parent));
            case 2121,2125 -> tail.equals(List.of(2068,2095,2119,parent-1,parent));
            case 2134 -> tail.equals(List.of(2068,2095,2132,2133,2134));
            case 2136 -> tail.equals(List.of(2068,2095,2132,2133,2134,2135,2136));
            default -> false;
        };
        // Enable's custom trigger/holder filter is not the generic
        // objective provider. Do not substitute an inaccurate list.
        if(!match)return Optional.empty();
        if(parent==2072)source=criteria;
        else if(parent==2134)source=()->OPERATIONS;
        int start=Math.min(at.start(),command.length());var given=command.substring(start);
        if(given.indexOf(' ')>=0)return Optional.empty();
        String typed=given.toLowerCase(Locale.ROOT);var found=new ArrayList<String>();
        for(String candidate:source.get())if(!candidate.equals(given)&&StockSuggestionMatches.part(typed,candidate.toLowerCase(Locale.ROOT)))
            found.add(candidate);
        return Optional.of(StockSuggestionOrder.response(request,start,found));
    }
}
