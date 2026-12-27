package calcite.command;

// Native MIT Calcite command/dispatcher.calx ArgType.Loot / suggest_registry,
// CAL-165/#1808. Copyright (c) 2026 Aaen Studios.
import calcite.wire.PlayCommandSuggestions;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

/** Existing item modify block/player argument, selected admitted pack names only. */
public final class StockItemModifierSuggestions {
    private StockItemModifierSuggestions(){}
    public static Optional<PlayCommandSuggestions.Response> suggestions(PlayCommandSuggestions.Request request,
            int permission,Supplier<List<String>> names){
        if(permission<2||permission>4||request.command().length()>32500)return Optional.empty();
        String command=request.command(),text=command.startsWith("/")?command.substring(1):command;
        if(!text.startsWith("item ")&&!(text.startsWith("execute ")&&text.contains(" item ")))return Optional.empty();
        CommandParser.CompletionCursor at;
        try{at=CommandParser.completionCursor(command,permission,name->null);}
        catch(CommandParser.UnsupportedArgument unsupported){return Optional.empty();}
        var path=at.path();int offset=0;
        while(offset<path.size()&&StockCommandTree.supportedExecuteNode(path.get(offset)))offset++;
        var tail=path.subList(offset,path.size());
        boolean entity=at.parent()==1745&&tail.equals(List.of(1648,1742,1743,1744,1745));
        boolean block=at.parent()==1749&&tail.equals(List.of(1648,1742,1747,1748,1749));
        CopyRoute copy=entity||block?null:copyRoute(at.parent(),tail);
        if(!entity&&!block&&copy==null)return Optional.empty();
        int start=at.start();String typed=command.substring(start);
        if(typed.indexOf(' ')>=0||typed.startsWith("{")||typed.startsWith("[")||typed.startsWith("#")
                ||typed.startsWith("\"")||typed.startsWith("'"))return Optional.empty();
        // The projected grammar contains other native slot-source arguments
        // which the current real item owner does not lend. Publish names only
        // for its physical ranges and recognized stock block/hand/craft slots.
        String before=command.substring(0,start).stripTrailing();
        String slot=before.substring(before.lastIndexOf(' ')+1);
        if(copy==null){
            if(!admittedSlot(slot,block))return Optional.empty();
        }else {
            if(!admittedSource(slot,copy.sourceBlock))return Optional.empty();
            int from=before.lastIndexOf(" from ");
            if(from<0)return Optional.empty();
            String destination=before.substring(0,from).stripTrailing();
            String targetSlot=destination.substring(destination.lastIndexOf(' ')+1);
            if(!admittedSlot(targetSlot,copy.targetBlock))return Optional.empty();
        }
        return StockMaterialSuggestions.reply(request,start,StockMaterialSuggestions.resources(
                typed,names.get(),StockMaterialSuggestions.LIMIT));
    }
    private record CopyRoute(boolean targetBlock,boolean sourceBlock){}
    private static CopyRoute copyRoute(int parent,List<Integer> tail){
        // Each native replace/fill/override subtree has 31 nodes and exactly
        // four projected copy branches. Validate the complete path, not merely
        // a matching last token or an unowned slot-source argument.
        for(int op:new int[]{1649,1680,1711})for(boolean dst:new boolean[]{false,true})for(boolean src:new boolean[]{false,true}){
            int d=op+(dst?16:1), f=d+3, s=f+(src?5:1), slots=s+2;
            if(parent==slots&&tail.equals(List.of(1648,op,d,d+1,d+2,f,s,s+1,slots)))
                return new CopyRoute(dst,src);
        }
        return null;
    }
    private static boolean admittedSource(String slot,boolean block){
        return admittedSlot(slot,block)||!block&&(slot.equals("contents")||slot.equals("weapon.*")
                ||slot.equals("player.crafting.*")||slot.equals("saddle")
                ||slot.matches("armor\\.(head|chest|legs|feet|body)"));
    }
    private static boolean admittedSlot(String slot,boolean block){
        return slot.matches("hotbar\\.([0-8]|\\*)")
                ||slot.matches("inventory\\.([0-9]|1[0-9]|2[0-6]|\\*)")
                ||slot.matches(block?"container\\.([0-9]|[1-4][0-9]|5[0-3]|\\*)":"container\\.([0-9]|[12][0-9]|3[0-5]|\\*)")
                ||(block?slot.equals("contents"):slot.equals("weapon")||slot.equals("weapon.mainhand")
                        ||slot.equals("weapon.offhand")||slot.equals("player.cursor")||slot.equals("horse.chest")
                        ||slot.matches("player\\.crafting\\.[0-3]"));
    }
}
