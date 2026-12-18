package calcite.command;

// Port of pinned MIT Calcite item variant keys and option codecs.
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import calcite.world.CommandSnbtPrefix;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

final class CommandItemVariants {
    private static final Set<String> DYES=Set.of("white","orange","magenta","light_blue","yellow","lime","pink","gray",
            "light_gray","cyan","purple","blue","brown","green","red","black");
    private static final Set<String> DYE_TYPES=Set.of("dye","base_color","wolf/collar","cat/collar","sheep/color",
            "shulker/color","cushion/color","tropical_fish/base_color","tropical_fish/pattern_color");
    private static final Map<String,Set<String>> ENUMS=Map.ofEntries(
            Map.entry("fox/variant",Set.of("red","snow")),Map.entry("salmon/size",Set.of("small","medium","large")),
            Map.entry("parrot/variant",Set.of("red_blue","blue","green","yellow_blue","gray")),
            Map.entry("mooshroom/variant",Set.of("red","brown")),
            Map.entry("rabbit/variant",Set.of("brown","white","black","white_splotched","gold","salt","evil")),
            Map.entry("horse/variant",Set.of("white","creamy","chestnut","brown","black","gray","dark_brown")),
            Map.entry("llama/variant",Set.of("creamy","white","brown","gray")),
            Map.entry("axolotl/variant",Set.of("lucy","wild","gold","cyan","blue")),
            Map.entry("tropical_fish/pattern",Set.of("kob","sunstreak","snooper","dasher","brinely","spotty",
                    "flopper","stripey","glitter","blockfish","betty","clayfish")));
    private static final Set<String> FIXED=Set.of("villager/variant","wolf/variant","wolf/sound_variant",
            "pig/variant","pig/sound_variant","cow/variant","cow/sound_variant","chicken/variant",
            "chicken/sound_variant","zombie_nautilus/variant","frog/variant","painting/variant","cat/variant",
            "cat/sound_variant","block_transformer","jukebox_playable","provides_pottery_pattern","damage_type");
    private static final Set<String> RECORDS=Set.of("blocks_attacks","fireworks","firework_explosion","banner_patterns",
            "pot_decorations","repairable","provides_banner_patterns","damage_resistant","enchantable");

    private CommandItemVariants() {}

    static boolean handles(String id) {
        if (!id.startsWith("minecraft:")) return false;
        String type=id.substring(10);
        return DYE_TYPES.contains(type) || ENUMS.containsKey(type) || FIXED.contains(type) || RECORDS.contains(type);
    }

    static String error(String id,Tag value,CommandGrammar grammar,Function<String,Set<String>> snapshot) {
        String type=id.substring(10);
        if (DYE_TYPES.contains(type)) return enumeration(value,DYES);
        if (ENUMS.containsKey(type)) return enumeration(value,ENUMS.get(type));
        if (FIXED.contains(type)) {
            String registry=switch (type) {
                case "villager/variant" -> "villager_type";
                case "jukebox_playable" -> "jukebox_song";
                case "provides_pottery_pattern" -> "decorated_pot_pattern";
                default -> type.replace('/','_');
            };
            return holder(value,"minecraft:"+registry,grammar,snapshot,true);
        }
        var codes=new CommandPredicateCodecs(grammar,snapshot);
        return switch (type) {
            case "blocks_attacks" -> new Row(value).field("block_delay_seconds",tag -> positive(tag,false))
                    .field("disable_cooldown_scale",tag -> positive(tag,false))
                    .field("damage_reductions",tag -> list(tag,reduction -> new Row(reduction)
                            .field("horizontal_blocking_angle",angle -> positive(angle,true))
                            .field("type",types -> codes.holders(types,"minecraft:damage_type"))
                            .required("base",CommandItemVariants::numeric).required("factor",CommandItemVariants::numeric).finish()))
                    .field("item_damage",tag -> new Row(tag).required("threshold",n -> positive(n,false))
                            .required("base",CommandItemVariants::numeric).required("factor",CommandItemVariants::numeric).finish())
                    .field("bypassed_by",tag -> codes.holders(tag,"minecraft:damage_type"))
                    .field("block_sound",tag -> sound(tag,grammar,snapshot))
                    .field("disabled_sound",tag -> sound(tag,grammar,snapshot)).finish();
            case "firework_explosion" -> explosion(value);
            case "fireworks" -> new Row(value).field("flight_duration",CommandItemVariants::numeric)
                    .field("explosions",tag -> tag instanceof ListTag items && items.elements().size()>256
                            ? "List is too long: "+items.elements().size()+", expected range [0-256]"
                            : list(tag,CommandItemVariants::explosion)).finish();
            case "banner_patterns" -> list(value,tag -> new Row(tag)
                    .required("pattern",pattern -> bannerPattern(pattern,grammar,snapshot))
                    .required("color",color -> enumeration(color,DYES)).finish());
            case "pot_decorations" -> new Row(value)
                    .field("back",item -> CommandStackTemplate.error(item,grammar,snapshot))
                    .field("left",item -> CommandStackTemplate.error(item,grammar,snapshot))
                    .field("right",item -> CommandStackTemplate.error(item,grammar,snapshot))
                    .field("front",item -> CommandStackTemplate.error(item,grammar,snapshot)).finish();
            case "repairable" -> new Row(value).required("items",tag -> codes.holders(tag,"minecraft:item")).finish();
            case "provides_banner_patterns" -> codes.holders(value,"minecraft:banner_pattern");
            case "damage_resistant" -> new Row(value).required("types",tag -> codes.holders(tag,"minecraft:damage_type")).finish();
            case "enchantable" -> new Row(value).required("value",tag -> positive(tag,true)).finish();
            default -> throw new CommandParser.UnsupportedArgument("item variant "+id);
        };
    }

