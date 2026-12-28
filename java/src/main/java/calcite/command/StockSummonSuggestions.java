package calcite.command;

// Native #1808 provider kind 2, limited to the actual ordinary stock summon owner.
import calcite.wire.PlayCommandSuggestions;
import calcite.world.StockFarmSpawn;
import java.util.*;
import java.util.function.BooleanSupplier;

public final class StockSummonSuggestions {
    private StockSummonSuggestions(){}
    public static Optional<PlayCommandSuggestions.Response> suggestions(PlayCommandSuggestions.Request request,int permission,BooleanSupplier available){
        if(permission<2||permission>4||request.command().length()>32500)return Optional.empty();
        String input=request.command(),text=input.startsWith("/")?input.substring(1):input;
        if(!text.startsWith("summon ")&&!(text.startsWith("execute ")&&text.contains(" summon ")))return Optional.empty();
        CommandParser.CompletionCursor cursor;
        try{cursor=CommandParser.completionCursor(input,permission,StockGiveArguments::completionSnapshotNames);}
        catch(CommandParser.UnsupportedArgument unsupported){return Optional.empty();}
        var path=cursor.path();int offset=0;
        while(offset<path.size()&&StockCommandTree.supportedExecuteNode(path.get(offset)))offset++;
        var tail=path.subList(offset,path.size());
        boolean names=tail.equals(List.of(2203)),coordinates=tail.equals(List.of(2203,2204));
        if(!names&&!coordinates||!available.getAsBoolean())return Optional.empty();
        int start=cursor.start();String typed=input.substring(start);
        if(names){
            var choices=StockFarmSpawn.PLAIN_SUMMON.stream()
                    .filter(id->!id.equals(typed)&&StockSuggestionMatches.resource(typed,id))
                    .map(id->new StockSuggestionOrder.Choice(start,input.length(),id,null,"entity."+id.replace(':','.'))).toList();
            return Optional.of(StockSuggestionOrder.mergedResponse(request,List.of(StockSuggestionOrder.create(input,choices))));
        }
        int root=input.lastIndexOf("summon ",start);
        if(root<0)return Optional.empty();
        try{
            String type=calcite.wire.ConfigurationPackets.id(input.substring(root+7,start).strip());
            if(!StockFarmSpawn.PLAIN_SUMMON.contains(type))return Optional.empty();
        }catch(calcite.wire.ProtocolException invalid){return Optional.empty();}
        return Optional.of(StockSuggestionOrder.response(request,start,StockCoordinateSuggestions.complete(StockCoordinateSuggestions.Kind.VECTOR,typed)));
    }
}
