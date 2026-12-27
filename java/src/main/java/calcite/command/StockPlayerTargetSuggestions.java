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

/** Nonempty plain profile-name hints, for existing live player target owners.
 * Native selector/option hints need translated tooltips not supported by the
 * existing plain suggestion response; do not substitute inaccurate hints. */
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
    public static Optional<PlayCommandSuggestions.Response> suggestions(PlayCommandSuggestions.Request request,int permission,
            Supplier<List<String>> names){
        if(permission<2||permission>4||request.command().length()>32500)return Optional.empty();
        String command=request.command(),text=command.startsWith("/")?command.substring(1):command;
        if(!(text.startsWith("gamemode ")||text.startsWith("give ")||text.startsWith("clear ")||text.startsWith("recipe ")||
                text.startsWith("loot ")||text.startsWith("item ")||text.startsWith("execute ")))return Optional.empty();
        // No roster lookup for the mixed NameOrSelector, selector/options,
        // quoted names, incomplete non-player argument or an extra token.
        int lastSpace=command.lastIndexOf(' ');
        if(lastSpace<0||!plain(command.substring(lastSpace+1)))return Optional.empty();
        CommandParser.CompletionCursor cursor;
        try{cursor=CommandParser.completionCursor(command,permission,name->StockGiveArguments.completionSnapshotNames(name));}
        catch(CommandParser.UnsupportedArgument unsupported){return Optional.empty();}
        var path=cursor.path();int offset=0;
        while(offset<path.size()&&StockCommandTree.supportedExecuteNode(path.get(offset)))offset++;
        var tail=path.subList(offset,path.size());
        boolean target=switch(cursor.parent()){
            case 1403 -> tail.equals(List.of(1402,1403)); // gamemode target
            case 1642,378 -> tail.equals(List.of(cursor.parent())); // give/clear targets
            case 2026,2030 -> tail.equals(List.of(2025,cursor.parent())); // recipe targets
            case 1852 -> tail.equals(List.of(1765,1852)); // projected loot give players
            case 1650 -> tail.equals(List.of(1648,1649,1650)); // item replace entity
            case 1681 -> tail.equals(List.of(1648,1680,1681)); // item fill entity
            case 1712 -> tail.equals(List.of(1648,1711,1712)); // item override entity
            case 1743 -> tail.equals(List.of(1648,1742,1743)); // item modify entity
            case 1654 -> tail.equals(List.of(1648,1649,1650,1651,1652,1653,1654));
            case 1669 -> tail.equals(List.of(1648,1649,1665,1666,1667,1668,1669));
            case 1685 -> tail.equals(List.of(1648,1680,1681,1682,1683,1684,1685));
            case 1700 -> tail.equals(List.of(1648,1680,1696,1697,1698,1699,1700));
            case 1716 -> tail.equals(List.of(1648,1711,1712,1713,1714,1715,1716));
            case 1731 -> tail.equals(List.of(1648,1711,1727,1728,1729,1730,1731));
            case 196,198,309,315 -> offset>0&&tail.isEmpty(); // projected execute as/at/positioned as/rotated as
            default -> false;
        };
        if(!target)return Optional.empty();
        int start=cursor.start();String given=command.substring(start);
        if(!plain(given))return Optional.empty();
        String typed=given.toLowerCase(Locale.ROOT);var choices=new ArrayList<String>();
        for(String candidate:names.get())if(plain(candidate)&&!candidate.equals(given)&&
                StockSuggestionMatches.part(typed,candidate.toLowerCase(Locale.ROOT)))choices.add(candidate);
        return Optional.of(StockSuggestionOrder.response(request,start,choices));
    }
}
