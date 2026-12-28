package calcite.command;

// Stock subset of MIT Calcite command/dispatcher.calx BlockStateParser / ItemParser
// suggestions (#1808, CAL-165). Copyright (c) 2026 Aaen Studios.

import calcite.wire.PlayCommandSuggestions;
import calcite.world.CommandBlockProperties;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

final class StockMaterialSuggestions {
    private StockMaterialSuggestions() {}
    static final int LIMIT=1000; // original answer_suggestion without plugin contributors
    private enum Want { NAME_OR_END, NAME, EQUALS, VALUE, NEXT }
    private enum ItemWant { NOTHING, GIVE_OR_TAKE, TAKE, ASSIGN, NEXT }

    static Optional<PlayCommandSuggestions.Response> suggestions(PlayCommandSuggestions.Request request,
            CommandParser.CompletionCursor at,List<Integer> tail,
            java.util.function.Supplier<java.util.Map<String,List<String>>> blockTags) {
        return switch(at.parent()) {
            // setblock / fill actual block-state argument, not their filter predicates.
            case 2141 -> tail.equals(List.of(2140,2141))?block(request,at.start()):Optional.empty();
            case 1360 -> tail.equals(List.of(1358,1359,1360))?block(request,at.start()):Optional.empty();
            // Native syntactic BlockPredicateArgument hints. This does not change the live executor.
            case 54,126 -> tail.isEmpty()?StockBlockPredicateSuggestions.suggestions(request,at.start(),blockTags):Optional.empty();
            case 1366 -> tail.equals(List.of(1358,1359,1360,1361,1366))?StockBlockPredicateSuggestions.suggestions(request,at.start(),blockTags):Optional.empty();
            case 394 -> tail.equals(List.of(382,383,384,385,394))?StockBlockPredicateSuggestions.suggestions(request,at.start(),blockTags):Optional.empty();
            case 1643 -> tail.equals(List.of(1642,1643))?item(request,at.start()):Optional.empty();
            case 1865 -> tail.equals(List.of(1765,1852,1853,1864,1865))?mineTool(request,at.start()):Optional.empty();
            case 1781 -> tail.equals(List.of(1765,1766,1767,1768,1769,1780,1781))?mineTool(request,at.start()):Optional.empty();
            case 1797 -> tail.equals(List.of(1765,1766,1767,1768,1769,1785,1796,1797))?mineTool(request,at.start()):Optional.empty();
            case 1815 -> tail.equals(List.of(1765,1766,1801,1802,1803,1814,1815))?mineTool(request,at.start()):Optional.empty();
            case 1831 -> tail.equals(List.of(1765,1766,1801,1802,1803,1819,1830,1831))?mineTool(request,at.start()):Optional.empty();
            // item replace/fill/override, entity or block, with an explicit item stack.
            case 1662 -> tail.equals(List.of(1648,1649,1650,1651,1652,1662))?item(request,at.start()):Optional.empty();
            case 1677 -> tail.equals(List.of(1648,1649,1665,1666,1667,1677))?item(request,at.start()):Optional.empty();
            case 1693 -> tail.equals(List.of(1648,1680,1681,1682,1683,1693))?item(request,at.start()):Optional.empty();
            case 1708 -> tail.equals(List.of(1648,1680,1696,1697,1698,1708))?item(request,at.start()):Optional.empty();
            case 1724 -> tail.equals(List.of(1648,1711,1712,1713,1714,1724))?item(request,at.start()):Optional.empty();
            case 1739 -> tail.equals(List.of(1648,1711,1727,1728,1729,1739))?item(request,at.start()):Optional.empty();
            default -> Optional.empty();
        };
    }

