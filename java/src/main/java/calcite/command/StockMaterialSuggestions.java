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

    static Optional<PlayCommandSuggestions.Response> suggestions(PlayCommandSuggestions.Request request,
            CommandParser.CompletionCursor at,List<Integer> tail) {
        return switch(at.parent()) {
            // setblock / fill actual block-state argument, not their filter predicates.
            case 2141 -> tail.equals(List.of(2140,2141))?block(request,at.start()):Optional.empty();
            case 1360 -> tail.equals(List.of(1358,1359,1360))?block(request,at.start()):Optional.empty();
            case 1643 -> tail.equals(List.of(1642,1643))?item(request,at.start()):Optional.empty();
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

    private static Optional<PlayCommandSuggestions.Response> item(PlayCommandSuggestions.Request request,int start) {
        var r=new CommandReader(request.command(),start);
        String key;
        try {key=r.identifier();}
        catch(CommandReader.Syntax invalid){return resource(request,start,StockGiveArguments.completionItemNames());}
        var names=StockGiveArguments.completionItemNames();
        if(java.util.Collections.binarySearch(names,key)<0)return resource(request,start,names);
        if(!r.more())return reply(request,r.at,List.of("["));
        // Component patches exist in the owner only for selected codecs. Do not
        // claim the native component completion visitor or suggest unsupported codecs.
        return Optional.empty();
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
