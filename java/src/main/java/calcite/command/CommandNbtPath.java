package calcite.command;

// Port of MIT Calcite nbt/path.calx's reader, not the runtime path evaluator.
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

public final class CommandNbtPath {
    private CommandNbtPath() {}

    public record Prefix(String path,String error,boolean pastEnd) {}

    /** Decode the saved path's prefix without reading or evaluating any NBT data. */
    public static Prefix savedPrefix(String input){
        if(input.length()>4096)throw new UnsupportedOperationException("saved NBT path length");
        var reader=new CommandReader(input,0);
        try{
            parse(reader);
            return new Prefix(input.substring(0,reader.at),null,false);
        }catch(CommandReader.Syntax error){
            String argument=error.arguments.isEmpty()?"":((calcite.wire.NbtCodec.StringTag)error.arguments.getFirst()).value();
            if(error.key.equals("command.exception"))return new Prefix(null,argument,true);
            String message=switch(error.key){
                case "arguments.nbtpath.node.invalid" -> "Invalid NBT path element";
                case "parsing.expected" -> "Expected '"+argument+"'";
                case "parsing.int.expected" -> "Expected integer";
                case "parsing.int.invalid" -> "Invalid integer '"+argument+"'";
                case "parsing.quote.expected.end" -> "Unclosed quoted string";
                case "parsing.quote.escape" -> "Invalid escape sequence '\\"+argument+"' in quoted string";
                case "argument.literal.incorrect" -> "Expected literal "+argument;
                default -> throw new UnsupportedOperationException("saved NBT path diagnostic: "+error.key);
            };
            int at=error.at;
            return new Prefix(null,message+" at position "+at+": "+(at>10?"...":"")+
                    input.substring(Math.max(0,at-10),at)+"<--[HERE]",false);
        }
    }

    static void parse(CommandReader r) {
        boolean first=true;
        while (r.more() && r.peek()!=' ') {
            node(r,first);
            first=false;
            if (r.more() && r.peek()!=' ' && r.peek()!='[' && r.peek()!='{') expect(r,'.');
        }
    }

    private static void node(CommandReader r,boolean first) {
        switch (r.peek()) {
            case '"','\'' -> {
                if (r.quotedOrWord().isEmpty()) throw r.error("arguments.nbtpath.node.invalid");
                if (r.peek()=='{') r.snbt(true);
            }
            case '[' -> {
                r.at++;
                if (!r.more()) throw r.error("command.exception",
                        "Index "+r.at+" out of bounds for length "+r.text.length());
                if (r.peek()=='{') r.snbt(true);
                else if (r.peek()!=']') r.number("int");
                expect(r,']');
            }
            case '{' -> {
                if (!first) throw r.error("arguments.nbtpath.node.invalid");
                r.snbt(true);
            }
            default -> {
                int begin=r.at;
                while (r.more() && " \"'[].{}".indexOf(r.peek())<0) r.at++;
                if (r.at==begin) throw r.error("arguments.nbtpath.node.invalid");
                if (r.peek()=='{') r.snbt(true);
            }
        }
    }

    private static void expect(CommandReader r,char character) {
        if (!r.more() || r.peek()!=character) throw r.error("parsing.expected",Character.toString(character));
        r.at++;
    }
}
