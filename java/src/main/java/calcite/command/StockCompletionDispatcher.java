package calcite.command;

// Native CAL-165/#1808 network.suggestions_for + dispatcher.suggest_node.
import calcite.wire.CommandTreePacket;
import calcite.wire.PlayCommandSuggestions;
import java.util.*;
import java.util.function.Function;

/** Merge the existing owner answer with visible projected literal children.
 * Existing argument providers keep their authority. No hidden command or
 * arbitrary native node outside the advertised stock tree is introduced. */
public final class StockCompletionDispatcher {
    private StockCompletionDispatcher(){}
    private static final class Pinned {static final CommandGrammar GRAMMAR=CommandGrammar.load();}
    public static PlayCommandSuggestions.Response mergeProjected(PlayCommandSuggestions.Request request,int permission,
            CommandTreePacket.Tree tree,Function<String,Set<String>> registryNames,PlayCommandSuggestions.Response owned){
        CommandParser.CompletionCursor cursor;
        try {cursor=CommandParser.completionCursor(request.command(),permission,registryNames);}
        catch(CommandParser.UnsupportedArgument unavailable){return owned;}
        int projected=tree.root();
        for(int id:cursor.path()){
            var source=Pinned.GRAMMAR.nodes.get(id);
            int next=-1;
            for(int child:tree.nodes().get(projected).children()){
                var kind=tree.nodes().get(child).kind();
                if(source.kind()==1&&kind instanceof CommandTreePacket.Literal l&&source.name().equals(l.name())
                        ||source.kind()==2&&kind instanceof CommandTreePacket.Argument a&&source.name().equals(a.name())){
                    next=child;break;
                }
            }
            // The pinned tree includes commands that the existing stock
            // projection deliberately doesn't advertise.
            if(next<0)return owned;
            var node=tree.nodes().get(next);
            projected=node.redirect().orElse(next);
        }
        int start=Math.min(cursor.start(),request.command().length());
        if(start<0)return owned;
        var parts=new ArrayList<StockSuggestionOrder.Suggestions>();
        // The owner may already implement literal siblings. Do not merge
        // those twice, nor reinterpret a range-widened owner result.
        for(int index:tree.nodes().get(projected).children()){
            if(tree.nodes().get(index).kind() instanceof CommandTreePacket.Literal name){
                var part=StockSuggestionOrder.literal(request.command(),start,name.name());
                if(part.choices().isEmpty())continue;
                if(owned.start()==start&&owned.start()+owned.length()==request.command().length()
                        &&owned.suggestions().contains(name.name()))continue;
                parts.add(part);
            }
        }
        if(parts.isEmpty())return owned.suggestions().isEmpty()
                ?new PlayCommandSuggestions.Response(request.id(),0,0,List.of()):owned;
        parts.add(StockSuggestionOrder.part(owned));
        return StockSuggestionOrder.mergedResponse(request,parts);
    }
}
