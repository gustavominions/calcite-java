package calcite.command;

// Detached projection of pinned MIT Calcite's typed item metadata records.
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import calcite.world.CommandBlockProperties;
import calcite.world.CommandSnbtPrefix;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;

/** Positive and well-defined negative cases for the implemented metadata grammar records. */
final class CommandItemMetadata {
    private static final Set<String> HANDLED=Set.of("compostable","equippable","lodestone_tracker","can_break",
            "can_place_on","use_remainder","sulfur_cube_content","charged_projectiles","container",
            "recipes","item_model","tooltip_style","note_block_sound","written_book_content","writable_book_content",
            "consumable","instrument");
    private static final Set<String> EQUIPMENT=Set.of("mainhand","offhand","feet","legs","chest","head","body","saddle");
    private CommandItemMetadata() {}

    static boolean handles(String id) { return id.startsWith("minecraft:") && HANDLED.contains(id.substring(10)); }

    static String error(String id,Tag value,CommandGrammar grammar,Function<String,Set<String>> snapshot) {
        return switch (id.substring(10)) {
            case "item_model","tooltip_style","note_block_sound" -> identifier(value);
            case "recipes" -> list(value,CommandItemMetadata::identifier,Integer.MAX_VALUE);
            case "compostable" -> {
                var row=new Row(value);
                yield row.required("layers",CommandItemMetadata::resolvableInt).finish();
            }
            case "equippable" -> equippable(value,grammar);
            case "lodestone_tracker" -> lodestone(value);
            case "can_break","can_place_on" -> blockPredicates(value);
            case "written_book_content","writable_book_content" -> book(value,grammar,id.endsWith("written_book_content"));
            case "use_remainder","sulfur_cube_content" -> stackTemplate(value,grammar);
            case "charged_projectiles" -> list(value,tag -> stackTemplate(tag,grammar),1024);
            case "container" -> list(value,tag -> new Row(tag).required("slot",slot -> range(slot,0,255))
                    .required("item",item -> stackTemplate(item,grammar)).finish(),256);
            case "instrument" -> instrument(value,grammar,snapshot);
            case "consumable" -> consumable(value,grammar);
            default -> throw new CommandParser.UnsupportedArgument("item component "+id);
        };
    }

    private static String equippable(Tag data,CommandGrammar grammar) {
        var row=new Row(data);
        return row.required("slot",tag -> name(tag,EQUIPMENT))
                .optional("equip_sound",CommandItemMetadata::sound).optional("asset_id",CommandItemMetadata::identifier)
                .optional("camera_overlay",CommandItemMetadata::identifier)
                .optional("allowed_entities",tag -> holderSet(tag,grammar.entities::contains,"entity type"))
                .optional("dispensable",CommandItemMetadata::numeric).optional("swappable",CommandItemMetadata::numeric)
                .optional("damage_on_hurt",CommandItemMetadata::numeric).optional("equip_on_interact",CommandItemMetadata::numeric)
                .optional("can_be_sheared",CommandItemMetadata::numeric).optional("shearing_sound",CommandItemMetadata::sound)
                .finish();
    }

    private static String lodestone(Tag data) {
        return new Row(data).optional("target",value -> new Row(value).required("dimension",CommandItemMetadata::identifier)
                .required("pos",pos -> intVector(pos,3)).finish()).optional("tracked",CommandItemMetadata::numeric).finish();
    }

    private static String blockPredicates(Tag value) {
        if (value instanceof CompoundTag) return blockPredicate(value);
        if (!(value instanceof ListTag entries)) return "Failed to parse either. First: Not a list: "+show(value)+
                "; Second: Not a map: "+show(value);
        if (entries.elements().isEmpty()) return "List must have contents";
        for (Tag element:entries.elements()) {
            String malformed=blockPredicate(unwrap(element));
            if (malformed!=null) throw new CommandParser.UnsupportedArgument("adventure predicate list error composition");
        }
        return null;
    }

    private static String blockPredicate(Tag value) {
        return new Row(value).optional("blocks",ids -> holderSet(ids,CommandBlockProperties::defined,"block"))
                .optional("state",state -> {
                    if (!(state instanceof CompoundTag fields)) return "Not a map: "+show(state);
                    for (Tag criterion:fields.children().values()) {
                        if (criterion instanceof StringTag) continue;
                        var matcher=new Row(criterion);
                        String error=matcher.optional("min",CommandItemMetadata::text)
                                .optional("max",CommandItemMetadata::text).finish();
                        if (error!=null) throw new CommandParser.UnsupportedArgument("block state matcher diagnostics");
                    }
                    return null;
                }).optional("nbt",tag -> tag instanceof CompoundTag ? null : "Not a map: "+show(tag))
                .optional("components",CommandItemMetadata::emptyMatcher)
                .optional("predicates",CommandItemMetadata::emptyMatcher).finish();
    }

