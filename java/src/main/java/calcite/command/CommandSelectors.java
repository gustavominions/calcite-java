package calcite.command;

// Port of pinned MIT Calcite command/selector.calx. This does not select live entities.
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/** Entity argument syntax and constraints, without target lookup or execution. */
final class CommandSelectors {
    private static final String PREFIX="argument.entity.options.";
    private static final Set<String> OPTIONS=Set.of("name","distance","level","x","y","z","dx","dy","dz",
            "x_rotation","y_rotation","limit","sort","gamemode","team","type","tag","nbt","scores","advancements","predicate");
    private static final Set<String> SINGLE_USE=Set.of("distance","level","x","y","z","dx","dy","dz",
            "x_rotation","y_rotation","limit","sort","scores","advancements");

    record Selected(int most,boolean entities,boolean current) {}

    enum Hint { NAME_OR_SELECTOR, NAME, SELECTOR, OPEN_OPTIONS, KEY, NEXT_OR_CLOSE, NOTHING, SORT, MODES, TYPES }
    record SelectorHint(Hint hint,int at,int start,java.util.List<String> keys,
                        boolean modesPositive,boolean modesNegative,boolean typesPositive,boolean typesNegative,
                        Set<String> usedTags) {}
    private static final class State {
        Hint hint=Hint.NAME_OR_SELECTOR;
        int most;
        boolean entities,current;
        final Set<String> used=new HashSet<>();
        final Set<String> typeTags=new HashSet<>();
        final Set<String> single=new HashSet<>(), multiple=new HashSet<>();
        boolean usable(String key) {
            return !used.contains(key) && !single.contains(key) && (!current || !("limit".equals(key) || "sort".equals(key)));
        }
        void requireElement(CommandReader r,String key,boolean inverted,int start) {
            if (single.contains(key) || !inverted && multiple.contains(key)) {
                r.at=start;
                throw r.error(PREFIX+"inapplicable",key);
            }
        }
        void mark(String key,boolean inverted) {
            if (inverted) multiple.add(key); else single.add(key);
        }
    }

    private CommandSelectors() {}

    static Selected parse(CommandReader r,Set<String> entityTypes,boolean allowed) {
        if (r.peek()!='@') {
            int start=r.at;
            String name=r.quotedOrWord();
            try {
                UUID.fromString(name);
                return new Selected(1,true,false);
            } catch (IllegalArgumentException ignored) {
                if (name.isEmpty() || name.length()>16) {
                    r.at=start;
                    throw r.error("argument.entity.invalid");
                }
                return new Selected(1,false,false);
            }
        }
        if (!allowed) throw r.error("argument.entity.selector.not_allowed");
        r.at++;
        if (!r.more()) throw r.error("argument.entity.selector.missing");
        var s=new State();
        switch (r.peek()) {
            case 'a' -> s.most=Integer.MAX_VALUE;
            case 'e' -> { s.most=Integer.MAX_VALUE; s.entities=true; }
            case 'n' -> { s.most=1; s.entities=true; }
            case 'p','r' -> s.most=1;
            case 's' -> { s.most=1; s.entities=true; s.current=true; }
            default -> throw r.error("argument.entity.selector.unknown","@"+r.peek());
        }
        r.at++;
        if (r.peek()=='[') {
            r.at++;
            readOptions(r,s,entityTypes);
        }
        return new Selected(s.most,s.entities,s.current);
    }

    /** Native selector_hint shares the real syntax reader; it never resolves an entity. */
    static SelectorHint suggestionHint(CommandReader r,Set<String> types,boolean allowed) {
        int start=r.at;
        var s=new State();
        try {
            if(r.peek()=='@') {
                if(!allowed)throw r.error("argument.entity.selector.not_allowed");
                r.at++;
                s.hint=Hint.SELECTOR;
                if(!r.more())throw r.error("argument.entity.selector.missing");
                switch(r.peek()) {
                    case 'a','p','r','e','n' -> {}
                    case 's' -> s.current=true;
                    default -> throw r.error("argument.entity.selector.unknown");
                }
                r.at++;
                s.hint=Hint.OPEN_OPTIONS;
                if(r.peek()=='[') {r.at++;readOptions(r,s,types);}
            } else {
                if(r.more())s.hint=Hint.NAME;
                String name=r.quotedOrWord();
                try{UUID.fromString(name);}catch(IllegalArgumentException invalid){
                    if(name.isEmpty()||name.length()>16)r.at=start;
                }
            }
        }catch(CommandReader.Syntax|CommandParser.UnsupportedArgument ignored) {}
        var keys=OPTIONS.stream().filter(s::usable).sorted().toList();
        return new SelectorHint(s.hint,r.at,start,keys,
                !s.single.contains("gamemode")&&!s.multiple.contains("gamemode"),!s.single.contains("gamemode"),
                !s.single.contains("type")&&!s.multiple.contains("type"),!s.single.contains("type"),Set.copyOf(s.typeTags));
    }

