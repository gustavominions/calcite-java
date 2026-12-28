package calcite.command;

// Native MIT Calcite command/dispatcher.calx suggest_entities Hint.Name,
// CAL-165/#1808. Copyright (c) 2026 Aaen Studios.

import calcite.runtime.PreparedCohortService;
import calcite.wire.PlayCommandSuggestions;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Supplier;

/** Native entity-selector and admitted roster hints for existing command owners.
 * This is syntax completion, not selector execution or authority. */
public final class StockPlayerTargetSuggestions {
    private StockPlayerTargetSuggestions(){}

    /** Snapshot already admitted by the existing Play roster gate. Preserve
     * native joined order in the rare case of case-insensitive sort ties. */
    public static List<String> rosterNames(List<PreparedCohortService.Player> present){
        boolean known=true,ordered=true;long previous=0;
        for(var player:present){
            long joined=player.selectorJoined();
            if(joined<=0){known=false;break;}
            if(joined<previous)ordered=false;
            previous=joined;
        }
        if(known&&!ordered){
            var sorted=new ArrayList<>(present);
            sorted.sort(Comparator.comparingLong(PreparedCohortService.Player::selectorJoined));
            present=sorted;
        }
        return present.stream().map(PreparedCohortService.Player::name).filter(StockPlayerTargetSuggestions::plain).toList();
    }
    private static boolean plain(String name){
        if(name.isEmpty()||name.length()>16)return false;
        for(int i=0;i<name.length();i++){
            char c=name.charAt(i);
            if(!(c>='a'&&c<='z'||c>='A'&&c<='Z'||c>='0'&&c<='9'||c=='_'))return false;
        }
        return true;
    }
    public static java.util.Set<String> entityTypeTags(calcite.wire.PinnedVanillaRegistrySnapshot registry) {
        if(!registry.verifiedExport())return java.util.Set.of();
        try{
            for(var group:calcite.wire.ConfigurationPackets.readTags(registry.tagPacket()))
                if(group.registry().equals("minecraft:entity_type"))
                    return group.tags().stream().map(calcite.wire.ConfigurationPackets.TagIds::name)
                            .collect(java.util.stream.Collectors.toUnmodifiableSet());
        }catch(java.io.IOException impossible){throw new IllegalStateException("verified entity tags",impossible);}
        return java.util.Set.of();
    }

    public static Optional<PlayCommandSuggestions.Response> suggestions(PlayCommandSuggestions.Request request,int permission,
            Supplier<List<String>> names){
        return suggestions(request,permission,names,java.util.Set::of);
    }
    public static Optional<PlayCommandSuggestions.Response> suggestions(PlayCommandSuggestions.Request request,int permission,
            Supplier<List<String>> names,Supplier<java.util.Set<String>> tags){
        if(permission<2||permission>4||request.command().length()>32500)return Optional.empty();
        String command=request.command(),text=command.startsWith("/")?command.substring(1):command;
        if(!(text.startsWith("gamemode ")||text.startsWith("give ")||text.startsWith("clear ")||text.startsWith("recipe ")||
                text.startsWith("loot ")||text.startsWith("item ")||text.startsWith("execute ")||
                text.startsWith("team ")||text.startsWith("scoreboard ")||text.startsWith("particle ")||
                text.startsWith("dialog ")||text.startsWith("waypoint ")||text.startsWith("playsound ")||text.startsWith("stopsound ")))return Optional.empty();

        CommandParser.CompletionCursor cursor;
        try{cursor=CommandParser.completionCursor(command,permission,name->StockGiveArguments.completionSnapshotNames(name));}
        catch(CommandParser.UnsupportedArgument unsupported){return Optional.empty();}
        var path=cursor.path();int offset=0;
        while(offset<path.size()&&StockCommandTree.supportedExecuteNode(path.get(offset)))offset++;
        var tail=path.subList(offset,path.size());
        boolean target=switch(cursor.parent()){
            case 1403 -> tail.equals(List.of(1402,1403));
            case 1642,378,2167 -> tail.equals(List.of(cursor.parent()));
            case 2026,2030 -> tail.equals(List.of(2025,cursor.parent()));
            case 1852 -> tail.equals(List.of(1765,1852));
            case 1767 -> tail.equals(List.of(1765,1766,1767));
            case 1650 -> tail.equals(List.of(1648,1649,1650));
            case 1681 -> tail.equals(List.of(1648,1680,1681));
            case 1712 -> tail.equals(List.of(1648,1711,1712));
            case 1743 -> tail.equals(List.of(1648,1742,1743));
            case 1654 -> tail.equals(List.of(1648,1649,1650,1651,1652,1653,1654));
            case 1669 -> tail.equals(List.of(1648,1649,1665,1666,1667,1668,1669));
            case 1685 -> tail.equals(List.of(1648,1680,1681,1682,1683,1684,1685));
            case 1700 -> tail.equals(List.of(1648,1680,1696,1697,1698,1699,1700));
            case 1716 -> tail.equals(List.of(1648,1711,1712,1713,1714,1715,1716));
            case 1731 -> tail.equals(List.of(1648,1711,1727,1728,1729,1730,1731));
            case 196,198,309,315,89,161,109,181 -> offset>0&&tail.isEmpty();
            case 2096,2098,2102,2105,2109,2113,2116,2132 -> tail.equals(List.of(2068,2095,cursor.parent()));
            case 2120,2124 -> tail.equals(List.of(2068,2095,2119,cursor.parent()));
            case 2135 -> tail.equals(List.of(2068,2095,2132,2133,2134,2135));
            case 2225 -> tail.equals(List.of(2214,2224,2225));
            case 2227 -> tail.equals(List.of(2214,2227));
            case 1313,1316 -> tail.equals(List.of(1312,cursor.parent()));
            case 2390 -> tail.equals(List.of(2388,2390));
            case 1905,1907 -> tail.equals(List.of(1899,1900,1901,1902,1903,1904,cursor.parent()));
            case 1931,1937,1943,1949,1955,1961,1967,1973,1979,1985,1991 ->
                    tail.equals(List.of(1929,1930,cursor.parent()));
            default -> false;
        };
        if(!target)return Optional.empty();
        int start=cursor.start();
        return Optional.of(StockSelectorSuggestions.response(request,start,names,tags));
    }
}
