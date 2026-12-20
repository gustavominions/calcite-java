package calcite.command;

/** Live recipe command arguments, validated with the stock selector grammar. */
public final class StockRecipeArguments {
    private StockRecipeArguments() {}
    public record Parsed(boolean give,String selector,String key) {}
    public static Parsed parse(String command) {
        if(command.length()>4096)throw new IllegalArgumentException("command too long");
        boolean give=command.startsWith("recipe give ");
        if(!give&&!command.startsWith("recipe take "))throw new IllegalArgumentException("recipe action");
        var reader=new CommandReader(command,12);
        try {
            int start=reader.at;
            CommandSelectors.check(reader,CommandGrammar.load().entities,true,false,true);
            String selector=command.substring(start,reader.at);
            if(reader.peek()!=' ')throw new IllegalArgumentException("recipe key missing");
            reader.at++;
            String key;
            if(reader.peek()=='*'){reader.at++;key="*";}else key=reader.identifier();
            if(key.equals("minecraft:")||key.endsWith(":"))throw new IllegalArgumentException("recipe key missing");
            if(reader.more())throw new IllegalArgumentException("unexpected recipe arguments");
            return new Parsed(give,selector,key);
        } catch(CommandReader.Syntax invalid) { throw new IllegalArgumentException("invalid recipe arguments",invalid); }
    }

    public static boolean validSelector(String selector) {
        try {
            var reader=new CommandReader(selector,0);
            CommandSelectors.check(reader,CommandGrammar.load().entities,true,false,true);
            return !reader.more();
        } catch(CommandReader.Syntax invalid) { return false; }
    }
}
