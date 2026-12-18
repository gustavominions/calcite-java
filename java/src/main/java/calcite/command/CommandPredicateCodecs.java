package calcite.command;

// Port of pinned MIT Calcite registry/predicates.calx command-side data validation.
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import calcite.world.CommandSnbtPrefix;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

/** A syntax-validation projection of component predicate codecs. No predicate is evaluated. */
final class CommandPredicateCodecs {
    private static final Set<String> SLOTS=Set.of("any","mainhand","offhand","hand","feet","legs","chest",
            "head","armor","body","saddle");
    private final CommandGrammar grammar;
    private final Function<String,Set<String>> snapshot;

    CommandPredicateCodecs(CommandGrammar grammar,Function<String,Set<String>> snapshot) {
        this.grammar=grammar;
        this.snapshot=snapshot;
    }

    String error(String type,Tag value) {
        return switch (type) {
            case "minecraft:damage" -> new Record(value).field("durability",CommandPredicateCodecs::ints)
                    .field("damage",CommandPredicateCodecs::ints).finish();
            case "minecraft:enchantments","minecraft:stored_enchantments" -> list(value,leaf ->
                    new Record(leaf).field("enchantments",tag -> holders(tag,"minecraft:enchantment"))
                            .field("levels",CommandPredicateCodecs::ints).finish());
            case "minecraft:potion_contents" -> new Record(value)
                    .field("potions",tag -> holders(tag,"minecraft:potion"))
                    .field("effects",tag -> collection(tag,this::effects)).finish();
            case "minecraft:custom_data" -> compoundPredicate(value);
            case "minecraft:container","minecraft:bundle_contents" -> new Record(value)
                    .field("items",tag -> collection(tag,this::item)).finish();
            case "minecraft:firework_explosion" -> explosion(value);
            case "minecraft:fireworks" -> new Record(value).field("explosions",tag -> collection(tag,CommandPredicateCodecs::explosion))
                    .field("flight_duration",CommandPredicateCodecs::ints).finish();
            case "minecraft:writable_book_content" -> new Record(value)
                    .field("pages",tag -> collection(tag,CommandPredicateCodecs::text)).finish();
            case "minecraft:written_book_content" -> new Record(value)
                    .field("pages",tag -> collection(tag,this::component)).field("author",CommandPredicateCodecs::text)
                    .field("title",CommandPredicateCodecs::text).field("generation",CommandPredicateCodecs::ints)
                    .field("resolved",CommandPredicateCodecs::numberError).finish();
            case "minecraft:attribute_modifiers" -> new Record(value)
                    .field("modifiers",tag -> collection(tag,this::modifier)).finish();
            case "minecraft:trim" -> new Record(value).field("material",tag -> holders(tag,"minecraft:trim_material"))
                    .field("pattern",tag -> holders(tag,"minecraft:trim_pattern")).finish();
            case "minecraft:jukebox_playable" -> new Record(value)
                    .field("song",tag -> holders(tag,"minecraft:jukebox_song")).finish();
            case "minecraft:villager/variant" -> holders(value,"minecraft:villager_type");
            default -> throw new CommandParser.UnsupportedArgument("item predicate codec "+type);
        };
    }

    private String effects(Tag value) {
        if (!(value instanceof CompoundTag map)) return "Not a map: "+show(value);
        var errors=new ArrayList<String>();
        var missed=new LinkedHashMap<String,Tag>();
        for (var entry:map.children().entrySet()) {
            String key=CommandItemValueCodecs.entryError(entry.getKey(),grammar.registries.get("minecraft:mob_effect"),
                    "minecraft:mob_effect",false);
            String got=new Record(entry.getValue()).field("amplifier",CommandPredicateCodecs::ints)
                    .field("duration",CommandPredicateCodecs::ints).field("ambient",CommandPredicateCodecs::numberError)
                    .field("visible",CommandPredicateCodecs::numberError).finish();
            if (key!=null || got!=null) {
                errors.add(got==null?key:key==null?got:got+"; "+key);
                missed.put(entry.getKey(),entry.getValue());
            }
        }
        return errors.isEmpty() ? null : String.join("; ",errors.reversed())+" missed input: "+show(new CompoundTag(missed));
    }

    private String modifier(Tag value) {
        return new Record(value).field("attribute",tag -> holders(tag,"minecraft:attribute"))
                .field("id",CommandPredicateCodecs::identifier).field("amount",tag -> bounds(tag,false))
                .field("operation",tag -> enumeration(tag,Set.of("add_value","add_multiplied_base","add_multiplied_total")))
                .field("slot",tag -> enumeration(tag,SLOTS)).finish();
    }

    private String item(Tag value) {
        return new Record(value).field("items",tag -> holders(tag,"minecraft:item"))
                .field("count",CommandPredicateCodecs::ints).field("components",CommandPredicateCodecs::emptyMatchers)
                .field("predicates",CommandPredicateCodecs::emptyMatchers).finish();
    }

    private String component(Tag value) {
        CommandComponentArgument.require(value,grammar.entities);
        return null;
    }

    private static String emptyMatchers(Tag value) {
        if (value instanceof CompoundTag compound && compound.children().isEmpty()) return null;
        throw new CommandParser.UnsupportedArgument("nested item predicate component matchers");
    }

    private static String explosion(Tag value) {
        return new Record(value).field("shape",tag -> enumeration(tag,Set.of("small_ball","large_ball","star","creeper","burst")))
                .field("has_twinkle",CommandPredicateCodecs::numberError).field("has_trail",CommandPredicateCodecs::numberError)
                .finish();
    }