    static void check(CommandReader r,Set<String> entityTypes,boolean allowed,boolean single,boolean players) {
        var selected=parse(r,entityTypes,allowed);
        if (single && selected.most>1) {
            r.at=0;
            throw r.error(players ? "argument.player.toomany" : "argument.entity.toomany");
        }
        if (players && selected.entities && !selected.current) {
            r.at=0;
            throw r.error("argument.player.entities");
        }
    }

    static void message(CommandReader r,Set<String> types) {
        while (r.more()) {
            int found=r.text.indexOf('@',r.at);
            if (found<0) { r.at=r.text.length(); return; }
            r.at=found;
            try { parse(r,types,true); }
            catch (CommandReader.Syntax failure) {
                if (!failure.key.equals("argument.entity.selector.missing") &&
                        !failure.key.equals("argument.entity.selector.unknown")) throw failure;
                r.at=found+1;
            }
        }
    }

    private static void readOptions(CommandReader r,State s,Set<String> types) {
        s.hint=Hint.KEY;
        skipSpace(r);
        while (r.more() && r.peek()!=']') {
            skipSpace(r);
            int start=r.at;
            String key=r.quotedOrWord();
            if (!OPTIONS.contains(key)) {
                r.at=start;
                throw r.error(PREFIX+"unknown",key);
            }
            if (!s.usable(key)) {
                r.at=start;
                throw r.error(PREFIX+"inapplicable",key);
            }
            skipSpace(r);
            if (r.peek()!='=') {
                r.at=start;
                throw r.error(PREFIX+"valueless",key);
            }
            r.at++;
            skipSpace(r);
            s.hint=Hint.NOTHING;
            readValue(r,s,types,key);
            if (SINGLE_USE.contains(key)) s.used.add(key);
            skipSpace(r);
            s.hint=Hint.NEXT_OR_CLOSE;
            if (r.more()) {
                if (r.peek()!=',') {
                    if (r.peek()!=']') throw r.error(PREFIX+"unterminated");
                    break;
                }
                r.at++;
                s.hint=Hint.KEY;
            }
        }
        if (!r.more()) throw r.error(PREFIX+"unterminated");
        r.at++;
        s.hint=Hint.NOTHING;
    }

    private static void readValue(CommandReader r,State s,Set<String> types,String key) {
        int start=r.at;
        switch (key) {
            case "x","y","z","dx","dy","dz" -> r.number("double");
            case "x_rotation","y_rotation" -> range(r,"float",true);
            case "limit" -> {
                var count=r.number("int").intValue();
                if (count<1) {
                    r.at=start;
                    throw r.error(PREFIX+"limit.toosmall");
                }
                s.most=count;
            }
            case "sort" -> {
                String order=r.word();
                s.hint=Hint.SORT;
                if (!Set.of("nearest","furthest","random","arbitrary").contains(order)) {
                    r.at=start;
                    throw r.error(PREFIX+"sort.irreversible",order);
                }
            }
            case "distance","level" -> {
                boolean level=key.equals("level");
                var ends=range(r,level?"int":"double",false);
                if (ends.low!=null && ends.low.doubleValue()<0.0 || ends.high!=null && ends.high.doubleValue()<0.0) {
                    r.at=start;
                    throw r.error(PREFIX+key+".negative");
                }
                if (level) s.entities=false;
            }
            case "tag" -> { marked(r,'!'); r.word(); }
            case "predicate" -> { marked(r,'!'); r.identifier(); }
            case "nbt" -> { marked(r,'!'); r.snbt(true); }
            case "scores" -> map(r,false,false);
            case "advancements" -> {
                if (map(r,true,false)) s.entities=false;
            }
            case "name","team","gamemode" -> {
                if(key.equals("gamemode"))s.hint=Hint.MODES;
                boolean inv=marked(r,'!');
                String value;
                if (key.equals("gamemode")) {
                    s.requireElement(r,key,inv,start);
                    value=r.word();
                    if (!Set.of("survival","creative","adventure","spectator").contains(value)) {
                        r.at=start;
                        throw r.error(PREFIX+"mode.invalid",value);
                    }
                    s.entities=false;
                } else {
                    value=key.equals("name") ? r.quotedOrWord() : r.word();
                    s.requireElement(r,key,inv,start);
                }
                s.mark(key,inv);
            }
            case "type" -> {
                s.hint=Hint.TYPES;
                boolean inv=marked(r,'!');
                if (marked(r,'#')) {
                    String id=r.identifier();
                    if (!s.typeTags.add(id)) {
                        r.at=start;
                        throw r.error(PREFIX+"inapplicable",key);
                    }
                    s.multiple.add(key);
                } else {
                    s.requireElement(r,key,inv,start);
                    String id=r.identifier();
                    if (!types.contains(id)) {
                        r.at=start;
                        throw r.error(PREFIX+"type.invalid",id);
                    }
                    if (!inv && id.equals("minecraft:player")) s.entities=false;
                    s.mark(key,inv);
                }
            }
            default -> throw new IllegalStateException("unrecognized selector");
        }
    }

