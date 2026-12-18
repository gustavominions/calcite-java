package calcite.command;

// Detached validation projection of MIT Calcite registry/components.calx and registry/codecs.calx.
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import calcite.world.CommandSnbtPrefix;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

final class CommandExtraItemCodecs {
    private static final Set<String> COMPONENTS=Set.of("block_entity_data","dyed_color","attribute_modifiers","trim",
            "profile","container_loot","block_state","use_cooldown","tool");
    private static final Set<String> OPERATIONS=Set.of("add_value","add_multiplied_base","add_multiplied_total");
    private static final Set<String> SLOTS=Set.of("any","mainhand","offhand","hand","feet","legs","chest","head","armor","body","saddle");
    private CommandExtraItemCodecs() {}

    static boolean handles(String type) { return type.startsWith("minecraft:") && COMPONENTS.contains(type.substring(10)); }

    static String error(String type,Tag value,CommandGrammar grammar,Function<String,Set<String>> snapshot) {
        return switch (type.substring(10)) {
            case "block_entity_data" -> blockEntity(value,grammar);
            case "dyed_color" -> color(value);
            case "attribute_modifiers" -> list(value,tag -> attribute(tag,grammar));
            case "trim" -> new Row(value).required("material",tag -> fileHolder(tag,"minecraft:trim_material",snapshot))
                    .required("pattern",tag -> fileHolder(tag,"minecraft:trim_pattern",snapshot)).finish();
            case "profile" -> profile(value);
            case "container_loot" -> new Row(value).required("loot_table",CommandExtraItemCodecs::id)
                    .field("seed",CommandExtraItemCodecs::numeric).finish();
            case "block_state" -> blockState(value);
            case "use_cooldown" -> new Row(value).required("seconds",tag -> floatRange(tag,true))
                    .field("cooldown_group",CommandExtraItemCodecs::id).finish();
            case "tool" -> tool(value,grammar,snapshot);
            default -> throw new AssertionError(type);
        };
    }

    private static String blockEntity(Tag value,CommandGrammar grammar) {
        if (!(value instanceof CompoundTag map))
            throw new CommandParser.UnsupportedArgument("block entity data alternative compound form");
        Tag type=map.children().get("id");
        return type==null ? "Expected 'id' field in "+show(map)
                : registry(type,"minecraft:block_entity_type",grammar);
    }

    private static String attribute(Tag value,CommandGrammar grammar) {
        return new Row(value).required("type",tag -> registry(tag,"minecraft:attribute",grammar))
                .required("id",CommandExtraItemCodecs::id).required("amount",CommandExtraItemCodecs::numeric)
                .required("operation",tag -> name(tag,OPERATIONS)).field("slot",tag -> name(tag,SLOTS))
                .field("display",tag -> {
                    if (!(tag instanceof CompoundTag map)) return "Not a map: "+show(tag);
                    Tag type=map.children().get("type");
                    if (type==null) return missing(map,"type");
                    String why=name(type,Set.of("default","hidden","override"));
                    if (why!=null) return why;
                    if (((StringTag)type).value().equals("override")) return new Row(tag)
                            .required("value",text -> CommandComponentArgument.error(text,grammar.entities)).finish();
                    return null;
                }).finish();
    }

    private static String color(Tag value) {
        if (number(value)!=null) return null;
        if (value instanceof ListTag list) {
            if (list.elements().size()!=3) return "Failed to parse either. First: Not a number; Second: Input is not a list of 3 elements";
            if (list.elements().stream().allMatch(tag -> number(tag)!=null)) return null;
        }
        throw new CommandParser.UnsupportedArgument("RGB vector diagnostic");
    }

    private static String profile(Tag value) {
        if (value instanceof StringTag) {
            String why=playerName(value);
            return why==null ? null : "Failed to parse either. First: Not a map: "+show(value)+"; Second: "+why;
        }
        if (!(value instanceof CompoundTag map)) return "Failed to parse either. First: Not a map: "+show(value)+"; Second: Not a string";
        return new Row(map).field("name",CommandExtraItemCodecs::playerName).field("id",tag ->
                    tag instanceof IntArrayTag array && array.value().length==4 ? null : "Input is not a list of 4 ints")
                .field("properties",tag -> {
                    if (tag instanceof ListTag l && l.elements().isEmpty() || tag instanceof CompoundTag entries && entries.children().isEmpty())
                        return null;
                    throw new CommandParser.UnsupportedArgument("profile properties codec");
                }).field("texture",CommandExtraItemCodecs::id).field("cape",CommandExtraItemCodecs::id)
                .field("elytra",CommandExtraItemCodecs::id).field("model",tag -> name(tag,Set.of("slim","wide"))).finish();
    }
    private static String playerName(Tag value) {
        if (!(value instanceof StringTag name)) return "Not a string";
        String player=name.value();
        if (player.length()>16) return "String \""+player+"\" is too long: "+player.length()+", expected range [0-16]";
        return player.chars().allMatch(c -> c>32 && c<127) ? null : "Player name contained disallowed characters: '"+player+"'";
    }

