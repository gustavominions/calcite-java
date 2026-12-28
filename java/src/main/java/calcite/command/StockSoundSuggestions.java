package calcite.command;

// Native #1808 suggestions_for provider kind 1: SuggestAvailableSounds.
import calcite.wire.PlayCommandSuggestions;
import java.util.*;
/** Stock builtin sound names only; the completion itself never plays or fetches a sound. */
public final class StockSoundSuggestions {
    private StockSoundSuggestions(){}
    private static final class Names{
        static final List<String> VALUE=CommandGrammar.load().registries.get("minecraft:sound_event").stream().sorted().toList();
    }
    public static Optional<PlayCommandSuggestions.Response> suggestions(PlayCommandSuggestions.Request request,int permission){
        if(permission<2||permission>4||request.command().length()>32500)return Optional.empty();
        String input=request.command(),text=input.startsWith("/")?input.substring(1):input;
        if(!text.startsWith("playsound ")&&!text.startsWith("stopsound ")&&!(text.startsWith("execute ")&&(text.contains(" playsound ")||text.contains(" stopsound "))))return Optional.empty();
        CommandParser.CompletionCursor cursor;
        try{cursor=CommandParser.completionCursor(input,permission,StockGiveArguments::completionSnapshotNames);}
        catch(CommandParser.UnsupportedArgument unavailable){return Optional.empty();}
        var path=cursor.path();int offset=0;
        while(offset<path.size()&&StockCommandTree.supportedExecuteNode(path.get(offset)))offset++;
        var tail=path.subList(offset,path.size());
        boolean play=tail.equals(List.of(1929));
        boolean stop=cursor.parent()>=2169&&cursor.parent()<=2191&&cursor.parent()%2==1
                &&tail.equals(List.of(2167,2168,cursor.parent()));
        if(!play&&!stop)return Optional.empty();
        int start=cursor.start();var typed=input.substring(start);
        if(typed.indexOf(' ')>=0)return Optional.empty();
        var found=Names.VALUE.stream().filter(name->!name.equals(typed)&&StockSuggestionMatches.resource(typed,name)).toList();
        return Optional.of(StockSuggestionOrder.response(request,start,found));
    }
}
