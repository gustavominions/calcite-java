package calcite.command;

// Port of pinned MIT Calcite command/item_test.calx's syntax.
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import calcite.world.CommandSnbtPrefix;
import java.util.Set;
import java.util.function.Function;

/** Item predicate grammar recognition only; this class never evaluates a live item or entity. */
final class CommandItemPredicateArgument {
    private static final String COUNT="minecraft:count";
    private static final String COMPONENT="arguments.item.component.", PREDICATE="arguments.item.predicate.";
    private final CommandReader r;
    private final CommandGrammar grammar;
    private final Function<String,Set<String>> names;
    private int longest=-1;
    private CommandReader.Syntax best;

    private CommandItemPredicateArgument(CommandReader r,CommandGrammar grammar,Function<String,Set<String>> names) {
        this.r=r;
        this.grammar=grammar;
        this.names=names;
    }

    static void parse(CommandReader reader,CommandGrammar grammar,Function<String,Set<String>> names) {
        new CommandItemPredicateArgument(reader,grammar,names).parse();
    }

    private void parse() {
        int start=r.at;
        if (item()) {
            int itemEnd=r.at;
            if (!consume('[')) {
                r.at=itemEnd;
                return;
            }
            int conditions=r.at;
            if (!conditions(',')) r.at=conditions;
            if (consume(']')) return;
        }
        r.at=start;
        throw best==null ? r.error("argument.id.invalid") : best;
    }

    private boolean item() {
        int start=r.at;
        String name=identifier();
        if (name!=null) {
            if (grammar.registries.get("minecraft:item").contains(name)) return true;
            remember(start,r.error("argument.item.id.invalid",name));
        }
        r.at=start;
        if (consume('#')) return identifier()!=null; // All tags exist in the pinned validation context.
        r.at=start;
        if (consume('*')) return true;
        r.at=start;
        return false;
    }

    // Same ordered backtracking as the original nested alternatives/list rules, without
    // recursive stack growth for a sequence of commas or vertical bars.
    private boolean conditions(char separator) {
        if (!(separator==',' ? conditions('|') : term())) return false;
        while (true) {
            int end=r.at;
            if (!consume(separator) || !(separator==',' ? conditions('|') : term())) {
                r.at=end;
                return true;
            }
        }
    }

    private boolean term() {
        int origin=r.at;
        if (test()) return true;
        r.at=origin;
        if (consume('!') && test()) return true;
        r.at=origin;
        return false;
    }

    private boolean test() {
        int start=r.at;
        String component=type(false);
        if (component!=null && consume('=')) return value(component,false);
        r.at=start;
        String predicate=type(true);
        if (predicate!=null && consume('~')) return value(predicate,true);
        r.at=start;
        return type(false)!=null;
    }

    private boolean value(String name,boolean predicate) {
        space();
        int start=r.at;
        final Tag value;
        try { value=r.snbt(false); }
        catch (CommandReader.Syntax bad) { remember(start,bad); return false; }
        try {
            if (name.equals(COUNT)) {
                String message=bounds(value);
                if (message!=null) throw r.error((predicate?PREDICATE:COMPONENT)+"malformed",name,message);
            } else if (!predicate) CommandItemArgument.validate(r,name,value,r.at,grammar,names);
            else if (grammar.registries.get("minecraft:data_component_predicate_type").contains(name)) {
                String error=new CommandPredicateCodecs(grammar,names).error(name,value);
                if (error!=null) throw r.error(PREDICATE+"malformed",name,error);
            }
            // A non-predicate component in the predicate form uses the unit codec.
            return true;
        } catch (CommandReader.Syntax bad) {
            remember(r.at,bad);
            return false;
        }
    }

    /** Detached native syntax/codec validation for completion only. This
     * cannot evaluate an item, change a gate, or grant a live codec. */
    static boolean completionValue(String name,Tag value,boolean predicate,CommandGrammar grammar,
            Function<String,Set<String>> names){
        var reader=new CommandReader("",0);
        try {
            if(name.equals(COUNT))return bounds(value)==null;
            if(!predicate){CommandItemArgument.validate(reader,name,value,0,grammar,names);return true;}
            if(grammar.registries.get("minecraft:data_component_predicate_type").contains(name))
                return new CommandPredicateCodecs(grammar,names).error(name,value)==null;
            return true; // Native Unit.CODEC for a registered non-predicate component.
        }catch(CommandReader.Syntax|CommandParser.UnsupportedArgument invalid){return false;}
    }

    private String type(boolean predicate) {
        space();
        int start=r.at;
        String name=identifier();
        if (name==null || name.equals(COUNT)) return name;
        var registry=grammar.registries.get(predicate ? "minecraft:any_data_component_type" : "minecraft:data_component_type");
        if (registry.contains(name) || predicate && grammar.registries.get("minecraft:data_component_predicate_type").contains(name))
            return name;
        remember(start,r.error((predicate?PREDICATE:COMPONENT)+"unknown",name));
        return null;
    }

    private String identifier() {
        space();
        int start=r.at;
        try {
            String value=r.identifier();
            if (r.at>start) return value;
        } catch (CommandReader.Syntax ignored) { }
        r.at=start;
        remember(start,r.error("argument.id.invalid"));
        return null;
    }

    private boolean consume(char c) {
        space();
        if (r.more() && r.peek()==c) {
            r.at++;
            return true;
        }
        remember(r.at,r.error("argument.literal.incorrect",Character.toString(c)));
        return false;
    }

    private void space() {
        while (r.more() && Character.isWhitespace(r.peek())) r.at++;
    }

    private void remember(int point,CommandReader.Syntax candidate) {
        if (point>longest) {
            longest=point;
            best=candidate;
        }
    }

    private static String bounds(Tag value) {
        if (value instanceof CompoundTag compound) {
            var fields=compound.children();
            Integer lo=integer(fields.get("min")), hi=integer(fields.get("max"));
            if (fields.containsKey("min") && lo==null || fields.containsKey("max") && hi==null)
                return "Failed to parse either. First: Not a number; Second: Not a number";
            if (lo!=null && hi!=null && lo>hi)
                return "Swapped bounds in range: Optional["+lo+"] is higher than Optional["+hi+"]";
        } else if (integer(value)==null) {
            return "Failed to parse either. First: Not a map: "+CommandSnbtPrefix.print(value)+"; Second: Not a number";
        }
        return null;
    }

    private static Integer integer(Tag tag) {
        return switch (tag) {
            case null -> null;
            case ByteTag n -> (int)n.value();
            case ShortTag n -> (int)n.value();
            case IntTag n -> n.value();
            case LongTag n -> (int)n.value();
            case FloatTag n -> (int)n.value();
            case DoubleTag n -> (int)n.value();
            default -> null;
        };
    }
}