    private static String emptyMatcher(Tag value) {
        if (value instanceof CompoundTag map && map.children().isEmpty()) return null;
        throw new CommandParser.UnsupportedArgument("nested typed component matchers");
    }

    private static String holderSet(Tag value,Predicate<String> member,String registry) {
        if (value instanceof StringTag name) {
            String valueId=name.value();
            if (valueId.startsWith("#")) return identifier(new StringTag(valueId.substring(1)));
            if (member.test(qualified(valueId))) return null;
            throw new CommandParser.UnsupportedArgument("unknown holder in "+registry);
        }
        if (value instanceof ListTag list) {
            for (Tag entry:list.elements()) {
                if (!(unwrap(entry) instanceof StringTag name) || name.value().startsWith("#") ||
                        !member.test(qualified(name.value())))
                    throw new CommandParser.UnsupportedArgument("holder list diagnostic for "+registry);
            }
            return null;
        }
        throw new CommandParser.UnsupportedArgument("holder set codec for "+registry);
    }

    private static String book(Tag value,CommandGrammar grammar,boolean written) {
        var row=new Row(value);
        if (written) {
            row.required("title",title -> filterable(title,text -> bounded(text,32)))
                    .required("author",CommandItemMetadata::text).optional("generation",tag -> range(tag,0,3));
        }
        Function<Tag,String> page=written ? tag -> { CommandComponentArgument.require(tag,grammar.entities); return null; }
                : tag -> bounded(tag,1024);
        row.optional("pages",pages -> list(pages,leaf -> filterable(leaf,page),written?Integer.MAX_VALUE:100));
        if (written) row.optional("resolved",CommandItemMetadata::numeric);
        return row.finish();
    }

    private static String filterable(Tag value,Function<Tag,String> check) {
        if (value instanceof CompoundTag map && map.children().containsKey("raw"))
            return new Row(value).required("raw",check).optional("filtered",check).finish();
        return check.apply(value);
    }

    private static String bounded(Tag value,int most) {
        if (value instanceof StringTag text && text.value().length()<=most) return null;
        throw new CommandParser.UnsupportedArgument("bounded string diagnostic");
    }

    private static String stackTemplate(Tag tag,CommandGrammar grammar) {
        if (tag instanceof StringTag id && grammar.registries.get("minecraft:item").contains(qualified(id.value())))
            return null;
        if (!(tag instanceof CompoundTag values)) throw new CommandParser.UnsupportedArgument("stack template codec");
        if (!(values.children().get("id") instanceof StringTag name) ||
                !grammar.registries.get("minecraft:item").contains(qualified(name.value())))
            throw new CommandParser.UnsupportedArgument("stack template registry diagnostic");
        if (values.children().containsKey("components"))
            throw new CommandParser.UnsupportedArgument("nested stack template components");
        Tag amount=values.children().get("count");
        return amount==null ? null : range(amount,1,99);
    }

    private static String instrument(Tag data,CommandGrammar grammar,Function<String,Set<String>> snapshot) {
        if (data instanceof StringTag id) {
            Set<String> live=snapshot.apply("minecraft:instrument");
            if (live!=null && live.contains(qualified(id.value()))) return null;
            throw new CommandParser.UnsupportedArgument("instrument registry reference");
        }
        return new Row(data).required("sound_event",CommandItemMetadata::sound)
                .required("use_duration",CommandItemMetadata::numeric).required("range",CommandItemMetadata::numeric)
                .required("description",tag -> { CommandComponentArgument.require(tag,grammar.entities); return null; }).finish();
    }

    private static String consumable(Tag data,CommandGrammar grammar) {
        return new Row(data).optional("consume_seconds",CommandItemMetadata::numeric)
                .optional("animation",CommandItemMetadata::text).optional("sound",CommandItemMetadata::sound)
                .optional("has_consume_particles",CommandItemMetadata::numeric)
                .optional("on_consume_effects",tag -> {
                    if (!(tag instanceof ListTag effects)) return "Not a list: "+show(tag);
                    if (effects.elements().isEmpty()) return null;
                    for (Tag effect:effects.elements()) {
                        var map=unwrap(effect);
                        if (!(map instanceof CompoundTag row) || !(row.children().get("type") instanceof StringTag type) ||
                                !qualified(type.value()).equals("minecraft:remove_effects") ||
                                !(row.children().get("effects") instanceof StringTag name) || !name.value().startsWith("#"))
                            throw new CommandParser.UnsupportedArgument("consume effect codec");
                        String why=holderSet(name,grammar.registries.get("minecraft:mob_effect")::contains,"mob effect");
                        if (why!=null) return why;
                    }
                    return null;
                }).finish();
    }

