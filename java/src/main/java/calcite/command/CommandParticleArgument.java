package calcite.command;

// Port of a bounded MIT Calcite particle option codec subset for command parsing.
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import calcite.world.CommandBlockProperties;
import calcite.world.CommandSnbtPrefix;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/** Validates option records for recognized particle families, never emits a particle. */
final class CommandParticleArgument {
    private static final Set<String> BLOCK=Set.of("block","block_marker","falling_dust","dust_pillar","block_crumble");
    private CommandParticleArgument() {}

    static void parse(CommandReader r,CommandGrammar grammar) {
        String id=r.identifier();
        if (!grammar.registries.get("minecraft:particle_type").contains(id))
            throw r.error("particle.notFound",id);
        String kind=id.substring(10);
        CompoundTag options=r.peek()=='{' ? (CompoundTag)r.snbt(true) : new CompoundTag(Map.of());
        var fields=new Fields(options);
        if (BLOCK.contains(kind)) fields.require("block_state",CommandParticleArgument::block);
        else switch (kind) {
            case "vibration" -> {
                fields.require("destination",CommandParticleArgument::destination);
                fields.require("arrival_in_ticks",CommandParticleArgument::numberError);
            }
            case "dust","dust_color_transition" -> {
                for (String name:kind.equals("dust") ? List.of("color") : List.of("from_color","to_color"))
                    fields.require(name,value -> color(value,3));
                fields.require("scale",CommandParticleArgument::scale);
            }
            case "effect","instant_effect" -> {
                fields.optional("color",value -> color(value,3));
                fields.optional("power",CommandParticleArgument::numberError);
            }
            case "entity_effect","tinted_leaves","flash" -> fields.require("color",value -> color(value,4));
            case "trail" -> {
                fields.require("target",value -> vector(value,3,false));
                fields.require("color",value -> color(value,3));
                fields.require("duration",CommandParticleArgument::positive);
            }
            case "shriek" -> fields.require("delay",CommandParticleArgument::numberError);
            case "sculk_charge" -> fields.require("roll",CommandParticleArgument::numberError);
            case "current_down" -> fields.require("radius",value -> {
                Number n=number(value);
                if (n==null) return "Not a number";
                return n.floatValue()<0 ? "Value "+n.floatValue()+" outside of range [0.0:3.4028235E38]":null;
            });
            case "bubble_column_up" -> fields.optional("pop_chance",value -> {
                Number n=number(value);
                if (n==null) return "Not a number";
                float f=n.floatValue();
                return f<0 || f>1 ? "Value "+f+" outside of range [0.0:1.0]" : null;
            });
            case "dragon_breath" -> fields.optional("power",CommandParticleArgument::numberError);
            case "geyser","geyser_plume","geyser_base","geyser_poof" -> {
                fields.require("water_blocks",CommandParticleArgument::positive);
                if (kind.equals("geyser_base") || kind.equals("geyser_poof"))
                    fields.require("burst_impulse_base",CommandParticleArgument::numberError);
            }
            case "item" -> {
                fields.require("item",value -> {
                    if (value instanceof StringTag item && grammar.registries.get("minecraft:item").contains(qualified(item.value())))
                        return null;
                    throw new CommandParser.UnsupportedArgument("particle item template codec");
                });
            }
            default -> {}
        }
        String error=fields.errors();
        if (error!=null) throw new CommandReader.Syntax(-1,"particle.invalidOptions",List.of(new StringTag(error)));
    }

    private static final class Fields {
        final CompoundTag data;
        final List<String> errors=new ArrayList<>();
        Fields(CompoundTag data) { this.data=data; }
        void require(String key,Function<Tag,String> validate) {
            if (!data.children().containsKey(key)) {
                errors.add("No key "+key+" in MapLike["+show(data)+"]");
                return;
            }
            optional(key,validate);
        }
        void optional(String key,Function<Tag,String> validate) {
            Tag value=data.children().get(key);
            if (value==null) return;
            String error=validate.apply(value);
            if (error!=null) errors.add(error);
        }
        String errors() { return errors.isEmpty() ? null : String.join("; ",errors.reversed()); }
    }

