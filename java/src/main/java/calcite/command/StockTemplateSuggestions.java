package calcite.command;

import calcite.wire.PlayCommandSuggestions;
import calcite.world.StockTemplatePlacement;
import java.util.*;
import java.util.function.BooleanSupplier;

public final class StockTemplateSuggestions {
    private StockTemplateSuggestions(){}
    public static Optional<PlayCommandSuggestions.Response> suggestions(PlayCommandSuggestions.Request request,int permission,BooleanSupplier available){
        if(permission<2||permission>4||request.command().length()>32500)return Optional.empty();
        String input=request.command(),text=input.startsWith("/")?input.substring(1):input;
        if(!text.startsWith("place template ")&&!(text.startsWith("execute ")&&text.contains(" place template ")))return Optional.empty();
        CommandParser.CompletionCursor cursor;
        try{cursor=CommandParser.completionCursor(input,permission,StockGiveArguments::completionSnapshotNames);}
        catch(CommandParser.UnsupportedArgument unsupported){return Optional.empty();}
        var path=cursor.path();int offset=0;
        while(offset<path.size()&&StockCommandTree.supportedExecuteNode(path.get(offset)))offset++;
        var tail=path.subList(offset,path.size());
        if(tail.size()<2||tail.get(0)!=1909||tail.get(1)!=1921||!available.getAsBoolean())return Optional.empty();
        int start=cursor.start();String typed=input.substring(start);List<String> choices;
        switch(tail.getLast()){
            case 1921 -> choices=StockTemplatePlacement.NAMES.stream().filter(id->!id.equals(typed)&&StockSuggestionMatches.resource(typed,id)).toList();
            case 1922 -> choices=StockCoordinateSuggestions.complete(StockCoordinateSuggestions.Kind.BLOCK,typed);
            case 1923 -> choices=List.of("none","clockwise_90","180","counterclockwise_90").stream().filter(c->StockSuggestionMatches.part(typed.toLowerCase(Locale.ROOT),c)&&!c.equals(typed)).toList();
            case 1924 -> choices=List.of("none","left_right","front_back").stream().filter(c->StockSuggestionMatches.part(typed.toLowerCase(Locale.ROOT),c)&&!c.equals(typed)).toList();
            default -> {return Optional.empty();}
        }
        return Optional.of(StockSuggestionOrder.response(request,start,choices));
    }
}