    private static String blockState(Tag value) {
        if (!(value instanceof CompoundTag map)) return "Not a map: "+show(value);
        var invalid=new java.util.LinkedHashMap<String,Tag>();
        for (var entry:map.children().entrySet()) if (!(entry.getValue() instanceof StringTag)) invalid.put(entry.getKey(),entry.getValue());
        if (invalid.isEmpty()) return null;
        throw new CommandParser.UnsupportedArgument("block_state invalid entry map diagnostics");
    }

    private static String tool(Tag value,CommandGrammar grammar,Function<String,Set<String>> snapshot) {
        var codecs=new CommandPredicateCodecs(grammar,snapshot);
        return new Row(value).required("rules",tag -> list(tag,rule -> new Row(rule)
                    .required("blocks",blocks -> codecs.holders(blocks,"minecraft:block"))
                    .field("speed",speed -> floatRange(speed,true)).field("correct_for_drops",CommandExtraItemCodecs::numeric).finish()))
                .field("default_mining_speed",CommandExtraItemCodecs::numeric)
                .field("damage_per_block",CommandExtraItemCodecs::nonnegative)
                .field("can_destroy_blocks_in_creative",CommandExtraItemCodecs::numeric).finish();
    }

    static String sound(Tag value,CommandGrammar grammar) {
        if (value instanceof StringTag name) {
            if (id(value)!=null) return "Not a map: "+show(value);
            return CommandItemValueCodecs.entryError(name.value(),grammar.registries.get("minecraft:sound_event"),
                    "minecraft:sound_event",true);
        }
        // The optional range is lenient. This is a value codec, not a sound request.
        return new Row(value).required("sound_id",CommandExtraItemCodecs::id).finish();
    }

    private static String fileHolder(Tag value,String registry,Function<String,Set<String>> names) {
        if (!(value instanceof StringTag name)) throw new CommandParser.UnsupportedArgument("inline "+registry+" record");
        if (id(value)!=null) return "Not a map: "+show(value);
        Set<String> contents=names.apply(registry);
        if (contents==null) throw new CommandParser.UnsupportedArgument("item component "+registry+" registry");
        return CommandItemValueCodecs.entryError(name.value(),contents,registry,true);
    }

    static String effect(Tag value,CommandGrammar grammar,boolean withId) {
        var row=new Row(value);
        if (withId) row.required("id",tag -> registry(tag,"minecraft:mob_effect",grammar));
        return row.field("amplifier",CommandExtraItemCodecs::numeric).field("duration",CommandExtraItemCodecs::numeric)
                .field("ambient",CommandExtraItemCodecs::numeric).field("show_particles",CommandExtraItemCodecs::numeric)
                .field("show_icon",CommandExtraItemCodecs::numeric)
                .field("hidden_effect",tag -> effect(tag,grammar,false)).finish();
    }

    static String consume(Tag value,CommandGrammar grammar,Function<String,Set<String>> snapshot) {
        if (!(value instanceof CompoundTag map)) return "Not a map: "+show(value);
        Tag type=map.children().get("type");
        if (type==null) return missing(map,"type");
        String issue=registry(type,"minecraft:consume_effect_type",grammar);
        if (issue!=null) return issue;
        return switch (qualified(((StringTag)type).value())) {
            case "minecraft:apply_effects" -> new Row(value)
                    .required("effects",tag -> list(tag,effect -> effect(effect,grammar,true)))
                    .field("probability",tag -> {
                        Number n=number(tag);
                        if (n==null) return "Not a number";
                        float probability=n.floatValue();
                        return probability>=0 && probability<=1 ? null : "Value must be within range [0.0;1.0]: "+probability;
                    }).finish();
            case "minecraft:remove_effects" -> new Row(value).required("effects",tag ->
                    new CommandPredicateCodecs(grammar,snapshot).holders(tag,"minecraft:mob_effect")).finish();
            case "minecraft:clear_all_effects" -> null;
            case "minecraft:teleport_randomly" -> new Row(value).field("diameter",tag -> floatRange(tag,true))
                    .field("directional_particles",CommandExtraItemCodecs::numeric).finish();
            case "minecraft:play_sound" -> new Row(value).required("sound",tag -> sound(tag,grammar)).finish();
            default -> throw new CommandParser.UnsupportedArgument("consume effect codec");
        };
    }