    /** Native ItemParser tool argument plus its two literal siblings. The full
     * pinned candidate set is merged before the 1000-entry wire cap. */
    private static Optional<PlayCommandSuggestions.Response> mineTool(PlayCommandSuggestions.Request request,int start){
        String input=request.command();
        String typed=input.substring(start);
        var names=StockGiveArguments.completionItemNames();
        var r=new CommandReader(input,start);
        try{
            String id=r.identifier();
            if(java.util.Collections.binarySearch(names,id)>=0)return item(request,start);
        }catch(CommandReader.Syntax invalid){/* partial resource */}
        if(typed.indexOf(' ')>=0)return Optional.empty();
        var choices=resources(typed,names,Integer.MAX_VALUE).stream()
                .map(v->StockSuggestionOrder.Choice.text(start,input.length(),v)).toList();
        return Optional.of(StockSuggestionOrder.mergedResponse(request,List.of(
                StockSuggestionOrder.create(input,choices),StockSuggestionOrder.literal(input,start,"mainhand"),
                StockSuggestionOrder.literal(input,start,"offhand"))));
    }

    private static Optional<PlayCommandSuggestions.Response> item(PlayCommandSuggestions.Request request,int start) {
        var r=new CommandReader(request.command(),start);
        String key;
        try {key=r.identifier();}
        catch(CommandReader.Syntax invalid){return resource(request,start,StockGiveArguments.completionItemNames());}
        var names=StockGiveArguments.completionItemNames();
        if(java.util.Collections.binarySearch(names,key)<0)return resource(request,start,names);
        if(!r.more())return reply(request,r.at,List.of("["));
        if(r.peek()!='[')return Optional.empty();
        // Native ItemParser.State's suggestion cursor, after an item ID already
        // recognized by the projected give/replace/fill/override owner.
        r.at++;
        ItemWant want=ItemWant.GIVE_OR_TAKE;
        var components=StockGiveArguments.completionComponentNames();
        var seen=new HashSet<String>();
        while(r.more()&&r.peek()!=']') {
            space(r);
            boolean removal=r.peek()=='!';
            if(removal){r.at++;want=ItemWant.TAKE;}
            int before=r.at;
            String component;
            try {component=r.identifier();}
            catch(CommandReader.Syntax invalid){break;}
            if(java.util.Collections.binarySearch(components,component)<0){r.at=before;break;}
            // Native leaves the cursor after a repeated component's identifier.
            if(!seen.add(component))break;
            if(removal) {
                want=ItemWant.NOTHING;
                space(r);
            } else {
                want=ItemWant.ASSIGN;
                space(r);
                if(r.peek()!='=')break;
                r.at++;
                want=ItemWant.NOTHING;
                space(r);
                before=r.at;
                try {
                    var value=r.snbt(false);
                    StockGiveArguments.completionComponentValue(r,component,value,before);
                } catch(CommandReader.Syntax|CommandParser.UnsupportedArgument invalid){
                    r.at=before;break;
                }
                space(r);
            }
            want=ItemWant.NEXT;
            if(r.peek()!=',')break;
            r.at++;space(r);want=ItemWant.GIVE_OR_TAKE;
        }
        if(r.peek()==']'&&(want==ItemWant.NEXT||want==ItemWant.GIVE_OR_TAKE))
            return reply(request,r.at+1,List.of());
        String typed=r.text.substring(r.at);
        var choices=new ArrayList<String>();
        switch(want) {
            case GIVE_OR_TAKE,TAKE -> {
                if(want==ItemWant.GIVE_OR_TAKE&&!typed.equals("!"))choices.add("!");
                String ending=want==ItemWant.GIVE_OR_TAKE?"=":"";
                for(String component:components)
                    if(StockSuggestionMatches.resource(typed,component)&&!typed.equals(component+ending))
                        choices.add(component+ending);
            }
            case ASSIGN -> {if(typed.isEmpty())choices.add("=");}
            case NEXT -> {if(typed.isEmpty()){choices.add(",");choices.add("]");}}
            case NOTHING -> {}
        }
        choices.sort(String.CASE_INSENSITIVE_ORDER);
        return reply(request,r.at,choices);
    }

