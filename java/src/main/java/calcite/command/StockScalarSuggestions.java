package calcite.command;

// Port of MIT Calcite command/dispatcher.calx, CAL-165 / #1808.
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.PlayCommandSuggestions;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/** Stock game-mode, execute-anchor and time-unit completions (not execution). */
public final class StockScalarSuggestions {
    private StockScalarSuggestions() {}
    private static final List<String> MODES=List.of("adventure","creative","spectator","survival");
    private static final List<String> ANCHORS=List.of("eyes","feet");
    private static final List<String> UNITS=List.of("","d","s","t");
    private static final Set<String> CLOCKS=Set.of("minecraft:overworld","minecraft:the_end");

    public static Optional<PlayCommandSuggestions.Response> suggestions(
            PlayCommandSuggestions.Request request,int permission) {
        if(permission<2||permission>4||request.command().length()>32500)return Optional.empty();
        String command=request.command();
        String text=command.startsWith("/")?command.substring(1):command;
        // Do not parse unrelated command families or intercept their suggestion providers.
        if(!(text.startsWith("gamemode ")||text.startsWith("execute ")
                ||text.startsWith("time ")||text.startsWith("weather ")))return Optional.empty();

        CommandParser.CompletionCursor at;
        try {
            at=CommandParser.completionCursor(command,permission,
                    registry->registry.equals("minecraft:world_clock")?CLOCKS:null);
        } catch(CommandParser.UnsupportedArgument unported) {
            return Optional.empty();
        }

        // Node IDs refer to the pinned command grammar. Only paths already handled by
        // the current live owners are admitted. Native executes other paths as well.
        var path=at.path();
        int offset=0;
        while(offset<path.size()&&StockCommandTree.supportedExecuteNode(path.get(offset)))offset++;
        List<Integer> tail=path.subList(offset,path.size());
        List<String> candidates;
        boolean time;
        switch(at.parent()) {
            case 1402 -> { // gamemode
                if(!tail.equals(List.of(1402)))return Optional.empty();
                candidates=MODES;time=false;
            }
            case 324 -> { // execute anchored (not unsupported execute facing entity)
                if(!tail.isEmpty())return Optional.empty();
                candidates=ANCHORS;time=false;
            }
            case 2339,2342 -> {
                if(!tail.equals(List.of(2338,at.parent())))return Optional.empty();
                candidates=UNITS;time=true;
            }
            case 2355,2358 -> {
                if(!tail.equals(List.of(2338,2353,2354,at.parent())))return Optional.empty();
                candidates=UNITS;time=true;
            }
            case 2402,2404,2406 -> {
                if(!tail.equals(List.of(2401,at.parent())))return Optional.empty();
                candidates=UNITS;time=true;
            }
            default -> {return Optional.empty();}
        }
        int start=Math.min(at.start(),command.length());
        if(time) {
            // Read only the numerical prefix, exactly as TimeArgument.listSuggestions
            // does. The unit is its own replacement range, even if the eventual time
            // argument is out of execution bounds; this is not an executor.
            var reader=new CommandReader(command,start);
            try { reader.number("float"); }
            catch(CommandReader.Syntax invalid) {return Optional.of(empty(request));}
            start=reader.at;
        }
        String given=command.substring(start),typed=given.toLowerCase(Locale.ROOT);
        var found=candidates.stream().filter(v->!v.equals(given)
                &&StockSuggestionMatches.part(typed,v)).toList();
        return Optional.of(found.isEmpty()?empty(request):
                new PlayCommandSuggestions.Response(request.id(),start,command.length()-start,found));
    }

    private static PlayCommandSuggestions.Response empty(PlayCommandSuggestions.Request request) {
        return new PlayCommandSuggestions.Response(request.id(),0,0,List.of());
    }
}