    private static String resolvableInt(Tag tag) {
        if (number(tag)!=null) return null;
        String error=identifier(tag);
        return error==null ? null : "Failed to parse either. First: Not a number; Second: "+error;
    }

    private static String sound(Tag tag) {
        if (tag instanceof StringTag) {
            String invalid=identifier(tag);
            if (invalid!=null) return "Not a map: "+show(tag);
            throw new CommandParser.UnsupportedArgument("sound registry reference");
        }
        return new Row(tag).required("sound_id",CommandItemMetadata::identifier).finish();
    }

    private static String list(Tag tag,Function<Tag,String> element,int limit) {
        if (!(tag instanceof ListTag values)) return "Not a list: "+show(tag);
        if (values.elements().size()>limit) throw new CommandParser.UnsupportedArgument("bounded list diagnostic");
        var errors=new ArrayList<String>();
        for (Tag item:values.elements()) {
            String error=element.apply(unwrap(item));
            if (error!=null) errors.add(error);
        }
        if (!errors.isEmpty()) throw new CommandParser.UnsupportedArgument("list partial-value diagnostic");
        return null;
    }

    private record Row(CompoundTag map,List<String> errors) {
        Row(Tag value) {
            this(value instanceof CompoundTag compound ? compound : null,new ArrayList<>());
            if (map==null) errors.add("Not a map: "+show(value));
        }
        Row required(String key,Function<Tag,String> test) {
            if (map!=null && !map.children().containsKey(key)) errors.add("No key "+key+" in MapLike["+show(map)+"]");
            return optional(key,test);
        }
        Row optional(String key,Function<Tag,String> test) {
            Tag value=map==null ? null : map.children().get(key);
            if (value!=null) {
                String error=test.apply(value);
                if (error!=null) errors.add(error);
            }
            return this;
        }
        String finish() { return errors.isEmpty() ? null : String.join("; ",errors.reversed()); }
    }

    private static Tag unwrap(Tag value) {
        if (value instanceof CompoundTag map && map.children().size()==1 && map.children().containsKey(""))
            return map.children().get("");
        return value;
    }
    private static String intVector(Tag tag,int count) {
        if (tag instanceof IntArrayTag n) return n.value().length==count ? null : "Input is not a list of "+count+" ints";
        if (!(tag instanceof ListTag list)) return "Not a list";
        for (Tag entry:list.elements()) if (number(unwrap(entry))==null) return "Some elements are not ints: "+show(tag);
        return list.elements().size()==count ? null : "Input is not a list of "+count+" ints";
    }
    private static String name(Tag tag,Set<String> allowed) {
        if (!(tag instanceof StringTag name)) return "Not a string";
        return allowed.contains(name.value()) ? null : "Unknown element name: "+name.value();
    }
    private static String text(Tag tag) { return tag instanceof StringTag ? null : "Not a string"; }
    private static String numeric(Tag tag) { return number(tag)==null ? "Not a number" : null; }
    private static String range(Tag tag,int min,int max) {
        Number number=number(tag);
        if (number==null) return "Not a number";
        int n=number.intValue();
        return n>=min && n<=max ? null : "Value "+n+" outside of range ["+min+":"+max+"]";
    }
    private static String identifier(Tag tag) {
        if (!(tag instanceof StringTag value)) return "Not a string";
        String error=CommandItemValueCodecs.entryError(value.value(),Set.of(qualified(value.value())),"",false);
        return error;
    }
    private static String qualified(String name) { return name.indexOf(':')<0 ? "minecraft:"+name : name.startsWith(":") ? "minecraft"+name : name; }
    private static String show(Tag tag) { return CommandSnbtPrefix.print(tag); }
    private static Number number(Tag tag) {
        return switch (tag) {
            case ByteTag n -> n.value(); case ShortTag n -> n.value(); case IntTag n -> n.value();
            case LongTag n -> n.value(); case FloatTag n -> n.value(); case DoubleTag n -> n.value();
            default -> null;
        };
    }
}
