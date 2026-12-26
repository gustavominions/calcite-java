package calcite.command;

// Stock gamerule literal/boolean subset of MIT Calcite command/dispatcher.calx (#1808).
import calcite.wire.PlayCommandSuggestions;
import calcite.world.StockGameRules;
import java.util.*;

/** Enabled game rules of the running owner's stock command tree. */
public final class StockGameRuleSuggestions {
    private static final class Pinned {
        static final List<String> RULE_LITERALS=CommandParser.completionLiteralChildren(1405);
    }
    private StockGameRuleSuggestions(){}
    private static String path(String name){return name.startsWith("minecraft:")?name.substring(10):name;}
    public static Optional<PlayCommandSuggestions.Response> suggestions(
            PlayCommandSuggestions.Request request,int permission,StockGameRules rules){
        return suggestions(request,permission,()->rules);
    }
    public static Optional<PlayCommandSuggestions.Response> suggestions(
            PlayCommandSuggestions.Request request,int permission,java.util.function.Supplier<StockGameRules> owner){
        if(permission<2||permission>4||request.command().length()>32500)return Optional.empty();
        String command=request.command(),text=command.startsWith("/")?command.substring(1):command;
        if(!text.startsWith("gamerule ")&&!text.startsWith("execute "))return Optional.empty();
        CommandParser.CompletionCursor at;
        try{at=CommandParser.completionCursor(command,permission,r->null);}
        catch(CommandParser.UnsupportedArgument unavailable){return Optional.empty();}
        var parsed=at.path();int offset=0;
        while(offset<parsed.size()&&StockCommandTree.supportedExecuteNode(parsed.get(offset)))offset++;
        var tail=parsed.subList(offset,parsed.size());
        List<String> choices;
        if(at.parent()==1405&&tail.equals(List.of(1405))){
            var rules=owner.get();
            choices=Pinned.RULE_LITERALS.stream().filter(n->rules.known(path(n))).toList();
        }else if(tail.equals(List.of(1405,at.parent()))){
            var rules=owner.get();
            String name=path(CommandParser.completionNodeName(at.parent()));
            // Both native bare and namespaced literal aliases reach the same owner.
            if(!rules.known(name)||rules.number(name))return Optional.empty();
            choices=List.of("false","true");
        }else return Optional.empty();
        int start=Math.min(at.start(),command.length());String typed=command.substring(start);
        if(typed.indexOf(' ')>=0)return Optional.empty();
        String lower=typed.toLowerCase(Locale.ROOT);
        var found=choices.stream().filter(n->!n.equals(typed)&&n.toLowerCase(Locale.ROOT).startsWith(lower)).toList();
        return Optional.of(StockSuggestionOrder.response(request,start,found));
    }
}
