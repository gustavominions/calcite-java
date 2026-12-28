package calcite.command;

// Stock subset of MIT Calcite SlotSourceArgument.listSuggestions (#1808).
import calcite.wire.PlayCommandSuggestions;
import java.util.*;

final class StockSlotSuggestions {
    private static final Set<Integer> ITEM_PARENTS=Set.of(
        1651,1655,1659,1666,1670,1674,
        1682,1686,1690,1697,1701,1705,
        1713,1717,1721,1728,1732,1736,1744,1748);
    private static final List<String> NAMES=CommandSlotArgument.sourceNames(),SINGLE_NAMES=CommandSlotArgument.singleNames();
    private StockSlotSuggestions() {}
    static Optional<PlayCommandSuggestions.Response> suggestions(PlayCommandSuggestions.Request request,
            CommandParser.CompletionCursor at,List<Integer> tail){
        // Only the stock item subtree and the entity-item execute conditions already
        // projected by the running command owner. The reloadable slot_source
        // registry and other native contexts are outside this bounded slice.
        boolean item=!tail.isEmpty()&&tail.getFirst()==1648&&ITEM_PARENTS.contains(at.parent());
        boolean condition=tail.isEmpty()&&(at.parent()==110||at.parent()==182);
        boolean single=tail.equals(List.of(1765,1766,1767,1768))||tail.equals(List.of(1765,1766,1801,1802));
        if(!item&&!condition&&!single)return Optional.empty();
        int start=Math.min(at.start(),request.command().length());
        String typed=request.command().substring(start);
        if(typed.indexOf(' ')>=0)return Optional.empty();
        String lower=typed.toLowerCase(Locale.ROOT);
        var found=(single?SINGLE_NAMES:NAMES).stream().filter(n->!n.equals(typed)&&StockSuggestionMatches.part(lower,n)).toList();
        return StockMaterialSuggestions.reply(request,start,found);
    }
}
