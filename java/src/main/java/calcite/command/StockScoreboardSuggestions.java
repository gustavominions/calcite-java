package calcite.command;

// Supported stock scoreboard arguments from MIT Calcite command/dispatcher.calx (#1808).
import calcite.wire.PlayCommandSuggestions;
import java.util.*;
import java.util.function.Supplier;

/** Native generic Objective, Operation and Criteria providers for already owned command paths. */
public final class StockScoreboardSuggestions {
    private static final List<String> OPERATIONS=List.of("=","+=","-=","*=","/=","%=","<",">","><");
    private StockScoreboardSuggestions(){}
    /** Plain nonempty profile-name hint and the actual enable-trigger provider.
     * Empty/selector/option hints have native tooltips and broader entity
     * semantics that are not supplied by this stock player-only owner. */
    private static Optional<PlayCommandSuggestions.Response> holders(
            PlayCommandSuggestions.Request request,Route route,Supplier<List<String>> playerNames,
            java.util.function.Function<String,List<String>> enableNames){
        var at=route.at();var tail=route.tail();int parent=at.parent();
        boolean enable=parent==2117&&tail.equals(List.of(2068,2095,2116,2117));
        boolean holder=switch(parent){
            case 2096,2098,2102,2105,2109,2113,2116,2132 -> tail.equals(List.of(2068,2095,parent));
            case 2120,2124 -> tail.equals(List.of(2068,2095,2119,parent));
            case 2135 -> tail.equals(List.of(2068,2095,2132,2133,2134,2135));
            default -> false;
        };
        if(!enable&&!holder)return Optional.empty();
        String command=request.command();int start=Math.min(at.start(),command.length());String typed=command.substring(start);
        List<String> values;
        if(enable){
            // We only admit a single, complete ordinary holder token with
            // no whitespace/options. The preceding parsed node is its
            // score-holder argument, so this cannot borrow another command.
            var prefix=command.substring(0,start).stripTrailing();
            int before=prefix.lastIndexOf(' ');
            if(before<0||typed.indexOf(' ')>=0)return Optional.empty();
            String token=prefix.substring(before+1);
            values=enableNames.apply(token);
            if(values==null)return Optional.empty();
        }else{
            if(!typed.matches("[A-Za-z0-9_]{1,16}"))return Optional.empty();
            values=playerNames.get();
        }
        return matching(request,start,typed,values);
    }

    private record Route(CommandParser.CompletionCursor at,List<Integer> tail){}
    private static Route cursor(PlayCommandSuggestions.Request request,int permission){
        if(permission<2||permission>4||request.command().length()>32500)return null;
        String command=request.command(),text=command.startsWith("/")?command.substring(1):command;
        if(!text.startsWith("scoreboard ")&&!text.startsWith("execute "))return null;
        CommandParser.CompletionCursor at;
        try{at=CommandParser.completionCursor(command,permission,r->null);}
        catch(CommandParser.UnsupportedArgument unavailable){return null;}
        var path=at.path();int offset=0;
        while(offset<path.size()&&StockCommandTree.supportedExecuteNode(path.get(offset)))offset++;
        return new Route(at,path.subList(offset,path.size()));
    }
    private static Optional<PlayCommandSuggestions.Response> matching(PlayCommandSuggestions.Request request,int start,
                                                                       String given,List<String> values){
        String typed=given.toLowerCase(Locale.ROOT);var found=new ArrayList<String>();
        for(String candidate:values)if(!candidate.equals(given)&&StockSuggestionMatches.part(typed,candidate.toLowerCase(Locale.ROOT)))
            found.add(candidate);
        return Optional.of(StockSuggestionOrder.response(request,start,found));
    }
    public static Optional<PlayCommandSuggestions.Response> suggestions(
            PlayCommandSuggestions.Request request,int permission,Supplier<List<String>> objectiveNames,
            Supplier<List<String>> criteria){
        var route=cursor(request,permission);return route==null?Optional.empty():generic(request,route,objectiveNames,criteria);
    }
    public static Optional<PlayCommandSuggestions.Response> suggestions(
            PlayCommandSuggestions.Request request,int permission,Supplier<List<String>> objectiveNames,
            Supplier<List<String>> criteria,Supplier<List<String>> playerNames,
            java.util.function.Function<String,List<String>> enableNames){
        var route=cursor(request,permission);if(route==null)return Optional.empty();
        var generic=generic(request,route,objectiveNames,criteria);
        return generic.isPresent()?generic:holders(request,route,playerNames,enableNames);
    }
    private static Optional<PlayCommandSuggestions.Response> generic(
            PlayCommandSuggestions.Request request,Route route,Supplier<List<String>> objectiveNames,Supplier<List<String>> criteria){
        var at=route.at();var tail=route.tail();String command=request.command();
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
        return matching(request,start,given,source.get());
    }
}
