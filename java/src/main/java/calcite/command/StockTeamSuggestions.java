package calcite.command;

// Stock team subset of MIT Calcite command/dispatcher.calx (#1808).
import calcite.wire.PlayCommandSuggestions;
import java.util.*;
import java.util.function.Supplier;

/** The ordinary projected team argument paths; no new commands or authority. */
public final class StockTeamSuggestions {
    private static final Set<Integer> TEAM_PARENTS=Set.of(2215,2220,2222,2224,2229);
    private StockTeamSuggestions(){}
    public static Optional<PlayCommandSuggestions.Response> suggestions(
            PlayCommandSuggestions.Request request,int permission,Supplier<List<String>> names,List<String> colors){
        if(permission<2||permission>4||request.command().length()>32500)return Optional.empty();
        String command=request.command(),text=command.startsWith("/")?command.substring(1):command;
        if(!text.startsWith("team ")&&!text.startsWith("execute "))return Optional.empty();
        CommandParser.CompletionCursor at;
        try{at=CommandParser.completionCursor(command,permission,r->null);}
        catch(CommandParser.UnsupportedArgument unavailable){return Optional.empty();}
        var path=at.path();int offset=0;
        while(offset<path.size()&&StockCommandTree.supportedExecuteNode(path.get(offset)))offset++;
        var tail=path.subList(offset,path.size());
        boolean team=TEAM_PARENTS.contains(at.parent())&&tail.equals(List.of(2214,at.parent()));
        boolean color=at.parent()==2233&&tail.equals(List.of(2214,2229,2230,2233));
        if(!team&&!color)return Optional.empty();
        int start=Math.min(at.start(),command.length());String typed=command.substring(start);
        if(typed.indexOf(' ')>=0)return Optional.empty();
        String lower=typed.toLowerCase(Locale.ROOT);var found=new ArrayList<String>();
        for(String n:team?names.get():colors)
            if(!n.equals(typed)&&StockSuggestionMatches.part(lower,n.toLowerCase(Locale.ROOT)))found.add(n);
        if(color&&!"reset".equals(typed)&&"reset".startsWith(lower))found.add("reset");
        return Optional.of(StockSuggestionOrder.response(request,start,found));
    }
}