    static String snbtCompound(String literal) {
        var parsed=CommandSnbtPrefix.read(literal,0).orElseThrow(() ->
                new CommandParser.UnsupportedArgument("bounded SNBT compound diagnostic"));
        if (parsed.translation()==null) {
            if (parsed.end()<literal.length() && !literal.substring(parsed.end()).isBlank())
                throw new CommandParser.UnsupportedArgument("SNBT trailing data diagnostic");
            return parsed.value() instanceof CompoundTag ? null : "Expected compound tag, got "+show(parsed.value());
        }
        var description=switch (parsed.translation()) {
            case "argument.literal.incorrect" -> "Expected literal "+parsed.argument();
            case "snbt.parser.expected_unquoted_string" -> "Expected a valid unquoted string";
            case "snbt.parser.invalid_unquoted_start" -> "Invalid start of unquoted string";
            case "snbt.parser.empty_key" -> "Empty keys are not allowed";
            case "snbt.parser.expected_decimal_numeral" -> "Expected decimal numeral";
            case "snbt.parser.expected_number_or_boolean" -> "Expected a number or boolean";
            default -> throw new CommandParser.UnsupportedArgument("localized SNBT compound diagnostic");
        };
        int at=Math.min(parsed.end(),literal.length());
        return description+" at position "+at+": "+(at>10 ? "..." : "")+
                literal.substring(Math.max(0,at-10),at)+"<--[HERE]";
    }

    static String list(Tag value,Function<Tag,String> parser) {
        if (!(value instanceof ListTag list)) return "Not a list: "+show(value);
        var errors=new ArrayList<String>();
        for (Tag item:list.elements()) {
            if (item instanceof CompoundTag map && map.children().size()==1 && map.children().containsKey(""))
                item=map.children().get("");
            String why=parser.apply(item);
            if (why!=null) errors.add(why);
        }
        return errors.isEmpty() ? null : String.join("; ",errors.reversed());
    }

    private record Row(CompoundTag map,List<String> errors) {
        Row(Tag value) {
            this(value instanceof CompoundTag fields ? fields : null,new ArrayList<>());
            if (map==null) errors.add("Not a map: "+show(value));
        }
        Row required(String key,Function<Tag,String> parser) {
            if (map!=null && !map.children().containsKey(key)) errors.add(missing(map,key));
            return field(key,parser);
        }
        Row field(String key,Function<Tag,String> parser) {
            if (map!=null && map.children().containsKey(key)) {
                String why=parser.apply(map.children().get(key));
                if (why!=null) errors.add(why);
            }
            return this;
        }
        String finish() { return errors.isEmpty() ? null : String.join("; ",errors.reversed()); }
    }

    private static String registry(Tag value,String key,CommandGrammar grammar) {
        if (!(value instanceof StringTag name)) return "Not a string";
        return CommandItemValueCodecs.entryError(name.value(),grammar.registries.get(key),key,false);
    }
    private static String id(Tag value) {
        return value instanceof StringTag raw ? CommandItemValueCodecs.entryError(raw.value(),Set.of(qualified(raw.value())),"",false)
                : "Not a string";
    }
    private static String name(Tag tag,Set<String> names) {
        return tag instanceof StringTag name ? names.contains(name.value()) ? null : "Unknown element name: "+name.value() : "Not a string";
    }
    static String floatRange(Tag value,boolean positive) {
        Number n=number(value);
        if (n==null) return "Not a number";
        float f=n.floatValue();
        return (positive ? f>0 : f>=0) && Float.isFinite(f) ? null :
                "Value must be "+(positive ? "positive" : "non-negative")+": "+f;
    }
    static String nonnegative(Tag value) {
        Number n=number(value);
        return n==null ? "Not a number" : n.intValue()<0 ? "Value must be non-negative: "+n.intValue() : null;
    }
    private static String numeric(Tag value) { return number(value)==null ? "Not a number" : null; }
    static Number number(Tag value) {
        return switch (value) {
            case ByteTag n -> n.value(); case ShortTag n -> n.value(); case IntTag n -> n.value();
            case LongTag n -> n.value(); case FloatTag n -> n.value(); case DoubleTag n -> n.value();
            default -> null;
        };
    }
    private static String qualified(String name) {
        return name.indexOf(':')<0 ? "minecraft:"+name : name.startsWith(":") ? "minecraft"+name : name;
    }
    private static String show(Tag tag) { return CommandSnbtPrefix.print(tag); }
    private static String missing(CompoundTag node,String key) { return "No key "+key+" in MapLike["+show(node)+"]"; }
}
