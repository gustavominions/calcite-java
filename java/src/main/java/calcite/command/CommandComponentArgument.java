package calcite.command;

// Parse-only projection of MIT Calcite registry/codecs.calx and chat/component.calx.
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import calcite.world.CommandSnbtPrefix;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Shape and diagnostic validation only; never resolves component subjects or executes events. */
final class CommandComponentArgument {
    private static final List<String> FLAGS=List.of("bold","italic","underlined","strikethrough","obfuscated");
    private static final Set<String> COLORS=Set.of("black","dark_blue","dark_green","dark_aqua","dark_red",
            "dark_purple","gold","gray","dark_gray","blue","green","aqua","red","light_purple","yellow","white");
    private static final List<String> KINDS=List.of("text","translatable","keybind","score","selector","nbt","object");
    private static final List<String> SOURCES=List.of("entity","block","storage");
    private CommandComponentArgument() {}

    private record Validation(String error,boolean partial) {
        static Validation ok() { return new Validation(null,true); }
        static Validation bad(String error) { return new Validation(error,false); }
    }

    static void parse(CommandReader reader,Set<String> entities) {
        int at=reader.at;
        Tag tag=reader.snbt(false);
        String error=error(tag,entities);
        if (error!=null) {
            reader.at=at;
            throw reader.error("argument.component.invalid",error);
        }
    }

    static void style(CommandReader reader) {
        int at=reader.at;
        Tag tag=reader.snbt(false);
        String error;
        if (tag instanceof CompoundTag compound) {
            var fields=compound.children();
            error=color(fields.get("color"),false);
            if (error==null && fields.containsKey("shadow_color")) {
                var shadow=fields.get("shadow_color");
                if (!numeric(shadow)) {
                    if (!(shadow instanceof ListTag list) || list.elements().size()!=4) error="Input is not a list of 4 elements";
                    else for (Tag entry:list.elements()) {
                        if (!numeric(entry)) { error="Not a number: "+show(entry);break; }
                    }
                }
            }
            if (error==null && FLAGS.stream().anyMatch(key -> fields.containsKey(key) && !numeric(fields.get(key))))
                error="Not a number";
            if (error==null && (fields.containsKey("click_event") || fields.containsKey("hover_event")))
                throw new CommandParser.UnsupportedArgument("standalone style event codec");
            if (error==null && fields.containsKey("insertion") && !(fields.get("insertion") instanceof StringTag))
                error="Not a string: insertion";
            if (error==null && fields.containsKey("font") && !(fields.get("font") instanceof StringTag))
                error="Not a string: font";
            if (error==null && fields.get("font") instanceof StringTag name) error=identifier(name.value(),false);
        } else error="Not a map: "+show(tag);
        if (error!=null) {
            reader.at=at;
            throw reader.error("argument.style.invalid",error);
        }
    }

    static void require(Tag input,Set<String> entities) {
        // Codecs whose surrounding errors are not yet ported retain a conservative refusal.
        if (error(input,entities)!=null) throw new CommandParser.UnsupportedArgument("nested text-component diagnostic");
    }

    static String error(Tag tag,Set<String> entities) { return check(tag,entities,0).error; }

    private static Validation check(Tag tag,Set<String> entities,int depth) {
        if (depth>64) throw new CommandParser.UnsupportedArgument("bounded text component");
        if (tag instanceof StringTag) return Validation.ok();
        String special;
        boolean specialPartial=false;
        if (tag instanceof ListTag list) {
            if (list.elements().isEmpty()) special=either("Not a string","List must have contents");
            else {
                var errors=new ArrayList<String>();
                for (Tag entry:list.elements()) {
                    var element=check(unwrap(entry),entities,depth+1);
                    if (element.error!=null) errors.add(element.error);
                }
                if (errors.isEmpty()) return Validation.ok();
                special=String.join("; ",errors.reversed());
                specialPartial=true;
            }
        } else special=either("Not a string","Not a list: "+show(tag));
        Validation full;
        if (tag instanceof CompoundTag compound) {
            var fields=compound.children();
            var contents=contents(compound,entities,depth);
            var errors=new ArrayList<String>();
            if (contents.error!=null) errors.add(contents.error);
            if (fields.containsKey("extra")) {
                String problem=elements(fields.get("extra"),entities,depth,true,false);
                if (problem!=null) errors.add(problem);
            }
            String styling=componentStyle(compound,entities,depth);
            if (styling!=null) errors.add(styling);
            full=errors.isEmpty() ? Validation.ok()
                    : new Validation(String.join("; ",errors.reversed()),contents.partial);
        } else full=Validation.bad("Not a map: "+show(tag));
        if (full.error==null) return full;
        if (specialPartial) return new Validation(special,true);
        if (full.partial) return full;
        return Validation.bad(either(special,full.error));
    }

