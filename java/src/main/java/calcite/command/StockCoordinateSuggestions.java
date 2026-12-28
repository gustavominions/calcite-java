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
        if(permission<2||permission>4||request.command().length()>32500)return Optional.empty();
        String command=request.command();
        int slash=command.startsWith("/")?1:0;
        String text=command.substring(slash);
        if(text.startsWith("setblock "))return group(request,slash+9,Kind.BLOCK,1);
        if(text.startsWith("fill "))return group(request,slash+5,Kind.BLOCK,2);
        if(text.startsWith("clone "))return group(request,slash+6,Kind.BLOCK,3);
        for(String action:List.of("replace","modify","fill","override")) {
            String prefix="item "+action+" block ";
            if(text.startsWith(prefix)){
                var direct=group(request,slash+prefix.length(),Kind.BLOCK,1);
                if(direct.isPresent())return direct;
            }
        }
        // The native cursor owns execute's exact redirect boundary. A
        // fallback literal prefix must not claim a parsed unprojected
        // sibling such as positioned over or if loaded.
        if(text.startsWith("execute "))return parsed(request,permission);
        if(!text.startsWith("item ")&&!text.startsWith("particle ")&&!text.startsWith("loot ")&&!text.startsWith("playsound "))
            return Optional.empty();
        return parsed(request,permission);
    }

    /** Follow the already projected execute redirects and the supported item/loot source
     * branches. The pinned parser supplies the argument boundary, including nested
     * commands; don't split selector, quoted or NBT text on an apparent literal. */
    private static Optional<PlayCommandSuggestions.Response> parsed(
            PlayCommandSuggestions.Request request,int permission) {
        CommandParser.CompletionCursor cursor;
        try {cursor=CommandParser.completionCursor(request.command(),permission,name->null);}
        catch(CommandParser.UnsupportedArgument unported){return Optional.empty();}
        var path=cursor.path();
        int offset=0;
        while(offset<path.size()&&StockCommandTree.supportedExecuteNode(path.get(offset)))offset++;
        var tail=path.subList(offset,path.size());
        Kind kind=switch(cursor.parent()){
            case 307 -> offset>0&&tail.isEmpty()?Kind.VECTOR:null;
            case 1900 -> tail.equals(List.of(1899,1900))?Kind.VECTOR:null;
            // Centered position and uncentered delta differ only when evaluated, not parsed.
            case 1901 -> tail.equals(List.of(1899,1900,1901))?Kind.VECTOR:null;
            case 1932,1938,1944,1950,1956,1962,1968,1974,1980,1986,1992 ->
                    tail.equals(List.of(1929,1930,cursor.parent()-1,cursor.parent()))?Kind.VECTOR:null;
            case 53,125 -> offset>0&&tail.isEmpty()?Kind.BLOCK:null;
            case 2140 -> tail.equals(List.of(2140))?Kind.BLOCK:null;
            // Only the actual projected loot give/players/mine branch;
            // unprojected loot targets do not gain a coordinate route.
            case 1864 -> tail.equals(List.of(1765,1852,1853,1864))?Kind.BLOCK:null;
            case 1801 -> tail.equals(List.of(1765,1766,1801))?Kind.BLOCK:null;
            case 1780 -> tail.equals(List.of(1765,1766,1767,1768,1769,1780))?Kind.BLOCK:null;
            case 1796 -> tail.equals(List.of(1765,1766,1767,1768,1769,1785,1796))?Kind.BLOCK:null;
            case 1814 -> tail.equals(List.of(1765,1766,1801,1802,1803,1814))?Kind.BLOCK:null;
            case 1830 -> tail.equals(List.of(1765,1766,1801,1802,1803,1819,1830))?Kind.BLOCK:null;
            case 1358,1359 -> tail.equals(List.of(1358))
                    ||tail.equals(List.of(1358,1359))?Kind.BLOCK:null;
            case 382,383,384 -> tail.equals(List.of(382))
                    ||tail.equals(List.of(382,383))||tail.equals(List.of(382,383,384))?Kind.BLOCK:null;
            case 1665,1696,1727,1747,1658,1673,1689,1704,1720,1735 ->
                    !tail.isEmpty()&&tail.getFirst()==1648?Kind.BLOCK:null;
            default -> null;
        };
        if(kind==null)return Optional.empty();
        int start=Math.min(cursor.start(),request.command().length());
        if(cursor.parent()==307) {
            // Native sibling literal "as" is part of the projected stock execute
            // tree. "over" isn't: it requires a heightmap owner not implemented here.
            String typed=request.command().substring(start);
            var matches=new ArrayList<>(complete(kind,typed));
            if(!typed.equals("as")&&"as".startsWith(typed.toLowerCase(Locale.ROOT)))matches.add("as");
            matches.sort(java.util.Comparator.comparing(x->x.toLowerCase(Locale.ROOT)));
            return response(request,start,List.copyOf(matches));
        }
        return at(request,kind,start);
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
        return response(request,start,complete(kind,request.command().substring(start)));
    }

    private static Optional<PlayCommandSuggestions.Response> response(
            PlayCommandSuggestions.Request request,int start,List<String> found) {
        // Brigadier merges an empty suggestion set to StringRange.at(0).
        return Optional.of(found.isEmpty()
                ?new PlayCommandSuggestions.Response(request.id(),0,0,List.of())
                :new PlayCommandSuggestions.Response(request.id(),start,request.command().length()-start,found));
    }
}
