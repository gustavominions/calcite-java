package calcite.command;

// Native MIT Calcite command/item_test.calx LongestOnly suggestion collector,
// native detached item predicate codecs (#1808, CAL-255).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.PlayCommandSuggestions;
import calcite.wire.NbtCodec.Tag;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;

/** The native longest-error cursor, not an executable predicate or new command path. */
final class StockItemPredicateSuggestions {
    private final CommandReader r;
    private static final class Types{
        static final CommandGrammar GRAMMAR=CommandGrammar.load();
        static final Set<String> SAVED=GRAMMAR.registries.get("minecraft:data_component_type");
        static final Set<String> PREDICATE=GRAMMAR.registries.get("minecraft:data_component_predicate_type");
        static final Set<String> ANY=GRAMMAR.registries.get("minecraft:any_data_component_type");
        static final List<String> NAMES=java.util.stream.Stream.concat(java.util.stream.Stream.of("minecraft:count"),
                java.util.stream.Stream.concat(SAVED.stream(),PREDICATE.stream())).distinct().sorted().toList();
    }
    private final List<String> names=Types.NAMES;
    private int longest=-1;
    private boolean namesWanted;
    private final Set<Character> marks=new TreeSet<>();
    private final Function<String,Set<Integer>> enchantmentTags;
    private StockItemPredicateSuggestions(CommandReader reader,Function<String,Set<Integer>> enchantmentTags){
        r=reader;this.enchantmentTags=enchantmentTags;
    }

    static Optional<PlayCommandSuggestions.Response> conditions(PlayCommandSuggestions.Request request,CommandReader reader,
            int operandStart,Function<String,Set<Integer>> enchantmentTags){
        // The actual command predicate has this existing input budget. Do not
        // advertise a longer operand or add recursive grammar expansion.
        if(request.command().length()-operandStart>4096)return Optional.empty();
        var visit=new StockItemPredicateSuggestions(reader,enchantmentTags);
        int start=reader.at;
        if(!visit.list(','))reader.at=start;
        visit.character(']',true);
        visit.reach(reader.at);
        String typed=request.command().substring(visit.longest);
        var choices=new ArrayList<String>();
        for(char c:visit.marks){
            String mark=Character.toString(c);
            if(!mark.equals(typed)&&mark.startsWith(typed))choices.add(mark);
        }
        if(visit.namesWanted)choices.addAll(StockMaterialSuggestions.resources(typed,visit.names,
                StockMaterialSuggestions.LIMIT-choices.size()));
        choices.sort(String.CASE_INSENSITIVE_ORDER);
        return StockMaterialSuggestions.reply(request,visit.longest,List.copyOf(choices));
    }
    private void reach(int cursor){
        if(cursor>longest){longest=cursor;namesWanted=false;marks.clear();}
    }
    private void wantNames(int cursor){reach(cursor);if(cursor==longest)namesWanted=true;}
    private void wantMark(int cursor,char mark,boolean admitted){reach(cursor);if(admitted&&cursor==longest)marks.add(mark);}
    private void space(){while(r.more()&&Character.isWhitespace(r.peek()))r.at++;}
    private boolean character(char c,boolean admitted){
        space();if(r.peek()==c){r.at++;return true;}
        wantMark(r.at,c,admitted);return false;
    }
    /** Native ordered alternatives and conditions, flattened to bounded loops. */
    private boolean list(char separator){
        if(!(separator==','?list('|'):term()))return false;
        while(true){
            int mark=r.at;
            if(!character(separator,true)||!(separator==','?list('|'):term())){r.at=mark;return true;}
        }
    }
    private boolean term(){
        int mark=r.at;
        if(test())return true;
        r.at=mark;
        if(character('!',true)&&test())return true;
        r.at=mark;return false;
    }
    private String type(boolean predicate){
        space();int start=r.at;
        try{
            String id=r.identifier();
            if(r.at>start&&(id.equals("minecraft:count")||(predicate?Types.ANY.contains(id)||Types.PREDICATE.contains(id):Types.SAVED.contains(id))))return id;
        }catch(CommandReader.Syntax invalid){r.at=start;}
        wantNames(start);return null;
    }
    private boolean test(){
        int mark=r.at;
        String name=type(false);
        if(name!=null&&character('=',true))return value(name,false);
        r.at=mark;
        name=type(true);
        if(name!=null&&character('~',true))return value(name,true);
        r.at=mark;
        return type(false)!=null;
    }
    private boolean value(String name,boolean partial){
        space();int start=r.at;
        final Tag value;
        try{value=r.snbt(false);}
        catch(CommandReader.Syntax invalid){reach(start);return false;}
        // Keep verified holder checks for already supported live enchantment
        // predicates. Otherwise the syntax-only detached command codec gives
        // the native grammar hints, including Unit.CODEC. Execution is unchanged.
        boolean valid;
        if(partial&&(name.equals("minecraft:enchantments")||name.equals("minecraft:stored_enchantments")))
            valid=StockItemTest.completionValue(name,value,true,enchantmentTags);
        else valid=CommandItemPredicateArgument.completionValue(name,value,partial,Types.GRAMMAR,StockGiveArguments::completionSnapshotNames);
        if(!valid){reach(r.at);return false;}
        return true;
    }
}
