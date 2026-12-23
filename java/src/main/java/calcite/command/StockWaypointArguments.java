package calcite.command;

/** Admit single player targets only; entity selection including resident mobs is a separate owner. */
public final class StockWaypointArguments {
    private StockWaypointArguments() {}
    private static final class Grammar { static final CommandGrammar VALUE=CommandGrammar.load(); }
    public static boolean playerTarget(String text){
        var reader=new CommandReader(text,0);
        try {
            var target=CommandSelectors.parse(reader,Grammar.VALUE.entities,true);
            return !reader.more()&&target.most()==1&&
                    (!text.startsWith("@")||target.current()||!target.entities());
        }catch(CommandReader.Syntax invalid){return false;}
    }
}
