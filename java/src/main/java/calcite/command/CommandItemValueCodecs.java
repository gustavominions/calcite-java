package calcite.command;

// Projection of pinned MIT Calcite's command-facing item codecs.
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import calcite.world.CommandSnbtPrefix;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Set;
import java.util.function.Function;

/** Validates selected typed item-component input shapes without creating a game stack. */
final class CommandItemValueCodecs {
    private static final Set<String> HANDLED=Set.of("minecraft:enchantments","minecraft:stored_enchantments",
            "minecraft:entity_data","minecraft:potion_contents","minecraft:potion_duration_scale",
            "minecraft:map_id","minecraft:bucket_entity_data","minecraft:bundle_contents");
    private CommandItemValueCodecs() {}
    static boolean handles(String type) { return HANDLED.contains(type); }

    static String error(String type,Tag value,CommandGrammar grammar,Function<String,Set<String>> snapshot) {
        return switch (type) {
            case "minecraft:enchantments","minecraft:stored_enchantments" -> enchantments(value,snapshot);
            case "minecraft:entity_data" -> entity(value,grammar);
            case "minecraft:potion_contents" -> potion(value,grammar);
            case "minecraft:potion_duration_scale","minecraft:map_id" -> number(value)==null ? "Not a number" : null;
            case "minecraft:bucket_entity_data" -> {
                if (value instanceof CompoundTag) yield null;
                throw new CommandParser.UnsupportedArgument("bucket entity SNBT literal codec");
            }
            case "minecraft:bundle_contents" -> bundle(value,grammar);
            default -> throw new IllegalStateException("unrecognized item validator");
        };
    }

    private static String enchantments(Tag value,Function<String,Set<String>> snapshot) {
        if (!(value instanceof CompoundTag map)) return "Not a map: "+show(value);
        if (map.children().isEmpty()) return null;
        Set<String> names=snapshot.apply("minecraft:enchantment");
        if (names==null) throw new CommandParser.UnsupportedArgument("item component enchantment registry");
        var claimed=new HashSet<String>();
        var missed=new LinkedHashMap<String,Tag>();
        var errors=new ArrayList<String>();
        for (var entry:map.children().entrySet()) {
            String name=qualified(entry.getKey());
            String key=entryError(entry.getKey(),names,"minecraft:enchantment",true);
            Number level=number(entry.getValue());
            String val=level==null ? "Not a number" : level.intValue()>=1 && level.intValue()<=255 ? null :
                    "Value "+level.intValue()+" outside of range [1:255]";
            if (key==null && val==null && !claimed.add(name)) val="Duplicate entry for key: '"+name+"'";
            else if (key==null && val!=null) claimed.add(name);
            if (key!=null || val!=null) {
                missed.put(entry.getKey(),entry.getValue());
                errors.add(key==null?val:val==null?key:val+"; "+key);
            }
        }
        return errors.isEmpty() ? null : String.join("; ",errors.reversed())+" missed input: "+show(new CompoundTag(missed));
    }

    private static String entity(Tag value,CommandGrammar grammar) {
        if (!(value instanceof CompoundTag map)) throw new CommandParser.UnsupportedArgument("entity data literal codec");
        Tag id=map.children().get("id");
        if (id==null) return "Expected 'id' field in "+show(value);
        if (!(id instanceof StringTag name)) return "Not a string";
        return entryError(name.value(),grammar.entities,"minecraft:entity_type",false);
    }

    private static String potion(Tag value,CommandGrammar grammar) {
        var names=grammar.registries.get("minecraft:potion");
        if (value instanceof StringTag potion) {
            String error=entryError(potion.value(),names,"minecraft:potion",false);
            return error==null ? null : "Failed to parse either. First: Not a map: "+show(value)+"; Second: "+error;
        }
        if (!(value instanceof CompoundTag map))
            return "Failed to parse either. First: Not a map: "+show(value)+"; Second: Not a string";
        var errors=new ArrayList<String>();
        var fields=map.children();
        if (fields.containsKey("potion")) {
            Tag potion=fields.get("potion");
            String error=potion instanceof StringTag name ? entryError(name.value(),names,"minecraft:potion",false) : "Not a string";
            if (error!=null) errors.add(error);
        }
        if (fields.containsKey("custom_color") && number(fields.get("custom_color"))==null) errors.add("Not a number");
        if (fields.containsKey("custom_effects") &&
                (!(fields.get("custom_effects") instanceof ListTag list) || !list.elements().isEmpty()))
            throw new CommandParser.UnsupportedArgument("potion custom effects codec");
        if (fields.containsKey("custom_name") && !(fields.get("custom_name") instanceof StringTag)) errors.add("Not a string");
        // The record's optional fields retain a partial value. Either reports that arm's
        // diagnostics alone, unlike when both arms lack any value.
        return errors.isEmpty() ? null : String.join("; ",errors.reversed());
    }

    private static String bundle(Tag value,CommandGrammar grammar) {
        if (!(value instanceof ListTag list)) return "Not a list: "+show(value);
        for (Tag entry:list.elements()) {
            if (!(entry instanceof CompoundTag map) || !(map.children().get("id") instanceof StringTag id))
                throw new CommandParser.UnsupportedArgument("bundle stack record codec");
            String name=qualified(id.value());
            if (name.equals("minecraft:air") || !grammar.registries.get("minecraft:item").contains(name))
                throw new CommandParser.UnsupportedArgument("bundle stack registry diagnostic");
            if (map.children().containsKey("components"))
                throw new CommandParser.UnsupportedArgument("bundle nested component codec");
            Tag count=map.children().get("count");
            if (count!=null && (!(count instanceof IntTag n) || n.value()<1 || n.value()>99))
                throw new CommandParser.UnsupportedArgument("bundle stack count diagnostic");
        }
        return null;
    }

    static String entryError(String raw,Set<String> names,String registry,boolean fixed) {
        String id=qualified(raw);
        int colon=id.indexOf(':');
        String namespace=id.substring(0,colon), path=id.substring(colon+1);
        if (!namespace.matches("[a-z0-9_.-]*"))
            return "Not a valid resource location: "+raw+" Non [a-z0-9_.-] character in namespace of identifier: "+id;
        if (!path.matches("[a-z0-9/._-]*"))
            return "Not a valid resource location: "+raw+" Non [a-z0-9/._-] character in path of location: "+id;
        if (names.contains(id)) return null;
        return fixed ? "Failed to get element "+id+" from registry "+registry :
                "Unknown registry key in ResourceKey[minecraft:root / "+registry+"]: "+id;
    }

    private static String qualified(String value) {
        return value.indexOf(':')<0 ? "minecraft:"+value : value.startsWith(":") ? "minecraft"+value : value;
    }
    private static String show(Tag value) { return CommandSnbtPrefix.print(value); }
    private static Number number(Tag value) {
        return switch (value) {
            case ByteTag n -> n.value();
            case ShortTag n -> n.value();
            case IntTag n -> n.value();
            case LongTag n -> n.value();
            case FloatTag n -> n.value();
            case DoubleTag n -> n.value();
            default -> null;
        };
    }
}
