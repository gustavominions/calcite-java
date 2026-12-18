package calcite.command;

// Port of MIT Calcite nbt/path.calx's reader, not the runtime path evaluator.
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

final class CommandNbtPath {
    private CommandNbtPath() {}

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
