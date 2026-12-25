package calcite.command;

// Coordinate completion from MIT Calcite command/dispatcher.calx (#1780).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.PlayCommandSuggestions;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/** Coordinate completions for already supported stock block and execute paths. */
public final class StockCoordinateSuggestions {
    private StockCoordinateSuggestions() {}

    public enum Kind {
        BLOCK(3,true), VECTOR(3,false), COLUMN(2,true), VECTOR_XZ(2,false);
        final int axes;
        final boolean integers;
        Kind(int axes,boolean integers){this.axes=axes;this.integers=integers;}
        void parse(CommandReader reader){
            reader.coordinates(axes,integers,true,axes==3?"argument.pos3d.incomplete":"argument.pos2d.incomplete");
        }
    }

    /** Native suggest_coordinates, selecting a whole candidate before emitting prefixes. */
    public static List<String> complete(Kind kind,String typed) {
        if(typed.length()>32500)return List.of();
        var words=new ArrayList<>(Arrays.asList(typed.split(" ",-1)));
        while(!words.isEmpty()&&words.getLast().isEmpty())words.removeLast();
        if(words.isEmpty()&&!typed.isEmpty())return List.of();
        String mark=typed.startsWith("^")?"^":"~";
        var candidates=new ArrayList<String>(kind.axes);
        while(words.size()<kind.axes){
            words.add(mark);
            candidates.add(String.join(" ",words));
        }
        if(candidates.isEmpty())return List.of();
        try {
            String last=candidates.getLast();
            var reader=new CommandReader(last,0);
            kind.parse(reader);
            if(reader.more())return List.of();
        }catch(CommandReader.Syntax invalid){return List.of();}
        String lower=typed.toLowerCase(Locale.ROOT);
        // Native Builder.suggest_matching excludes an exactly typed result.
        return candidates.stream().filter(v->!v.equals(typed)
                &&StockSuggestionMatches.part(lower,v.toLowerCase(Locale.ROOT))).toList();
    }

    /**
     * Only routes whose coordinate arguments the current owner implements. Existing
     * plugin, recipe, stopwatch and trigger suggestions are not replaced. A result
     * never grants command execution or changes operator eligibility.
     */
    public static Optional<PlayCommandSuggestions.Response> suggestions(
            PlayCommandSuggestions.Request request,int permission) {
        if(permission<2||permission>4)return Optional.empty();
        String command=request.command();
        int slash=command.startsWith("/")?1:0;
        String text=command.substring(slash);
        if(text.startsWith("setblock "))return group(request,slash+9,Kind.BLOCK,1);
        if(text.startsWith("fill "))return group(request,slash+5,Kind.BLOCK,2);
        if(text.startsWith("clone "))return group(request,slash+6,Kind.BLOCK,3);
        for(String action:List.of("replace","modify","fill","override")) {
            String prefix="item "+action+" block ";
            if(text.startsWith(prefix))return group(request,slash+prefix.length(),Kind.BLOCK,1);
        }
        if(text.startsWith("execute positioned "))return group(request,slash+19,Kind.VECTOR,1);
        if(text.startsWith("execute if block "))return group(request,slash+17,Kind.BLOCK,1);
        if(text.startsWith("execute unless block "))return group(request,slash+21,Kind.BLOCK,1);
        return Optional.empty();
    }

    private static Optional<PlayCommandSuggestions.Response> group(
            PlayCommandSuggestions.Request request,int start,Kind kind,int groups) {
        String text=request.command();
        for(int i=0;i<groups;i++) {
            var reader=new CommandReader(text,start);
            try {kind.parse(reader);}
            catch(CommandReader.Syntax invalid){return at(request,kind,start);}
            if(!reader.more()||reader.peek()!=' ')return at(request,kind,start);
            // Only complete a subsequent coordinate triple after the first was fully
            // parsed. Leave later block names, filters and command tails untouched.
            start=reader.at+1;
        }
        return Optional.empty();
    }

    private static Optional<PlayCommandSuggestions.Response> at(
            PlayCommandSuggestions.Request request,Kind kind,int start) {
        var found=complete(kind,request.command().substring(start));
        // Brigadier merges an empty suggestion set to StringRange.at(0).
        return Optional.of(found.isEmpty()
                ?new PlayCommandSuggestions.Response(request.id(),0,0,List.of())
                :new PlayCommandSuggestions.Response(request.id(),start,request.command().length()-start,found));
    }
}
