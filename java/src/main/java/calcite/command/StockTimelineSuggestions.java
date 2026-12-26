package calcite.command;

import calcite.runtime.PreparedCohortService.TicketedWorld;
import calcite.wire.PlayCommandSuggestions;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/** Native resource candidates of actual supported time-query branches, with their literal siblings. */
public final class StockTimelineSuggestions {
    private StockTimelineSuggestions(){}
    public static Optional<PlayCommandSuggestions.Response> suggestions(PlayCommandSuggestions.Request request,
            int permission,TicketedWorld world){
        if(permission<2||permission>4||request.command().length()>32500||!world.stockTimeMarkersAvailable())return Optional.empty();
        String input=request.command(),text=input.startsWith("/")?input.substring(1):input;
        if(!text.startsWith("time ")&&!text.startsWith("execute "))return Optional.empty();
        CommandParser.CompletionCursor at;
        try{at=CommandParser.completionCursor(input,permission,registry->switch(registry){
            case "minecraft:world_clock"->Set.of("minecraft:overworld","minecraft:the_end");
            case "minecraft:timeline"->Set.copyOf(world.stockTimelineNames());
            default->null;
        });}catch(CommandParser.UnsupportedArgument unavailable){return Optional.empty();}
        int offset=0;
        while(offset<at.path().size()&&StockCommandTree.supportedExecuteNode(at.path().get(offset)))offset++;
        var tail=at.path().subList(offset,at.path().size());
        int start=Math.min(at.start(),input.length());
        String typed=input.substring(start),lower=typed.toLowerCase(Locale.ROOT);
        if(typed.indexOf(' ')>=0)return Optional.empty();
        var choices=new ArrayList<String>();
        if(tail.equals(List.of(2338,2348))||tail.equals(List.of(2338,2353,2354,2364))){
            for(String name:world.stockTimelineNames())if(!name.equals(typed)&&StockSuggestionMatches.resource(lower,name))choices.add(name);
            for(String literal:at.parent()==2348?List.of("time","gametime"):List.of("time"))
                if(!literal.equals(typed)&&literal.startsWith(lower))choices.add(literal);
        }else if(tail.equals(List.of(2338,2348,2350))||tail.equals(List.of(2338,2353,2354,2364,2366))){
            if(!typed.equals("repetition")&&"repetition".startsWith(lower))choices.add("repetition");
        }else return Optional.empty();
        return Optional.of(StockSuggestionOrder.response(request,start,choices));
    }
}
