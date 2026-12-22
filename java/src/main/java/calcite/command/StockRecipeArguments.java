package calcite.command;

/** Live recipe command arguments, validated with the stock selector grammar. */
public final class StockRecipeArguments {
    private StockRecipeArguments() {}
    private static final class Grammar { static final CommandGrammar VALUE=CommandGrammar.load(); }
    public record Parsed(boolean give,String selector,String key) {}
    public static Parsed parse(String command) {
        if(command.length()>4096)throw new IllegalArgumentException("command too long");
        boolean give=command.startsWith("recipe give ");
        if(!give&&!command.startsWith("recipe take "))throw new IllegalArgumentException("recipe action");
        var reader=new CommandReader(command,12);
        try {
            int start=reader.at;
            CommandSelectors.check(reader,Grammar.VALUE.entities,true,false,true);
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

    public static java.util.Optional<calcite.wire.PlayCommandSuggestions.Response> suggestions(
            calcite.wire.PlayCommandSuggestions.Request request,int permission,java.util.List<String> learnable) {
        if(permission<2||permission>4)return java.util.Optional.empty();
        String command=request.command();
        if(command.length()>4096)return java.util.Optional.empty();
        int offset=command.startsWith("/")?1:0;
        if(!command.startsWith("recipe give ",offset)&&!command.startsWith("recipe take ",offset))
            return java.util.Optional.empty();
        var reader=new CommandReader(command,offset+12);
        try {
            CommandSelectors.check(reader,Grammar.VALUE.entities,true,false,true);
            if(!reader.more()||reader.peek()!=' ')return java.util.Optional.empty();
            int start=++reader.at;
            String typed=command.substring(start);
            if(typed.chars().anyMatch(Character::isWhitespace))return java.util.Optional.empty();
            var choices=learnable.stream().filter(key->!key.equals(typed)&&StockSuggestionMatches.resource(typed,key))
                    .sorted(String.CASE_INSENSITIVE_ORDER.thenComparing(java.util.Comparator.naturalOrder()))
                    .limit(calcite.wire.PlayCommandSuggestions.MAX_SUGGESTIONS).toList();
            return java.util.Optional.of(new calcite.wire.PlayCommandSuggestions.Response(request.id(),start,typed.length(),choices));
        } catch(CommandReader.Syntax invalid) {return java.util.Optional.empty();}
    }

    public static boolean validSelector(String selector) {
        try {
            var reader=new CommandReader(selector,0);
            CommandSelectors.check(reader,Grammar.VALUE.entities,true,false,true);
            return !reader.more();
        } catch(CommandReader.Syntax invalid) { return false; }
    }
}