    private static String block(Tag value) {
        if (value instanceof StringTag string && CommandBlockProperties.defined(qualified(string.value()))) return null;
        if (value instanceof CompoundTag record && record.children().get("id") instanceof StringTag name &&
                CommandBlockProperties.defined(qualified(name.value()))) return null;

        String first,full;
        if (value instanceof StringTag string) first=unknown(string.value(),"minecraft:block");
        else first="Not a string";
        if (value instanceof CompoundTag map) {
            var rec=new Fields(map);
            rec.require("id",tag -> tag instanceof StringTag name ? unknown(name.value(),"minecraft:block") : "Not a string");
            full=rec.errors();
        } else full="Not a map: "+show(value);
        return "Failed to parse either. First: Failed to parse either. First: "+first+"; Second: "+full+
                "; Second: "+first;
    }

    private static String destination(Tag value) {
        if (!(value instanceof CompoundTag compound)) return "Not a map: "+show(value);
        var fields=new Fields(compound);
        var name=compound.children().get("type");
        if (name==null) return "No key type in MapLike["+show(compound)+"]";
        if (!(name instanceof StringTag kind)) return "Not a string";
        return switch (qualified(kind.value())) {
            case "minecraft:block" -> {
                fields.require("pos",pos -> vector(pos,3,true));
                yield fields.errors();
            }
            case "minecraft:entity" -> {
                fields.require("source_entity",pos -> vector(pos,4,true));
                fields.optional("y_offset",CommandParticleArgument::numberError);
                String error=fields.errors();
                yield error==null ? "Entity position sources are not allowed" : error;
            }
            default -> unknown(kind.value(),"minecraft:position_source_type");
        };
    }

    private static String color(Tag value,int count) {
        if (number(value)!=null) return null;
        String list=vector(value,count,false);
        return list==null ? null : "Failed to parse either. First: Not a number; Second: "+list;
    }

    private static String vector(Tag value,int size,boolean integers) {
        if (integers && value instanceof IntArrayTag ints)
            return ints.value().length==size ? null : "Input is not a list of "+size+" ints";
        if (!(value instanceof ListTag list)) return integers ? "Not a list" : "Not a list: "+show(value);
        for (Tag entry:list.elements()) if (number(unwrap(entry))==null)
            return integers ? "Some elements are not ints: "+show(value) : "Not a number";
        if (list.elements().size()!=size)
            return integers ? "Input is not a list of "+size+" ints" : "Input is not a list of "+size+" elements";
        return null;
    }

    private static String numberError(Tag value) { return number(value)==null ? "Not a number" : null; }
    private static String positive(Tag value) {
        Number n=number(value);
        if (n==null) return "Not a number";
        return n.intValue()<1 ? "Value must be positive: "+n.intValue() : null;
    }
    private static String scale(Tag value) {
        Number n=number(value);
        if (n==null) return "Not a number";
        float scale=n.floatValue();
        return scale>=0.01f && scale<=4.0f ? null : "Value must be within range [0.01;4.0]: "+scale;
    }
    private static Number number(Tag tag) {
        return switch (tag) {
            case ByteTag n -> n.value();
            case ShortTag n -> n.value();
            case IntTag n -> n.value();
            case LongTag n -> n.value();
            case FloatTag n -> n.value();
            case DoubleTag n -> n.value();
            default -> null;
        };
    }

    private static Tag unwrap(Tag tag) {
        if (tag instanceof CompoundTag map && map.children().size()==1 && map.children().containsKey(""))
            return map.children().get("");
        return tag;
    }

    private static String qualified(String name) { return name.indexOf(':')<0 ? "minecraft:"+name : name; }
    private static String show(Tag value) { return CommandSnbtPrefix.print(value); }

    private static String unknown(String raw,String registry) {
        String id=qualified(raw);
        int at=id.indexOf(':');
        String namespace=id.substring(0,at), path=id.substring(at+1);
        if (!namespace.matches("[a-z0-9_.-]*"))
            return "Not a valid resource location: "+raw+" Non [a-z0-9_.-] character in namespace of identifier: "+id;
        if (!path.matches("[a-z0-9/._-]*"))
            return "Not a valid resource location: "+raw+" Non [a-z0-9/._-] character in path of location: "+id;
        return "Unknown registry key in ResourceKey[minecraft:root / "+registry+"]: "+id;
    }
}