    private static Validation contents(CompoundTag compound,Set<String> entities,int depth) {
        var fields=compound.children();
        Tag explicit=fields.get("type");
        if (explicit!=null) {
            if (!(explicit instanceof StringTag type)) return Validation.bad("Not a string");
            if (!KINDS.contains(type.value())) return Validation.bad("Unknown element id: "+type.value());
            return kind(type.value(),compound,entities,depth,true);
        }
        for (String kind:KINDS) {
            var result=kind(kind,compound,entities,depth,false);
            if (result.error==null) return result;
        }
        return Validation.bad("No matching codec found");
    }

    private static Validation kind(String name,CompoundTag compound,Set<String> entities,int depth,boolean explicit) {
        var fields=compound.children();
        return switch (name) {
            case "text","keybind" -> requiredString(compound,name);
            case "translatable" -> {
                var translate=requiredString(compound,"translate");
                String with=fields.containsKey("with") ? elements(fields.get("with"),entities,depth,false,true) : null;
                yield addOptional(translate,with);
            }
            case "score" -> {
                Tag inner=fields.get("score");
                if (inner instanceof CompoundTag score) {
                    var subject=requiredString(score,"name");
                    var objective=requiredString(score,"objective");
                    yield new Validation(combine(subject.error,objective.error),subject.partial && objective.partial);
                }
                yield invalidField(compound,"score",inner,"Not a map: ");
            }
            case "selector" -> {
                var subject=compiled(compound,"selector",entities,explicit);
                String separator=fields.containsKey("separator") ? check(fields.get("separator"),entities,depth+1).error : null;
                yield addOptional(subject,separator);
            }
            case "nbt" -> {
                var path=compiled(compound,"nbt",entities,explicit);
                var source=source(compound,entities,explicit);
                String problem=combine(path.error,source.error);
                if (problem==null && yes(fields.get("interpret")) && yes(fields.get("plain")))
                    problem="'interpret' and 'plain' flags can't be both on";
                if (problem==null && fields.containsKey("separator"))
                    check(fields.get("separator"),entities,depth+1); // Loose optional: ordinary errors are ignored.
                yield new Validation(problem,problem==null || path.partial && source.partial);
            }
            case "object" -> {
                var object=object(compound);
                String fallback=fields.containsKey("fallback")
                        ? check(fields.get("fallback"),entities,depth+1).error : null;
                yield addOptional(object,fallback);
            }
            default -> throw new AssertionError(name);
        };
    }

    private static Validation source(CompoundTag root,Set<String> entities,boolean typed) {
        Tag source=root.children().get("source");
        if (source!=null) {
            if (!(source instanceof StringTag name)) return Validation.bad("Not a string");
            if (!SOURCES.contains(name.value())) return Validation.bad("Unknown element id: "+name.value());
            return compiled(root,name.value(),entities,true);
        }
        for (String name:SOURCES) {
            var view=compiled(root,name,entities,false);
            if (view.error==null) return view;
        }
        if (typed) return Validation.bad("No matching codec found");
        return Validation.bad("No matching codec found");
    }

    private static Validation object(CompoundTag root) {
        var fields=root.children();
        Tag object=fields.get("object");
        if (object!=null && !(object instanceof StringTag)) return Validation.bad("Not a string");
        String name=object instanceof StringTag kind ? kind.value() : null;
        if (name!=null && !name.equals("atlas") && !name.equals("player"))
            return Validation.bad("Unknown element id: "+name);
        if (name==null || name.equals("atlas")) {
            var sprite=compiled(root,"sprite",Set.of(),true);
            var atlas=fields.containsKey("atlas") ? compiled(root,"atlas",Set.of(),true) : Validation.ok();
            String problem=combine(atlas.error,sprite.error);
            if (name!=null || problem==null) return new Validation(problem,atlas.partial && sprite.partial);
        }
        if (name!=null || fields.containsKey("player"))
            throw new CommandParser.UnsupportedArgument("component player object profile");
        return Validation.bad("No matching codec found");
    }

    private static Validation compiled(CompoundTag root,String key,Set<String> entities,boolean typed) {
        var shape=requiredString(root,key);
        if (shape.error!=null) return shape;
        String value=((StringTag)root.children().get(key)).value();
        if (key.equals("atlas") || key.equals("sprite") || key.equals("storage")) {
            String err=identifier(value,true);
            return err==null ? Validation.ok() : Validation.bad(err);
        }
        var reader=new CommandReader(value,0);
        try {
            switch (key) {
                case "selector","entity" -> CommandSelectors.parse(reader,entities,true);
                case "nbt" -> CommandNbtPath.parse(reader);
                case "block" -> reader.coordinates(3,true,true,"argument.pos3d.incomplete");
                default -> throw new AssertionError(key);
            }
            if (!reader.more()) return Validation.ok();
        } catch (CommandReader.Syntax failed) {
            if (key.equals("nbt") && failed.key.equals("command.exception"))
                throw new CommandParser.UnsupportedArgument("exceptional component NBT path");
        }
        if (typed) throw new CommandParser.UnsupportedArgument("localized component "+key+" diagnostic");
        return Validation.bad("Unmatched compiled expression");
    }

