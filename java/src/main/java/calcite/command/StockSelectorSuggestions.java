package calcite.command;

// Source: MIT Calcite command/selector.calx selector_hint and command/dispatcher.calx suggest_entities.
import calcite.wire.PlayCommandSuggestions;
import java.util.*;
import java.util.function.Supplier;

/** Native syntactic hints, not a live selector or an entity lookup. */
final class StockSelectorSuggestions {
    private static final class Pinned{static final Set<String> ENTITIES=CommandGrammar.load().entities;}
    private static final String SELECTOR="argument.entity.selector.",OPTION="argument.entity.options.";
    private static final Map<String,String> PICKS=Map.of("@p","nearestPlayer","@a","allPlayers","@r","randomPlayer",
            "@s","self","@e","allEntities","@n","nearestEntity");

    static PlayCommandSuggestions.Response response(PlayCommandSuggestions.Request request,int start,
            Supplier<List<String>> players,Supplier<Set<String>> tags){
        String command=request.command();
        var r=new CommandReader(command,start);
        var h=CommandSelectors.suggestionHint(r,Pinned.ENTITIES,true);
        var choices=new ArrayList<StockSuggestionOrder.Choice>();
        int end=command.length();
        int at=h.at();
        switch(h.hint()){
            case NAME_OR_SELECTOR, NAME -> {
                at=h.hint()==CommandSelectors.Hint.NAME?h.start():at;
                String typed=command.substring(at).toLowerCase(Locale.ROOT);
                for(String n:players.get())if(StockSuggestionMatches.part(typed,n.toLowerCase(Locale.ROOT)))
                    suggest(choices,command,at,n,null);
                if(h.hint()==CommandSelectors.Hint.NAME_OR_SELECTOR)
                    picks(choices,command,at);
            }
            case SELECTOR -> picks(choices,command,at-1);
            case OPEN_OPTIONS -> suggest(choices,command,at,"[",null);
            case KEY ->{
                String typed=command.substring(at).toLowerCase(Locale.ROOT);
                for(String key:h.keys())if(key.startsWith(typed))
                    suggest(choices,command,at,key+"=",OPTION+key+".description");
            }
            case NEXT_OR_CLOSE ->{
                suggest(choices,command,at,",",null);suggest(choices,command,at,"]",null);
            }
            case SORT -> {
                String typed=command.substring(at).toLowerCase(Locale.ROOT);
                for(String value:List.of("nearest","furthest","random","arbitrary"))
                    if(StockSuggestionMatches.part(typed,value))suggest(choices,command,at,value,null);
            }
            case MODES -> {
                String typed=command.substring(at).toLowerCase(Locale.ROOT);
                boolean bang=typed.startsWith("!");
                String prefix=bang?typed.substring(1):typed;
                for(String mode:List.of("survival","creative","adventure","spectator"))if(mode.startsWith(prefix)){
                    if(h.modesNegative()&&(typed.isEmpty()||bang))suggest(choices,command,at,"!"+mode,null);
                    if(h.modesPositive()&&!bang)suggest(choices,command,at,mode,null);
                }
            }
            case TYPES ->{
                String typed=command.substring(at).toLowerCase(Locale.ROOT);
                if(h.typesNegative())resources(choices,command,at,typed,Pinned.ENTITIES,"!");
                if(h.typesPositive())resources(choices,command,at,typed,Pinned.ENTITIES,"");
                if(h.typesNegative()){
                    var remaining=new HashSet<>(tags.get());remaining.removeAll(h.usedTags());
                    resources(choices,command,at,typed,remaining,"#");
                    resources(choices,command,at,typed,remaining,"!#");
                }
            }
            case NOTHING -> {}
        }
        var ordered=StockSuggestionOrder.create(command,choices);
        var texts=new ArrayList<String>();var tips=new HashMap<Integer,String>();
        for(var choice:ordered.choices()){
            if(texts.size()==StockSuggestionOrder.STOCK_LIMIT)break;
            if(choice.tooltipKey()!=null)tips.put(texts.size(),choice.tooltipKey());
            texts.add(choice.text());
        }
        return new PlayCommandSuggestions.Response(request.id(),ordered.start(),ordered.end()-ordered.start(),texts,tips);
    }
    private static void picks(List<StockSuggestionOrder.Choice> choices,String command,int at){
        for(var pick:PICKS.entrySet())suggest(choices,command,at,pick.getKey(),SELECTOR+pick.getValue());
    }
    private static void resources(List<StockSuggestionOrder.Choice> choices,String command,int at,String typed,
            Set<String> names,String prefix){
        int common=0;
        while(common<typed.length()&&common<prefix.length()&&typed.charAt(common)==prefix.charAt(common))common++;
        if(!prefix.isEmpty()&&!typed.isEmpty()&&common==0)return;
        String rest=typed.substring(common);
        for(String id:names)if(StockSuggestionMatches.resource(rest,id))suggest(choices,command,at,prefix+id,null);
    }
    private static void suggest(List<StockSuggestionOrder.Choice> choices,String command,int at,String text,String tip){
        if(at>=0&&at<=command.length()&&!text.equals(command.substring(at)))
            choices.add(new StockSuggestionOrder.Choice(at,command.length(),text,null,tip));
    }
}
