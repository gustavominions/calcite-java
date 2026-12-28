package calcite.command;

// Port of MIT Calcite command/dispatcher.calx, CAL-165 / #1808.
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.PlayCommandSuggestions;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import java.util.function.Predicate;
import java.util.function.Function;

/** Stock scalar, named resource and color argument completions (not execution). */
public final class StockScalarSuggestions {
    private StockScalarSuggestions() {}
    private static final List<String> MODES=List.of("adventure","creative","spectator","survival");
    private static final List<String> ANCHORS=List.of("eyes","feet");
    private static final List<String> UNITS=List.of("","d","s","t");
    private static final Set<String> CLOCKS=Set.of("minecraft:overworld","minecraft:the_end");
    private static final List<String> COLORS=List.of("aqua","black","blue","dark_aqua","dark_blue",
            "dark_gray","dark_green","dark_purple","dark_red","gold","gray","green","light_purple","red","white","yellow");
    private static final List<String> HEX=List.of("F00","FF0000");
    private enum Match { PART, TIME, RESOURCE, COLOR }

    private static Set<String> supportedClocks(Set<String> available) {
        return CLOCKS.stream().filter(available::contains).collect(java.util.stream.Collectors.toUnmodifiableSet());
    }

    public static Optional<PlayCommandSuggestions.Response> suggestions(
            PlayCommandSuggestions.Request request,int permission) {
        return suggestions(request,permission,List::of,()->CLOCKS);
    }

    /** Resource inputs are queried only for the matching parser context.
     * Clocks come from the verified stock registry; dimensions from the active world owner. */
    public static Optional<PlayCommandSuggestions.Response> suggestions(
            PlayCommandSuggestions.Request request,int permission,
            Supplier<List<String>> dimensions,Supplier<Set<String>> clocks) {
        return suggestions(request,permission,dimensions,clocks,Set::of,name->false);
    }

    /** Additional owner data is only consulted for the relevant tag/boolean argument. */
    public static Optional<PlayCommandSuggestions.Response> suggestions(
            PlayCommandSuggestions.Request request,int permission,
            Supplier<List<String>> dimensions,Supplier<Set<String>> clocks,
            Supplier<Set<String>> itemTags,Predicate<String> booleanRule) {
        return suggestions(request,permission,dimensions,clocks,itemTags,booleanRule,name->{throw new IllegalArgumentException("unowned enchantment tag");});
    }

