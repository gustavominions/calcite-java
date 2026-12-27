package calcite.command;

// Supported resource and item-predicate slice of MIT Calcite command/dispatcher.calx
// and command/item_test.calx, #1808. Copyright (c) 2026 Aaen Studios.

import calcite.wire.PlayCommandSuggestions;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.Function;
import java.util.function.Supplier;

final class StockTargetSuggestions {
    private StockTargetSuggestions() {}
    static Optional<PlayCommandSuggestions.Response> suggestions(PlayCommandSuggestions.Request request,
            CommandParser.CompletionCursor at,List<Integer> tail,Supplier<Set<String>> tags,
            Predicate<String> booleanRule,Function<String,Set<Integer>> enchantmentTags) {
        int start=at.start();
        if(at.parent()==1899&&tail.equals(List.of(1899))) {
            String typed=request.command().substring(start);
            if(typed.indexOf(' ')>=0)return Optional.empty();
            return StockMaterialSuggestions.reply(request,start,StockMaterialSuggestions.resources(
                    typed,StockParticleArguments.completionNames(),StockMaterialSuggestions.LIMIT));
        }
        if((at.parent()==379&&tail.equals(List.of(378,379)))||
                ((at.parent()==111||at.parent()==183)&&tail.isEmpty()))
            return predicate(request,start,tags,enchantmentTags);
        // gamerule literal's next argument is boolean only if the actual owner has
        // this stock rule and its codec isn't numeric. Other native argument types
        // and unavailable rules keep the existing behavior.
        if(tail.equals(List.of(1405,at.parent()))) {
            String name=CommandParser.completionNodeName(at.parent());
            if(!name.startsWith("minecraft:")||!booleanRule.test(name.substring(10)))return Optional.empty();
            String given=request.command().substring(start),typed=given.toLowerCase(Locale.ROOT);
            var found=List.of("false","true").stream().filter(v->!v.equals(given)&&v.startsWith(typed)).toList();
            return StockMaterialSuggestions.reply(request,start,found);
        }
        return Optional.empty();
    }

    /** ItemPredicate's item/tag/wildcard projection and native condition visitor. */
    private static Optional<PlayCommandSuggestions.Response> predicate(
            PlayCommandSuggestions.Request request,int start,Supplier<Set<String>> tags,Function<String,Set<Integer>> enchantmentTags) {
        var r=new CommandReader(request.command(),start);
        space(r);
        start=r.at;
        if(r.peek()=='#') {
            r.at++;
            // The current live owner takes a tag as one token. Do not offer
            // completions inside a separated '#' and identifier.
            if(r.more()&&Character.isWhitespace(r.peek()))return Optional.empty();
            int from=r.at;
            String id=null;
            try {id=r.identifier();}
            catch(CommandReader.Syntax invalid) {r.at=from;}
            var known=tags.get();
            if(r.at>from&&known.contains(id))return afterType(request,r,start,enchantmentTags);
            String given=request.command().substring(from);
            if(given.indexOf(' ')>=0)return Optional.empty();
            return StockMaterialSuggestions.reply(request,from,StockMaterialSuggestions.resources(
                    given,known.stream().sorted().toList(),StockMaterialSuggestions.LIMIT));
        }
        if(r.peek()=='*') {
            r.at++;
            return afterType(request,r,start,enchantmentTags);
        }
        String id=null;
        try {id=r.identifier();}
        catch(CommandReader.Syntax invalid){r.at=start;}
        var names=StockGiveArguments.completionItemNames();
        if(r.at>start&&id!=null&&java.util.Collections.binarySearch(names,id)>=0)
            return afterType(request,r,start,enchantmentTags);
        String given=request.command().substring(start);
        if(given.indexOf(' ')>=0)return Optional.empty();
        // At an empty type, merge native alternatives before capping the registry
        // list: # and * precede all canonical identifiers in the native sort.
        var found=new ArrayList<String>();
        if(given.isEmpty()){found.add("#");found.add("*");}
        found.addAll(StockMaterialSuggestions.resources(given,names,StockMaterialSuggestions.LIMIT-found.size()));
        return StockMaterialSuggestions.reply(request,start,found);
    }

    private static Optional<PlayCommandSuggestions.Response> afterType(PlayCommandSuggestions.Request request,CommandReader r,
            int operandStart,Function<String,Set<Integer>> enchantmentTags) {
        int typeEnd=r.at;
        space(r);
        if(!r.more())return StockMaterialSuggestions.reply(request,r.at,List.of("["));
        // The actual owner consumes the whole predicate as one balanced token.
        if(r.at!=typeEnd||r.peek()!='[')return Optional.empty();
        r.at++;
        return StockItemPredicateSuggestions.conditions(request,r,operandStart,enchantmentTags);
    }
    private static void space(CommandReader r){while(r.more()&&Character.isWhitespace(r.peek()))r.at++;}
}
