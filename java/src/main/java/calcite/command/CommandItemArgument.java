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

    /** The existing value readers that can back a projected component suggestion.
     * This does not change accepted commands or their live item encoding checks. */
    static boolean completionCodec(String component) {
        return UNIT.contains(component)||Set.of("minecraft:custom_name","minecraft:item_name",
                "minecraft:custom_data","minecraft:enchantment_glint_override","minecraft:rarity",
                "minecraft:max_stack_size","minecraft:max_damage","minecraft:damage",
                "minecraft:repair_cost","minecraft:ominous_bottle_amplifier").contains(component)
                ||CommandItemValueCodecs.handles(component)||CommandItemMetadata.handles(component)
                ||CommandItemVariants.handles(component)||CommandExtraItemCodecs.handles(component);
    }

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

    static void validate(CommandReader r,String component,Tag value,int at,
                                 CommandGrammar grammar,Function<String,Set<String>> snapshot) {
        if (component.equals("minecraft:custom_name") || component.equals("minecraft:item_name")) {
            String error=CommandComponentArgument.error(value,grammar.entities);
            if (error!=null) {
                r.at=at;
                throw r.error(PREFIX+"malformed",component,error);
            }
            return;
        }
        if (CommandItemValueCodecs.handles(component) || CommandItemMetadata.handles(component) ||
                CommandItemVariants.handles(component) || CommandExtraItemCodecs.handles(component)) {
            String error=CommandItemValueCodecs.handles(component)
                    ? CommandItemValueCodecs.error(component,value,grammar,snapshot)
                    : CommandItemMetadata.handles(component) ? CommandItemMetadata.error(component,value,grammar,snapshot)
                    : CommandItemVariants.handles(component) ? CommandItemVariants.error(component,value,grammar,snapshot)
                    : CommandExtraItemCodecs.error(component,value,grammar,snapshot);
            if (error!=null) {
                r.at=at;
                throw r.error(PREFIX+"malformed",component,error);
            }
            return;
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
        Number n=CommandExtraItemCodecs.number(value);
        if (n!=null) {
            int count=n.intValue();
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
        r.at=at;
        throw r.error(PREFIX+"malformed",component,"Not a number");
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
