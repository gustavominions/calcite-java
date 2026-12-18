package calcite.command;

// Port of MIT Calcite command/reader.calx and command/coordinates.calx.
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.Tag;
import calcite.world.CommandSnbtPrefix;
import calcite.wire.NbtCodec.StringTag;
import java.util.List;

/** Command UTF-16 cursor, numeric tokens and coordinate recognizers. */
final class CommandReader {
    static final class Syntax extends RuntimeException {
        private static final long serialVersionUID=1L;
        final String key;
        final int at;
        transient final List<Tag> arguments;
        Syntax(int at,String key,List<Tag> arguments) {
            super(key,null,false,false);
            this.key=key;this.at=at;this.arguments=arguments;
        }
    }

    final String text;
    int at;
    CommandReader(String text,int at) { this.text=text;this.at=at; }
    boolean more() { return at<text.length(); }
    char peek() { return more() ? text.charAt(at) : '\0'; }

    Syntax error(String key) { return new Syntax(at,key,List.of()); }
    Syntax error(String key,String... arguments) {
        return new Syntax(at,key,java.util.Arrays.stream(arguments).<Tag>map(StringTag::new).toList());
    }

    private static boolean word(char c) {
        return c>='0' && c<='9' || c>='a' && c<='z' || c>='A' && c<='Z' || c=='_' || c=='-' || c=='.' || c=='+';
    }
    private static boolean number(char c) { return c>='0' && c<='9' || c=='.' || c=='-'; }
    private static boolean identifier(char c) {
        return c>='0' && c<='9' || c>='a' && c<='z' || c=='_' || c=='-' || c=='.' || c=='/' || c==':';
    }

    String word() {
        int start=at;
        while (more() && word(peek())) at++;
        return text.substring(start,at);
    }
    String quotedOrWord() {
        char quote=peek();
        if (quote!='"' && quote!='\'') return word();
        at++;
        var result=new StringBuilder();
        while (more()) {
            char c=peek(); at++;
            if (c==quote) return result.toString();
            if (c=='\\' && more()) {
                c=peek();
                if (c!=quote && c!='\\') throw error("parsing.quote.escape",Character.toString(c));
                at++;
            }
            result.append(c);
        }
        throw error("parsing.quote.expected.end");
    }

    String identifier() {
        int start=at;
        while (more() && identifier(peek())) at++;
        String input=text.substring(start,at);
        int split=input.indexOf(':');
        if (split<0) return "minecraft:"+input;
        String namespace=input.substring(0,split), path=input.substring(split+1);
        if (namespace.indexOf('/')>=0 || path.indexOf(':')>=0) {
            at=start;
            throw error("argument.id.invalid");
        }
        return (namespace.isEmpty() ? "minecraft" : namespace)+":"+path;
    }

    Number number(String kind) {
        int start=at;
        while (more() && number(peek())) at++;
        if (start==at) throw error("parsing."+kind+".expected");
        String input=text.substring(start,at);
        try {
            return switch (kind) {
                case "int" -> Integer.valueOf(input);
                case "long" -> Long.valueOf(input);
                case "float" -> Float.valueOf(input);
                case "double" -> Double.valueOf(input);
                default -> throw new IllegalStateException("unsupported number kind");
            };
        } catch (NumberFormatException invalid) {
            at=start;
            throw error("parsing."+kind+".invalid",input);
        }
    }

    void wildcardIdentifier() {
        while (more() && (identifier(peek()) || peek()=='*' || peek()=='?')) at++;
    }

    Tag snbt(boolean compound) {
        var accepted=CommandSnbtPrefix.read(text,at).orElseThrow(() ->
                new CommandParser.UnsupportedArgument("structured SNBT diagnostics"));
        at=accepted.end();
        if (accepted.translation()!=null) {
            if (accepted.argument()==null) throw error(accepted.translation());
            throw error(accepted.translation(),accepted.argument());
        }
        if (compound && !(accepted.value() instanceof calcite.wire.NbtCodec.CompoundTag))
            throw error("argument.nbt.expected.compound");
        return accepted.value();
    }

    void coordinates(int count,boolean integers,boolean localAllowed,String incomplete) {
        int start=at;
        boolean local=peek()=='^' && localAllowed;
        for (int i=0;i<count;i++) {
            if (i>0) {
                if (peek()!=' ') {
                    at=start;
                    throw error(incomplete);
                }
                at++;
            }
            if (!more()) throw error(integers && !local ? "argument.pos.missing.int" : "argument.pos.missing.double");
            if (local) {
                if (peek()!='^') {
                    at=start;
                    throw error("argument.pos.mixed");
                }
                at++;
            } else if (peek()=='^') throw error("argument.pos.mixed");
            boolean relative=!local && peek()=='~';
            if (relative) at++;
            if (more() && peek()!=' ') number(integers && !relative && !local ? "int" : "double");
        }
    }
}