    private static Optional<PlayCommandSuggestions.Response> block(PlayCommandSuggestions.Request request,int start) {
        var r=new CommandReader(request.command(),start);
        String key;
        try {key=r.identifier();}
        catch(CommandReader.Syntax invalid){return resource(request,start,CommandBlockProperties.names());}
        if(!CommandBlockProperties.defined(key))return resource(request,start,CommandBlockProperties.names());
        var props=CommandBlockProperties.choices(key);
        if(!r.more())return reply(request,r.at,props.isEmpty()?List.of():List.of("["));
        // Live setblock/fill do not yet own block-entity NBT input or quoted
        // property keys/values. Keep completion within their plain state slice.
        if(r.peek()!='[')return Optional.empty();
        r.at++;
        space(r);
        var given=new HashSet<String>();
        Want want=Want.NAME_OR_END;
        CommandBlockProperties.Choices chosen=null;
        while(r.more()&&r.peek()!=']') {
            space(r);
            int before=r.at;
            if(quoted(r.peek()))return Optional.empty();
            String name=r.quotedOrWord();
            chosen=property(props,name);
            if(chosen==null||given.contains(name)){
                r.at=before;
                break;
            }
            space(r);
            want=Want.EQUALS;
            if(!r.more()||r.peek()!='=')break;
            r.at++;
            space(r);
            want=Want.VALUE;
            before=r.at;
            if(quoted(r.peek()))return Optional.empty();
            String value=r.quotedOrWord();
            if(!CommandBlockProperties.accepts(key,name,value)){
                r.at=before;
                break;
            }
            given.add(name);
            want=Want.NEXT;
            space(r);
            if(!r.more()||r.peek()!=',')break;
            r.at++;
            want=Want.NAME;
        }
        // A closed property list has no remaining stock state choices.
        if(r.more()&&r.peek()==']'&&(want==Want.NEXT||want==Want.NAME_OR_END||want==Want.NAME))
            return reply(request,r.at+1,List.of());
        String typed=r.text.substring(r.at),lower=typed.toLowerCase(Locale.ROOT);
        var values=new ArrayList<String>();
        boolean numeric=false;
        switch(want) {
            case NAME_OR_END,NAME -> {
                if(want==Want.NAME_OR_END&&typed.isEmpty())values.add("]");
                for(var prop:props)
                    if(!given.contains(prop.name())&&prop.name().startsWith(lower))values.add(prop.name()+"=");
            }
            case EQUALS -> {if(typed.isEmpty())values.add("=");}
            case VALUE -> {
                if(chosen!=null) {
                    values.addAll(chosen.values());
                    numeric=chosen.numeric();
                }
            }
            case NEXT -> {
                if(typed.isEmpty()){
                    values.add("]");
                    if(given.size()<props.size())values.add(",");
                }
            }
        }
        // Native IntegerSuggestion compares numerically; string values are lexical.
        if(!numeric)values.sort(String.CASE_INSENSITIVE_ORDER);
        if(!numeric)values.removeIf(typed::equals);
        return reply(request,r.at,values);
    }

    private static boolean quoted(char c){return c=='\''||c=='"';}
    private static CommandBlockProperties.Choices property(List<CommandBlockProperties.Choices> props,String key) {
        for(var prop:props)if(prop.name().equals(key))return prop;
        return null;
    }
    private static void space(CommandReader r){while(r.more()&&Character.isWhitespace(r.peek()))r.at++;}

    private static Optional<PlayCommandSuggestions.Response> resource(PlayCommandSuggestions.Request request,int start,
            List<String> names) {
        String typed=request.command().substring(start);
        if(typed.indexOf(' ')>=0)return Optional.empty();
        return reply(request,start,resources(typed,names,LIMIT));
    }

    /** Sorted known identifiers, bounded by the remaining response capacity. */
    static List<String> resources(String typed,List<String> names,int limit) {
        var found=new ArrayList<String>();
        for(String name:names) {
            if(found.size()==limit)break;
            if(!name.equals(typed)&&StockSuggestionMatches.resource(typed,name))found.add(name);
        }
        return found;
    }

    static Optional<PlayCommandSuggestions.Response> reply(PlayCommandSuggestions.Request request,int start,
            List<String> values) {
        return Optional.of(values.isEmpty()?new PlayCommandSuggestions.Response(request.id(),0,0,List.of())
                :new PlayCommandSuggestions.Response(request.id(),start,request.command().length()-start,values));
    }
}
