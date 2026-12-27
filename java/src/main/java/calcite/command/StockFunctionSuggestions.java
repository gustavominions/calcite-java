package calcite.command;

// Native MIT Calcite server/network.calx SUGGEST_FUNCTION / SUGGEST_SCHEDULE,
// CAL-165 / #1808. Copyright (c) 2026 Aaen Studios.

import calcite.pack.ServerFunctions;
import calcite.wire.PlayCommandSuggestions;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Supplier;

/** Loaded function and waiting schedule identifiers, for the existing command owners only. */
public final class StockFunctionSuggestions {
    private StockFunctionSuggestions(){}
    public static Optional<PlayCommandSuggestions.Response> suggestions(PlayCommandSuggestions.Request request,
            int permission,Supplier<List<String>> functions,Supplier<Set<String>> scheduled){
        if(permission<2||permission>4||request.command().length()>32500)return Optional.empty();
        String command=request.command(),text=command.startsWith("/")?command.substring(1):command;
        if(!text.startsWith("function ")&&!text.startsWith("schedule ")&&
                !(text.startsWith("execute ")&&(text.contains(" function ")||text.contains(" schedule "))))return Optional.empty();
        // Only the function and schedule executors below, including their
        // previously supported execute redirects, can own a name selection.
        CommandParser.CompletionCursor at;
        try{at=CommandParser.completionCursor(command,permission,name->null);}
        catch(CommandParser.UnsupportedArgument refused){return Optional.empty();}
        var path=at.path();int offset=0;
        while(offset<path.size()&&StockCommandTree.supportedExecuteNode(path.get(offset)))offset++;
        var tail=path.subList(offset,path.size());
        boolean clear=at.parent()==2066&&tail.equals(List.of(2060,2066));
        boolean function=at.parent()==1389&&tail.equals(List.of(1389))
                ||at.parent()==2061&&tail.equals(List.of(2060,2061));
        if(!clear&&!function)return Optional.empty();
        String typed=command.substring(at.start());
        boolean tag=typed.startsWith("#");
        if(clear&&tag)return Optional.empty();
        String identifier=tag?typed.substring(1):typed;
        for(int i=0;i<identifier.length();i++){
            char c=identifier.charAt(i);
            if(!(c>='a'&&c<='z'||c>='A'&&c<='Z'||c>='0'&&c<='9'||c=='_'||c=='.'||c=='/'||c=='-'||c==':'))
                return Optional.empty();
        }
        int colon=identifier.indexOf(':');
        if(colon>=0&&(identifier.indexOf(':',colon+1)>=0||identifier.substring(0,colon).contains("/")))
            return Optional.empty();
        List<String> names;
        if(clear){
            // Native considers only waiting IDs that Identifier.parse can read;
            // saved function-tag callback names begin # and are excluded.
            var normalized=new TreeSet<String>();
            for(String waiting:scheduled.get()){
                if(waiting.startsWith("#"))continue;
                try{normalized.add(ServerFunctions.canonical(waiting));}
                catch(IllegalArgumentException ignored){}
            }
            names=List.copyOf(normalized);
        }else names=functions.get();
        var found=new ArrayList<String>();
        // Both actual owner snapshots are distinct sorted lowercase canonical
        // names; native case-insensitive sort is lexically identical. Keep
        // only the first 1000 matches without allocating the discarded tail.
        // Tag prefix is matched only if typed or empty.
        for(String name:names){
            if(found.size()==StockMaterialSuggestions.LIMIT)break;
            boolean namedTag=name.startsWith("#");
            if(name.equals(typed)||namedTag&&!tag&&!typed.isEmpty()||!namedTag&&tag)continue;
            if(StockSuggestionMatches.resource(identifier,namedTag?name.substring(1):name))
                found.add(name);
        }
        return StockMaterialSuggestions.reply(request,at.start(),found);
    }
}