    private static String explosion(Tag value) {
        return new Row(value).required("shape",tag -> enumeration(tag,Set.of("small_ball","large_ball","star","creeper","burst")))
                .field("colors",tag -> list(tag,CommandItemVariants::numeric)).field("fade_colors",tag -> list(tag,CommandItemVariants::numeric))
                .field("has_trail",CommandItemVariants::bool).field("has_twinkle",CommandItemVariants::bool).finish();
    }

    private static String bannerPattern(Tag value,CommandGrammar grammar,Function<String,Set<String>> snapshot) {
        if (value instanceof CompoundTag) throw new CommandParser.UnsupportedArgument("inline banner pattern record");
        if (!(value instanceof StringTag)) return "Not a map: "+show(value);
        String error=holder(value,"minecraft:banner_pattern",grammar,snapshot,true);
        return error!=null && error.startsWith("Not a valid resource location: ") ? "Not a map: "+show(value) : error;
    }

    private static String sound(Tag value,CommandGrammar grammar,Function<String,Set<String>> snapshot) {
        return holder(value,"minecraft:sound_event",grammar,snapshot,false);
    }

    private static String holder(Tag value,String registry,CommandGrammar grammar,Function<String,Set<String>> snapshot,boolean fixed) {
        if (!(value instanceof StringTag string)) {
            if (fixed) return "Not a string";
            throw new CommandParser.UnsupportedArgument("inline "+registry+" codec");
        }
        Set<String> names=grammar.registries.get(registry);
        if (names==null) names=snapshot.apply(registry);
        if (names==null) throw new CommandParser.UnsupportedArgument("item component registry "+registry);
        return CommandItemValueCodecs.entryError(string.value(),names,registry,fixed);
    }

    private record Row(CompoundTag map,List<String> errors) {
        Row(Tag value) {
            this(value instanceof CompoundTag compound ? compound : null,new ArrayList<>());
            if (map==null) errors.add("Not a map: "+show(value));
        }
        Row required(String key,Function<Tag,String> test) {
            if (map!=null && !map.children().containsKey(key)) errors.add("No key "+key+" in MapLike["+show(map)+"]");
            return field(key,test);
        }
        Row field(String key,Function<Tag,String> test) {
            Tag value=map==null ? null : map.children().get(key);
            if (value!=null) {
                String error=test.apply(value);
                if (error!=null) errors.add(error);
            }
            return this;
        }
        String finish() { return errors.isEmpty() ? null : String.join("; ",errors.reversed()); }
    }

    private static String list(Tag value,Function<Tag,String> item) {
        if (!(value instanceof ListTag list)) return "Not a list: "+show(value);
        var errors=new ArrayList<String>();
        for (Tag entry:list.elements()) {
            if (entry instanceof CompoundTag map && map.children().size()==1 && map.children().containsKey(""))
                entry=map.children().get("");
            String why=item.apply(entry);
            if (why!=null) errors.add(why);
        }
        return errors.isEmpty() ? null : String.join("; ",errors.reversed());
    }

    private static String enumeration(Tag value,Set<String> names) {
        if (!(value instanceof StringTag name)) return "Not a string";
        return names.contains(name.value()) ? null : "Unknown element name: "+name.value();
    }
    private static String positive(Tag value,boolean strict) {
        Number n=number(value);
        if (n==null) return "Not a number";
        if (strict ? n.doubleValue()>0 : n.doubleValue()>=0) return null;
        return "Value must be "+(strict?"positive":"non-negative")+": "+n;
    }
    private static String bool(Tag value) { return number(value)==null ? "Not a boolean" : null; }
    private static String numeric(Tag value) { return number(value)==null ? "Not a number" : null; }
    private static Number number(Tag value) {
        return switch (value) {
            case ByteTag n -> n.value(); case ShortTag n -> n.value(); case IntTag n -> n.value();
            case LongTag n -> n.value(); case FloatTag n -> n.value(); case DoubleTag n -> n.value();
            default -> null;
        };
    }
    private static String show(Tag value) { return CommandSnbtPrefix.print(value); }
}