    /** Optional existing loot owner resolves only nested enchantment tag operands that are actually typed. */
    public static Optional<PlayCommandSuggestions.Response> suggestions(
            PlayCommandSuggestions.Request request,int permission,
            Supplier<List<String>> dimensions,Supplier<Set<String>> clocks,
            Supplier<Set<String>> itemTags,Predicate<String> booleanRule,Function<String,Set<Integer>> enchantmentTags) {
        return suggestions(request,permission,dimensions,clocks,itemTags,booleanRule,enchantmentTags,java.util.Map::of);
    }
    public static java.util.Map<String,List<String>> completionBlockTags(calcite.wire.PinnedVanillaRegistrySnapshot registry){
        return StockBlockPredicateSuggestions.tags(registry);
    }
    public static Optional<PlayCommandSuggestions.Response> suggestions(
            PlayCommandSuggestions.Request request,int permission,Supplier<List<String>> dimensions,Supplier<Set<String>> clocks,
            Supplier<Set<String>> itemTags,Predicate<String> booleanRule,Function<String,Set<Integer>> enchantmentTags,
            Supplier<java.util.Map<String,List<String>>> blockTags){
        if(permission<2||permission>4||request.command().length()>32500)return Optional.empty();
        String command=request.command();
        String text=command.startsWith("/")?command.substring(1):command;
        // Do not parse unrelated command families or intercept their suggestion providers.
        if(!(text.startsWith("gamemode ")||text.startsWith("execute ")
                ||text.startsWith("time ")||text.startsWith("weather ")||text.startsWith("waypoint modify ")
                ||text.startsWith("setblock ")||text.startsWith("fill ")||text.startsWith("clone ")||text.startsWith("give ")
                ||text.startsWith("item ")||text.startsWith("clear ")||text.startsWith("particle ")||text.startsWith("loot ")
                ||text.startsWith("gamerule ")))return Optional.empty();

        CommandParser.CompletionCursor at;
        try {
            at=CommandParser.completionCursor(command,permission,
                    registry->registry.equals("minecraft:world_clock")?supportedClocks(clocks.get()):StockGiveArguments.completionSnapshotNames(registry));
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
        Match match;
        switch(at.parent()) {
            case 1402 -> { // gamemode
                if(!tail.equals(List.of(1402)))return Optional.empty();
                candidates=MODES;match=Match.PART;
            }
            case 311 -> { // execute positioned over: native HeightmapType.names
                if(!tail.isEmpty())return Optional.empty();
                candidates=List.of("world_surface","ocean_floor","motion_blocking","motion_blocking_no_leaves");match=Match.PART;
            }
            case 324 -> { // execute anchored (not unsupported execute facing entity)
                if(!tail.isEmpty())return Optional.empty();
                candidates=ANCHORS;match=Match.PART;
            }
            case 326 -> { // execute in: the running world's dimensions
                if(!tail.isEmpty())return Optional.empty();
                candidates=dimensions.get();match=Match.RESOURCE;
            }
            case 2353 -> { // time of: the verified registry's supported clocks
                if(!tail.equals(List.of(2338,2353)))return Optional.empty();
                candidates=List.copyOf(supportedClocks(clocks.get()));match=Match.RESOURCE;
            }
            case 2392 -> { // waypoint modify <target> color: color + literal alternatives
                if(!tail.equals(List.of(2388,2390,2391,2392)))return Optional.empty();
                candidates=COLORS;match=Match.COLOR;
            }
            case 2394 -> { // waypoint modify <target> color hex
                if(!tail.equals(List.of(2388,2390,2391,2392,2394)))return Optional.empty();
                candidates=HEX;match=Match.PART;
            }
            case 2339,2342 -> {
                if(!tail.equals(List.of(2338,at.parent())))return Optional.empty();
                candidates=UNITS;match=Match.TIME;
            }
            case 2355,2358 -> {
                if(!tail.equals(List.of(2338,2353,2354,at.parent())))return Optional.empty();
                candidates=UNITS;match=Match.TIME;
            }
            case 2402,2404,2406 -> {
                if(!tail.equals(List.of(2401,at.parent())))return Optional.empty();
                candidates=UNITS;match=Match.TIME;
            }
            default -> {
                var slots=StockSlotSuggestions.suggestions(request,at,tail);
                if(slots.isPresent())return slots;
                var target=StockTargetSuggestions.suggestions(request,at,tail,itemTags,booleanRule,enchantmentTags);
                return target.isPresent()?target:StockMaterialSuggestions.suggestions(request,at,tail,blockTags);
            }
        }
        int start=Math.min(at.start(),command.length());
        if(match==Match.TIME) {
            // Read only the numerical prefix, exactly as TimeArgument.listSuggestions
            // does. The unit is its own replacement range, even if the eventual time
            // argument is out of execution bounds; this is not an executor.
            var reader=new CommandReader(command,start);
            try { reader.number("float"); }
            catch(CommandReader.Syntax invalid) {return Optional.of(empty(request));}
            start=reader.at;
        }
        String given=command.substring(start),typed=given.toLowerCase(Locale.ROOT);
        // Don't claim a later part of a malformed resource command. The recognized
        // resource argument itself is a single token.
        if(match==Match.RESOURCE&&given.indexOf(' ')>=0)return Optional.empty();
        var found=new ArrayList<String>();
        for(var value:candidates) {
            if(value.equals(given))continue;
            boolean fits=match==Match.RESOURCE?StockSuggestionMatches.resource(typed,value)
                    :StockSuggestionMatches.part(typed,value.toLowerCase(Locale.ROOT));
            if(fits)found.add(value);
        }
        // Literal siblings are prefix-only, unlike a named color's part matching.
        if(match==Match.COLOR)for(String literal:List.of("hex","reset"))
            if(!literal.equals(given)&&literal.startsWith(typed))found.add(literal);
        return Optional.of(StockSuggestionOrder.response(request,start,found));
    }

    /** Native TimeArgument's independent generic child, including its own range. */
    public static StockSuggestionOrder.Suggestions timeUnits(PlayCommandSuggestions.Request request,int start){
        var reader=new CommandReader(request.command(),start);
        try{reader.number("float");}
        catch(CommandReader.Syntax invalid){return new StockSuggestionOrder.Suggestions(0,0,List.of());}
        int at=reader.at;
        String typed=request.command().substring(at);
        return StockSuggestionOrder.create(request.command(),UNITS.stream()
                .filter(v->!v.equals(typed)&&StockSuggestionMatches.part(typed.toLowerCase(Locale.ROOT),v))
                .map(v->StockSuggestionOrder.Choice.text(at,request.command().length(),v)).toList());
    }

    private static PlayCommandSuggestions.Response empty(PlayCommandSuggestions.Request request) {
        return new PlayCommandSuggestions.Response(request.id(),0,0,List.of());
    }
}
