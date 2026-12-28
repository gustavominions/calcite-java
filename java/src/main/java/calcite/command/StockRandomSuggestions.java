package calcite.command;

// Native MIT Calcite server/network.calx custom_suggestions, CAL-165 / #1808.
import calcite.wire.PlayCommandSuggestions;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Supplier;

/** Read-only suggestions for the actual stock named random sequence command owner. */
public final class StockRandomSuggestions {
    private StockRandomSuggestions() {}

    public static Optional<PlayCommandSuggestions.Response> suggestions(
            PlayCommandSuggestions.Request request,int permission,Supplier<List<String>> names) {
        var command=request.command();
        if(permission<2||permission>4||command.length()>32500)return Optional.empty();
        var text=command.startsWith("/")?command.substring(1):command;
        if(!text.startsWith("random ")&&!(text.startsWith("execute ")&&text.contains(" random ")))
            return Optional.empty();

        CommandParser.CompletionCursor at;
        try {at=CommandParser.completionCursor(command,permission,name->null);}
        catch(CommandParser.UnsupportedArgument refused){return Optional.empty();}
        var path=at.path();
        int from=0;
        while(from<path.size()&&StockCommandTree.supportedExecuteNode(path.get(from)))from++;
        var tail=path.subList(from,path.size());
        int parent=at.parent(),start=Math.min(at.start(),command.length());
        String given=command.substring(start),typed=given.toLowerCase(Locale.ROOT);
        if(given.chars().anyMatch(Character::isWhitespace))return Optional.empty();
        boolean sequence=parent==2010&&tail.equals(List.of(2008,2009,2010))
                ||parent==2013&&tail.equals(List.of(2008,2012,2013))
                ||parent==2015&&tail.equals(List.of(2008,2015));
        boolean resetBool=(parent==2017&&tail.equals(List.of(2008,2015,2016,2017)))
                ||(parent==2018&&tail.equals(List.of(2008,2015,2016,2017,2018)))
                ||(parent==2021&&tail.equals(List.of(2008,2015,2020,2021)))
                ||(parent==2022&&tail.equals(List.of(2008,2015,2020,2021,2022)));
        if(!sequence&&!resetBool)return Optional.empty();

        if(resetBool) {
            var choices=new ArrayList<String>();
            for(var name:List.of("true","false"))
                if(name.startsWith(typed)&&!name.equals(given))choices.add(name);
            return Optional.of(StockSuggestionOrder.response(request,start,choices));
        }

        // Native random suggestions use suggest_matching on the **entire**
        // canonical name, not suggest_resources. In particular ":" is not
        // a part separator. No sequence is created or advanced by completion.
        List<StockSuggestionOrder.Suggestions> parts=new ArrayList<>(2);
        var actual=new ArrayList<StockSuggestionOrder.Choice>();
        for(String name:names.get())
            if(!name.equals(given)&&StockSuggestionMatches.part(typed,name.toLowerCase(Locale.ROOT)))
                actual.add(StockSuggestionOrder.Choice.text(start,command.length(),name));
        parts.add(StockSuggestionOrder.create(command,actual));
        // Native children have a separate literal '*' for reset all.
        if(parent==2015&&"*".startsWith(typed)&&!"*".equals(given))
            parts.add(StockSuggestionOrder.create(command,List.of(StockSuggestionOrder.Choice.text(start,command.length(),"*"))));
        var ordered=StockSuggestionOrder.merge(command,parts);
        var choices=ordered.texts();
        if(choices.size()>StockSuggestionOrder.STOCK_LIMIT)choices=choices.subList(0,StockSuggestionOrder.STOCK_LIMIT);
        return Optional.of(new PlayCommandSuggestions.Response(request.id(),ordered.start(),
                ordered.end()-ordered.start(),choices));
    }
}