    private static String elements(Tag input,Set<String> entities,int depth,boolean nonempty,boolean primitives) {
        if (!(input instanceof ListTag list)) return "Not a list: "+show(input);
        if (list.elements().isEmpty() && nonempty) return "List must have contents";
        var errors=new ArrayList<String>();
        for (Tag entry:list.elements()) {
            Tag value=unwrap(entry);
            if (primitives && numeric(value)) continue;
            String issue=check(value,entities,depth+1).error;
            if (issue!=null) errors.add(issue);
        }
        return errors.isEmpty() ? null : String.join("; ",errors.reversed());
    }

    private static String componentStyle(CompoundTag compound,Set<String> entities,int depth) {
        var fields=compound.children();
        var errors=new ArrayList<String>();
        String named=color(fields.get("color"),true);
        if (named!=null) errors.add(named);
        if (fields.containsKey("shadow_color") && !numeric(fields.get("shadow_color")))
            throw new CommandParser.UnsupportedArgument("component shadow color vector");
        for (String key:FLAGS) if (fields.containsKey(key) && !numeric(fields.get(key))) errors.add("Not a number");
        if (fields.containsKey("click_event")) throw new CommandParser.UnsupportedArgument("component click event codec");
        if (fields.containsKey("hover_event")) {
            Tag hover=fields.get("hover_event");
            if (hover instanceof CompoundTag event) {
                Tag action=event.children().get("action");
                if (!(action instanceof StringTag kind) || !kind.value().equals("show_text"))
                    throw new CommandParser.UnsupportedArgument("component hover event codec");
                Tag value=event.children().get("value");
                if (value==null) errors.add(missing(event,"value"));
                else {
                    String problem=check(value,entities,depth+1).error;
                    if (problem!=null) errors.add(problem);
                }
            } else errors.add("Not a map: "+show(hover));
        }
        if (fields.containsKey("insertion") && !(fields.get("insertion") instanceof StringTag)) errors.add("Not a string");
        if (fields.containsKey("font")) {
            Tag font=fields.get("font");
            String problem=font instanceof StringTag name ? identifier(name.value(),true) : "Not a string";
            if (problem!=null) errors.add(problem);
        }
        return errors.isEmpty() ? null : String.join("; ",errors.reversed());
    }

    private static String color(Tag tag,boolean component) {
        if (tag==null) return null;
        if (!(tag instanceof StringTag text)) return component ? "Not a string" : "Not a string: color";
        String value=text.value();
        if (!value.startsWith("#")) return COLORS.contains(value) ? null : "Invalid color name: "+value;
        try {
            int rgb=Integer.parseInt(value,1,value.length(),16);
            return rgb>=0 && rgb<=0xffffff ? null : "Color value out of range: "+value;
        } catch (NumberFormatException malformed) { return "Invalid color value: "+value; }
    }

    private static String identifier(String raw,boolean wrapped) {
        String value=raw.indexOf(':')<0 ? "minecraft:"+raw : raw.startsWith(":") ? "minecraft"+raw : raw;
        String issue=CommandItemValueCodecs.entryError(raw,Set.of(value),"",false);
        if (!wrapped && issue!=null) return issue.substring(("Not a valid resource location: "+raw+" ").length());
        return issue;
    }
    private static boolean numeric(Tag input) { return input!=null && input.type()>=1 && input.type()<=6; }
    private static boolean yes(Tag tag) {
        return switch (tag) {
            case ByteTag n -> n.value()!=0; case ShortTag n -> n.value()!=0; case IntTag n -> n.value()!=0;
            case LongTag n -> n.value()!=0; case FloatTag n -> n.value()!=0; case DoubleTag n -> n.value()!=0;
            case null, default -> false;
        };
    }
    private static Validation requiredString(CompoundTag tag,String key) {
        Tag value=tag.children().get(key);
        if (value instanceof StringTag) return Validation.ok();
        return Validation.bad(value==null ? missing(tag,key) : "Not a string");
    }
    private static Validation invalidField(CompoundTag tag,String key,Tag value,String detail) {
        return Validation.bad(value==null ? missing(tag,key) : detail+show(value));
    }
    private static Validation addOptional(Validation result,String issue) {
        return new Validation(combine(result.error,issue),result.partial);
    }
    private static String combine(String earlier,String later) { return later==null ? earlier : earlier==null ? later : later+"; "+earlier; }
    private static String missing(CompoundTag tag,String key) { return "No key "+key+" in MapLike["+show(tag)+"]"; }
    private static String either(String first,String second) { return "Failed to parse either. First: "+first+"; Second: "+second; }
    private static String show(Tag tag) { return CommandSnbtPrefix.print(tag); }
    private static Tag unwrap(Tag tag) {
        if (tag instanceof CompoundTag compound && compound.children().size()==1 &&
                compound.children().containsKey("")) return compound.children().get("");
        return tag;
    }
}
