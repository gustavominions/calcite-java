package calcite.command;

// Native MIT Calcite server/network.calx SUGGEST_STORAGE and
// world/command_storage.calx keys, CAL-165/#1808. Copyright (c) 2026 Aaen Studios.

import calcite.wire.PlayCommandSuggestions;
import java.io.IOException;
import java.util.List;
import java.util.Optional;

/** Existing loaded command-storage key completion, never a storage loader or executor. */
public final class StockCommandStorageSuggestions {
    private StockCommandStorageSuggestions(){}
    @FunctionalInterface public interface Keys{List<String> names()throws IOException;}
    public static Optional<PlayCommandSuggestions.Response> suggestions(PlayCommandSuggestions.Request request,
            int permission,Keys loadedKeys)throws IOException{
        if(permission<2||permission>4||request.command().length()>32500)return Optional.empty();
        String command=request.command(),text=command.startsWith("/")?command.substring(1):command;
        if(!text.startsWith("data ")&&!text.startsWith("function ")&&
                !(text.startsWith("execute ")&&text.contains(" storage ")))return Optional.empty();
        CommandParser.CompletionCursor cursor;
        try{cursor=CommandParser.completionCursor(command,permission,name->null);}
        catch(CommandParser.UnsupportedArgument unavailable){return Optional.empty();}
        var path=cursor.path();int offset=0;
        while(offset<path.size()&&StockCommandTree.supportedExecuteNode(path.get(offset)))offset++;
        var tail=path.subList(offset,path.size());
        boolean storage=switch(cursor.parent()){
            // Actual root storage data owner (not block/entity accessors).
            case 544 -> tail.equals(List.of(536,537,544));
            case 556 -> tail.equals(List.of(536,547,556));
            case 567 -> tail.equals(List.of(536,560,567));
            case 1049 -> tail.equals(List.of(536,570,1049));
            // Existing storage-to-storage typed value and string source paths.
            case 1061 -> tail.equals(List.of(536,570,1049,1050,1051,1052,1053,1054,1061));
            case 1075 -> tail.equals(List.of(536,570,1049,1050,1051,1052,1053,1064,1075));
            case 1108 -> tail.equals(List.of(536,570,1049,1050,1051,1100,1101,1108));
            case 1122 -> tail.equals(List.of(536,570,1049,1050,1051,1100,1111,1122));
            case 1155 -> tail.equals(List.of(536,570,1049,1050,1051,1147,1148,1155));
            case 1169 -> tail.equals(List.of(536,570,1049,1050,1051,1147,1158,1169));
            case 1202 -> tail.equals(List.of(536,570,1049,1050,1051,1194,1195,1202));
            case 1216 -> tail.equals(List.of(536,570,1049,1050,1051,1194,1205,1216));
            case 1249 -> tail.equals(List.of(536,570,1049,1050,1051,1241,1242,1249));
            // Native merge string can never produce a compound source in
            // this actual owner, and generic compute/entity/block remain out.
            // Existing execute count and typed store storage owners.
            case 105 -> offset>0&&tail.equals(List.of(98,105));
            case 177 -> offset>0&&tail.equals(List.of(170,177));
            case 239 -> offset>0&&tail.equals(List.of(200,201,239));
            case 292 -> offset>0&&tail.equals(List.of(200,254,292));
            // Existing function storage compound resolver, not a new macro route.
            case 1399 -> tail.equals(List.of(1389,1390,1392,1399));
            default -> false;
        };
        if(!storage)return Optional.empty();
        int start=cursor.start();String typed=command.substring(start);
        // Prefix of a resource ID, including case-insensitive completion.
        for(int i=0;i<typed.length();i++){
            char c=typed.charAt(i);
            if(!(c>='a'&&c<='z'||c>='A'&&c<='Z'||c>='0'&&c<='9'||c=='_'||c=='.'||c=='/'||c=='-'||c==':'))
                return Optional.empty();
        }
        int colon=typed.indexOf(':');
        if(colon>=0&&(typed.indexOf(':',colon+1)>=0||typed.substring(0,colon).contains("/")))
            return Optional.empty();
        return StockMaterialSuggestions.reply(request,start,StockMaterialSuggestions.resources(
                typed,loadedKeys.names(),StockMaterialSuggestions.LIMIT));
    }
}