    private static boolean map(CommandReader r,boolean advancements,boolean criteria) {
        expect(r,'{');
        boolean read=false;
        skipSpace(r);
        while (r.more() && r.peek()!='}') {
            read=true;
            skipSpace(r);
            if (advancements) r.identifier(); else r.word();
            skipSpace(r);
            expect(r,'=');
            skipSpace(r);
            if (advancements && r.peek()=='{') map(r,false,true);
            else if (advancements || criteria) bool(r);
            else range(r,"int",false);
            skipSpace(r);
            if (r.peek()==',') r.at++;
        }
        if (criteria) skipSpace(r);
        expect(r,'}');
        if (criteria) skipSpace(r);
        return read;
    }

    static void bool(CommandReader r) {
        int start=r.at;
        String value=r.quotedOrWord();
        if (value.equals("true") || value.equals("false")) return;
        r.at=start;
        if (value.isEmpty()) throw r.error("parsing.bool.expected");
        throw r.error("parsing.bool.invalid",value);
    }

    private static void expect(CommandReader r,char c) {
        if (!r.more() || r.peek()!=c) throw r.error("parsing.expected",Character.toString(c));
        r.at++;
    }

    private record Ends(Number low,Number high) {}

    static void checkRange(CommandReader r,String type) { range(r,type,false); }

    private static Ends range(CommandReader r,String type,boolean eitherOrder) {
        int start=r.at;
        String low=rangeNumber(r), high=low;
        if (r.text.startsWith("..",r.at)) {
            r.at+=2;
            high=rangeNumber(r);
        }
        Number lo=rangeEnd(r,type,start,low), hi=rangeEnd(r,type,start,high);
        if (lo==null && hi==null || !eitherOrder && lo!=null && hi!=null &&
                Double.compare(lo.doubleValue(),hi.doubleValue())>0) {
            r.at=start;
            throw r.error(lo==null && hi==null ? "argument.range.empty" : "argument.range.swapped");
        }
        return new Ends(lo,hi);
    }

    private static String rangeNumber(CommandReader r) {
        int start=r.at;
        while (r.more()) {
            char c=r.peek();
            if (!(c>='0' && c<='9' || c=='-' || c=='.' && !r.text.startsWith("..",r.at))) break;
            r.at++;
        }
        return r.text.substring(start,r.at);
    }

    private static Number rangeEnd(CommandReader r,String type,int start,String text) {
        if (text.isEmpty()) return null;
        try {
            return switch (type) {
                case "int" -> Integer.valueOf(text);
                case "float" -> Float.valueOf(text);
                case "double" -> Double.valueOf(text);
                default -> throw new IllegalStateException("unrecognized range type");
            };
        } catch (NumberFormatException malformed) {
            r.at=start;
            throw r.error("parsing."+type+".invalid",text);
        }
    }

    private static void skipSpace(CommandReader r) {
        while (r.more() && Character.isWhitespace(r.peek())) r.at++;
    }
    private static boolean marked(CommandReader r,char value) {
        skipSpace(r);
        if (r.peek()!=value) return false;
        r.at++;
        skipSpace(r);
        return true;
    }
}
