package calcite.command;

import calcite.runtime.PreparedCohortService.TicketedWorld;
import calcite.wire.PlayCommandSuggestions;
import java.io.IOException;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/** Actual stock time marker completion, not a hard-coded client choice list. */
public final class StockTimeMarkerSuggestions {
    private StockTimeMarkerSuggestions(){}
    public static Optional<PlayCommandSuggestions.Response> suggestions(PlayCommandSuggestions.Request request,
            int permission,String dimension,TicketedWorld world)throws IOException {
        if(permission<2||permission>4||request.command().length()>32500||!world.stockTimeMarkersAvailable())return Optional.empty();
        String input=request.command(), text=input.startsWith("/")?input.substring(1):input;
        if(!text.startsWith("time ")&&!text.startsWith("execute "))return Optional.empty();
        CommandParser.CompletionCursor at;
        try{
            at=CommandParser.completionCursor(input,permission,r->r.equals("minecraft:world_clock")
                    ?Set.of("minecraft:overworld","minecraft:the_end"):null);
        }catch(CommandParser.UnsupportedArgument unavailable){return Optional.empty();}
        int offset=0;
        while(offset<at.path().size()&&StockCommandTree.supportedExecuteNode(at.path().get(offset)))offset++;
        var tail=at.path().subList(offset,at.path().size());
        String clock;
        int start=Math.min(at.start(),input.length());
        if(at.parent()==2339&&tail.equals(List.of(2338,2339))){
            clock=world.commandClock(dimension).map(calcite.world.SavedWorldClocks.Clock::name).orElse(null);
        }else if(at.parent()==2355&&tail.equals(List.of(2338,2353,2354,2355))){
            String prefix=input.substring(0,start).stripTrailing();
            int which=prefix.lastIndexOf("time of ");
            if(which<0||!prefix.endsWith(" set"))return Optional.empty();
            clock=prefix.substring(which+8,prefix.length()-4);
            if(clock.indexOf(':')<0)clock="minecraft:"+clock;
            else if(clock.startsWith(":"))clock="minecraft"+clock;
        }else return Optional.empty();
        String typed=input.substring(start);
        if(typed.indexOf(' ')>=0)return Optional.empty();
        if(clock==null)return Optional.empty();
        var choices=world.shownTimeMarkers(clock).stream()
                .filter(value->!value.equals(typed)&&StockSuggestionMatches.resource(typed,value)).toList();
        if(choices.isEmpty())return Optional.empty(); // numeric time-unit sibling still gets its turn
        return Optional.of(StockSuggestionOrder.response(request,start,choices));
    }
}
