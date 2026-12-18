package calcite.command;

// Port of MIT Calcite item argument syntax and a bounded scalar codec subset.
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

final class CommandItemArgument {
    private static final String PREFIX="arguments.item.component.";
    private static final Set<String> UNIT=Set.of("minecraft:unbreakable","minecraft:intangible_projectile",
            "minecraft:glider","minecraft:fire_resistant");
    private CommandItemArgument() {}

    static void stack(CommandReader r,CommandGrammar grammar,Function<String,Set<String>> snapshot) {
        int from=r.at;
        String name=r.identifier();
        if (!grammar.registries.get("minecraft:item").contains(name)) {
            r.at=from;
            throw r.error("argument.item.id.invalid",name);
        }
        if (r.peek()!='[') return;
        r.at++;
        var componentTypes=grammar.registries.get("minecraft:data_component_type");
        var seen=new HashSet<String>();
        while (r.more() && r.peek()!=']') {
            space(r);
            boolean removal=r.peek()=='!';
            if (removal) r.at++;
            if (!r.more()) throw r.error(PREFIX+"expected");
            int start=r.at;
            String component=r.identifier();
            if (!componentTypes.contains(component)) {
                r.at=start;
                throw r.error(PREFIX+"unknown",component);
            }
            if (!seen.add(component))
                throw new CommandReader.Syntax(-1,PREFIX+"repeated",List.of(new StringTag(component)));
            space(r);
            if (!removal) {
                expect(r,'=');
                space(r);
                int argument=r.at;
                Tag value=r.snbt(false);
                validate(r,component,value,argument,grammar,snapshot);
                space(r);
            }
            if (r.peek()!=',') break;
            r.at++;
            space(r);
            if (!r.more()) throw r.error(PREFIX+"expected");
        }
        expect(r,']');
    }

    static void predicate(CommandReader r,CommandGrammar grammar) {
        space(r);
        if (r.peek()=='*') r.at++;
        else if (r.peek()=='#') {
            r.at++;
            space(r);
            int start=r.at;
            r.identifier();
            if (start==r.at) throw r.error("argument.id.invalid");
        } else {
            int start=r.at;
            String name=r.identifier();
            if (start==r.at) throw r.error("argument.id.invalid");
            if (!grammar.registries.get("minecraft:item").contains(name)) throw r.error("argument.item.id.invalid",name);
        }
        int end=r.at;
        space(r);
        if (r.peek()!='[') { r.at=end; return; }
        r.at++;
        space(r);
        if (r.peek()==']') { r.at++; return; }
        throw new CommandParser.UnsupportedArgument("item predicate terms");
    }

    private static void validate(CommandReader r,String component,Tag value,int at,
                                 CommandGrammar grammar,Function<String,Set<String>> snapshot) {
        if (component.equals("minecraft:custom_name") || component.equals("minecraft:item_name")) {
            CommandComponentArgument.require(value);
            return;
        }
        if (component.equals("minecraft:entity_data") && value instanceof CompoundTag data &&
                data.children().get("id") instanceof StringTag type &&
                grammar.entities.contains(qualified(type.value()))) return;
        if ((component.equals("minecraft:enchantments") || component.equals("minecraft:stored_enchantments")) &&
                value instanceof CompoundTag levels) {
            if (levels.children().isEmpty()) return;
            var names=snapshot.apply("minecraft:enchantment");
            if (names!=null && levels.children().entrySet().stream().allMatch(entry ->
                    names.contains(qualified(entry.getKey())) && entry.getValue() instanceof IntTag amount &&
                    amount.value()>=1 && amount.value()<=255)) return;
        }
        if (UNIT.contains(component) ||
                component.equals("minecraft:custom_data") && value instanceof CompoundTag ||
                component.equals("minecraft:enchantment_glint_override") && value instanceof ByteTag) return;
        if (component.equals("minecraft:rarity") && value instanceof StringTag name &&
                Set.of("common","uncommon","rare","epic").contains(name.value())) return;
        int lo,hi;
        switch (component) {
            case "minecraft:max_stack_size" -> { lo=1; hi=99; }
            case "minecraft:max_damage" -> { lo=1; hi=Integer.MAX_VALUE; }
            case "minecraft:damage","minecraft:repair_cost" -> { lo=0; hi=Integer.MAX_VALUE; }
            case "minecraft:ominous_bottle_amplifier" -> { lo=0; hi=4; }
            default -> throw new CommandParser.UnsupportedArgument("item component "+component);
        }
        if (value instanceof IntTag n) {
            int count=n.value();
            if (count<lo || count>hi) {
                r.at=at;
                String constraint=switch (component) {
                    case "minecraft:max_damage" -> "Value must be positive: ";
                    case "minecraft:damage","minecraft:repair_cost" -> "Value must be non-negative: ";
                    default -> "Value must be within range ["+lo+";"+hi+"]: ";
                };
                throw r.error(PREFIX+"malformed",component,constraint+count);
            }
            return;
        }
        throw new CommandParser.UnsupportedArgument("non-int value for item component "+component);
    }

    private static String qualified(String name) {
        return name.indexOf(':')<0 ? "minecraft:"+name : name.startsWith(":") ? "minecraft"+name : name;
    }
    private static void space(CommandReader r) {
        while (r.more() && Character.isWhitespace(r.peek())) r.at++;
    }
    private static void expect(CommandReader r,char character) {
        if (!r.more() || r.peek()!=character) throw r.error("parsing.expected",Character.toString(character));
        r.at++;
    }
}
