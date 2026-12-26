package calcite.command;

import calcite.wire.PlayCommandSuggestions;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/** Native CAL-165/#1808 completion for the existing operator-level-three tick owner. */
public final class StockTickSuggestions {
    private StockTickSuggestions(){}
    public static Optional<PlayCommandSuggestions.Response> suggestions(PlayCommandSuggestions.Request request,int permission){
        if(permission<3||permission>4||request.command().length()>32500)return Optional.empty();
        String input=request.command(),text=input.startsWith("/")?input.substring(1):input;
        if(!text.startsWith("tick ")&&!text.startsWith("execute "))return Optional.empty();
        CommandParser.CompletionCursor at;
        try{at=CommandParser.completionCursor(input,permission,r->null);}
        catch(CommandParser.UnsupportedArgument unavailable){return Optional.empty();}
        var path=at.path();
        int offset=0;
        while(offset<path.size()&&StockCommandTree.supportedExecuteNode(path.get(offset)))offset++;
        var tail=path.subList(offset,path.size());
        int start=Math.min(at.start(),input.length());
        String typed=input.substring(start);
        if(typed.indexOf(' ')>=0)return Optional.empty();
        var parts=new ArrayList<StockSuggestionOrder.Suggestions>();
        if(tail.equals(List.of(2326))){
            for(String literal:List.of("query","rate","step","sprint","unfreeze","freeze"))
                parts.add(literal(input,start,literal));
        }else if(tail.equals(List.of(2326,2328))){
            parts.add(StockSuggestionOrder.create(input,matching(input,start,List.of("20"))));
        }else if(tail.equals(List.of(2326,2330))||tail.equals(List.of(2326,2333))){
            parts.add(literal(input,start,"stop"));
            // Native TimeArgument unit completions start after its parsed float,
            // while custom 1t/1s or 60s/1d/3d suggestions replace the full input.
            // Both are in the same argument builder before create/merge.
            var argument=new ArrayList<StockSuggestionOrder.Choice>();
            var reader=new CommandReader(input,start);
            try{
                reader.number("float");
                argument.addAll(matching(input,reader.at,List.of("","s","d","t")));
            }catch(CommandReader.Syntax invalid){/* no numeric prefix */}
            argument.addAll(matching(input,start,at.parent()==2330?List.of("1t","1s"):List.of("60s","1d","3d")));
            parts.add(StockSuggestionOrder.create(input,argument));
        }else return Optional.empty();
        var result=StockSuggestionOrder.merge(input,parts);
        return Optional.of(new PlayCommandSuggestions.Response(request.id(),result.start(),result.end()-result.start(),result.texts()));
    }
    private static StockSuggestionOrder.Suggestions literal(String input,int start,String literal){
        String typed=input.substring(start);
        return StockSuggestionOrder.create(input,!literal.equals(typed)&&literal.startsWith(typed.toLowerCase(Locale.ROOT))
                ?List.of(StockSuggestionOrder.Choice.text(start,input.length(),literal)):List.of());
    }
    private static List<StockSuggestionOrder.Choice> matching(String input,int start,List<String> candidates){
        String typed=input.substring(start),lower=typed.toLowerCase(Locale.ROOT);
        return candidates.stream().filter(v->!v.equals(typed)&&StockSuggestionMatches.part(lower,v.toLowerCase(Locale.ROOT)))
                .map(v->StockSuggestionOrder.Choice.text(start,input.length(),v)).toList();
    }
}