    private static String collection(Tag value,Function<Tag,String> leaf) {
        return new Record(value).field("contains",tag -> list(tag,leaf))
                .field("count",tag -> list(tag,count -> new Record(count).required("test",leaf)
                        .required("count",CommandPredicateCodecs::ints).finish()))
                .field("size",CommandPredicateCodecs::ints).finish();
    }

    private String holders(Tag value,String registry) {
        Set<String> names=grammar.registries.get(registry);
        if (names==null) names=snapshot.apply(registry);
        if (value instanceof StringTag tag && tag.value().startsWith("#")) {
            String valid=identifier(new StringTag(tag.value().substring(1)));
            if (valid==null) return null;  // The validation context supplies even empty tags.
            if (names==null) throw new CommandParser.UnsupportedArgument("holder names "+registry);
            String list="Not a list: "+show(value);
            String single=CommandItemValueCodecs.entryError(tag.value(),names,registry,true);
            return either(valid,either(list,single));
        }
        if (names==null) throw new CommandParser.UnsupportedArgument("holder names "+registry);
        Set<String> available=names;
        if (value instanceof ListTag list) return list(list,tag -> holder(tag,available,registry));
        String key=holder(value,available,registry);
        if (key==null) return null;
        return either(value instanceof StringTag ? "Not a tag id" : "Not a string",
                either("Not a list: "+show(value),key));
    }

    private static String holder(Tag value,Set<String> names,String registry) {
        return value instanceof StringTag name ? CommandItemValueCodecs.entryError(name.value(),names,registry,true)
                : "Not a string";
    }

    private static String compoundPredicate(Tag value) {
        if (value instanceof CompoundTag) return null;
        if (value instanceof StringTag text) {
            var accepted=CommandSnbtPrefix.read(text.value(),0);
            if (accepted.isPresent() && accepted.get().translation()==null && accepted.get().value() instanceof CompoundTag &&
                    text.value().substring(accepted.get().end()).isBlank()) return null;
            throw new CommandParser.UnsupportedArgument("SNBT-string predicate diagnostic");
        }
        return either("Not a string","Not a compound tag: "+show(value));
    }

    private record Record(CompoundTag data,List<String> errors) {
        Record(Tag tag) {
            this(tag instanceof CompoundTag map ? map : null,new ArrayList<>());
            if (data==null) errors.add("Not a map: "+show(tag));
        }
        Record field(String key,Function<Tag,String> check) {
            Tag value=data==null ? null : data.children().get(key);
            if (value!=null) {
                String why=check.apply(value);
                if (why!=null) errors.add(why);
            }
            return this;
        }
        Record required(String key,Function<Tag,String> check) {
            if (data!=null && !data.children().containsKey(key)) errors.add("No key "+key+" in MapLike["+show(data)+"]");
            return field(key,check);
        }
        String finish() { return errors.isEmpty() ? null : String.join("; ",errors.reversed()); }
    }

    private static String ints(Tag value) { return bounds(value,true); }

    private static String bounds(Tag value,boolean integer) {
        if (value instanceof CompoundTag map) {
            Tag low=map.children().get("min"), high=map.children().get("max");
            Number lo=number(low), hi=number(high);
            if (low!=null && lo==null || high!=null && hi==null) {
                if (low!=null && lo==null && high!=null && hi==null) return "Not a number; Not a number";
                return "Not a number";
            }
            if (lo!=null && hi!=null) {
                if (integer && lo.intValue()>hi.intValue())
                    return swapped(Integer.toString(lo.intValue()),Integer.toString(hi.intValue()));
                if (!integer && Double.compare(lo.doubleValue(),hi.doubleValue())>0)
                    return swapped(Double.toString(lo.doubleValue()),Double.toString(hi.doubleValue()));
            }
            return null;
        }
        return number(value)==null ? either("Not a map: "+show(value),"Not a number") : null;
    }

    private static String swapped(String lo,String hi) {
        return "Swapped bounds in range: Optional["+lo+"] is higher than Optional["+hi+"]";
    }
    private static String enumeration(Tag value,Set<String> names) {
        if (!(value instanceof StringTag name)) return "Not a string";
        return names.contains(name.value()) ? null : "Unknown element name: "+name.value();
    }
    private static String identifier(Tag value) {
        if (!(value instanceof StringTag name)) return "Not a string";
        String raw=name.value();
        String id=raw.indexOf(':')<0 ? "minecraft:"+raw : raw.startsWith(":") ? "minecraft"+raw : raw;
        return CommandItemValueCodecs.entryError(raw,Set.of(id),"",false);
    }
    private static String list(Tag value,Function<Tag,String> validator) {
        if (!(value instanceof ListTag sequence)) return "Not a list: "+show(value);
        var errors=new ArrayList<String>();
        for (Tag entry:sequence.elements()) {
            String error=validator.apply(unwrap(entry));
            if (error!=null) errors.add(error);
        }
        return errors.isEmpty() ? null : String.join("; ",errors.reversed());
    }
    private static Tag unwrap(Tag tag) {
        if (tag instanceof CompoundTag map && map.children().size()==1 && map.children().containsKey(""))
            return map.children().get("");
        return tag;
    }
    private static String either(String first,String second) {
        return "Failed to parse either. First: "+first+"; Second: "+second;
    }
    private static String text(Tag value) { return value instanceof StringTag ? null : "Not a string"; }
    private static String numberError(Tag value) { return number(value)==null ? "Not a number" : null; }
    private static String show(Tag value) { return CommandSnbtPrefix.print(value); }
    private static Number number(Tag value) {
        return switch (value) {
            case null -> null;
            case ByteTag n -> n.value(); case ShortTag n -> n.value(); case IntTag n -> n.value();
            case LongTag n -> n.value(); case FloatTag n -> n.value(); case DoubleTag n -> n.value();
            default -> null;
        };
    }
}
