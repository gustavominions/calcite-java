package calcite.command;

// Port of pinned MIT Calcite worldgen/features.calx, state_providers.calx and template.calx.
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import calcite.world.CommandSnbtPrefix;
import calcite.world.VanillaWorldRegistries;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Detached inline configured-feature validation; never loads or places a world template. */
final class CommandFeatureCodec {
    private static final String FEATURE_TYPES="minecraft:worldgen/feature_type";
    private static final String PROVIDER_TYPES="minecraft:worldgen/block_state_provider_type";
    private static final Set<String> ROTATIONS=Set.of("none","clockwise_90","180","counterclockwise_90");
    private CommandFeatureCodec() {}

    static String error(CompoundTag feature,CommandGrammar grammar) {
        try {
            String kind=dispatch(feature,FEATURE_TYPES,grammar);
            switch (kind) {
                case "minecraft:no_op","minecraft:monster_room" -> { }
                case "minecraft:simple_block" -> {
                    provider(required(feature,"to_place"),grammar);
                    Tag tick=feature.children().get("schedule_tick");
                    if (tick!=null && number(tick)==null) fail("Not a boolean: "+jsonDebug(tick));
                }
                case "minecraft:template" -> template(feature);
                default -> throw new CommandParser.UnsupportedArgument("inline feature codec "+kind);
            }
            return null;
        } catch (Invalid invalid) {
            return invalid.getMessage();
        }
    }

    private static void provider(Tag value,CommandGrammar grammar) {
        if (value instanceof StringTag) throw new CommandParser.UnsupportedArgument("named block state provider codec");
        String full=why(() -> stateFull(value));
        String typed=why(() -> {
            var object=map(value);
            String kind=dispatch(object,PROVIDER_TYPES,grammar);
            switch (kind) {
                case "minecraft:simple" -> state(required(object,"state"));
                default -> throw new CommandParser.UnsupportedArgument("typed block state provider "+kind);
            }
        });
        if (full==null && typed==null) fail("Both alternatives read successfully, can not pick the correct one");
        if (full!=null && typed!=null) fail(typed+"; "+full);
    }

    private static void state(Tag value) {
        String first=why(() -> blockKey(value));
        if (first==null) return;
        String second=why(() -> stateFull(value));
        if (second!=null) fail("Failed to parse either. First: "+first+"; Second: "+second);
    }
    private static void stateFull(Tag value) {
        if (!(value instanceof CompoundTag compound)) throw new Invalid("Not a map: "+show(value));
        // The pinned full codec resolves unknown/unreadable property values to block defaults.
        blockKey(required(compound,"id"));
    }
    private static void blockKey(Tag value) {
        if (!(value instanceof StringTag string)) throw new Invalid("Not a string");
        String id=identifier(string.value());
        try {
            VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag(id));
        } catch (IllegalArgumentException unknown) {
            fail(unknown(id,"minecraft:block"));
        }
    }

    private static void template(CompoundTag root) {
        long total=0;
        for (Tag entry:items(required(root,"templates"))) {
            CompoundTag pair=map(entry);
            Tag rawData=required(pair,"data"), rawWeight=required(pair,"weight");
            CompoundTag data=map(rawData);
            identifier(string(required(data,"id")));
            Tag rotations=data.children().get("rotations");
            if (rotations!=null) {
                for (Tag value:items(rotations)) {
                    String rotation=string(value);
                    if (!ROTATIONS.contains(rotation)) fail("Unknown element name: "+rotation);
                }
            }
            int weight=integer(rawWeight);
            if (weight<0) fail("Value must be non-negative: "+weight);
            // The reference accepts absent templates as empty. No file path is built or read here.
            total+=weight;
        }
        if (total>Integer.MAX_VALUE) fail("Sum of weights must be <= 2147483647");
        if (root.children().containsKey("processors")) throw new CommandParser.UnsupportedArgument("template processors");
    }

    private static String dispatch(CompoundTag value,String type,CommandGrammar grammar) {
        String id=identifier(string(required(value,"type")));
        if (!grammar.registries.get(type).contains(id)) fail(unknown(id,type));
        return id;
    }
    private static String unknown(String id,String registry) {
        return "Unknown registry key in ResourceKey[minecraft:root / "+registry+"]: "+id;
    }
    private static Tag required(CompoundTag compound,String key) {
        Tag value=compound.children().get(key);
        if (value==null) fail("No key "+key+" in MapLike["+show(compound)+"]");
        return value;
    }
    private static CompoundTag map(Tag value) {
        if (!(value instanceof CompoundTag compound)) throw new Invalid("Not a map: "+jsonDebug(value));
        return compound;
    }
    private static List<Tag> items(Tag value) {
        if (value instanceof ListTag list) return list.elements();
        var result=new ArrayList<Tag>();
        if (value instanceof ByteArrayTag array) for (byte entry:array.value()) result.add(new ByteTag(entry));
        else if (value instanceof IntArrayTag array) for (int entry:array.value()) result.add(new IntTag(entry));
        else if (value instanceof LongArrayTag array) for (long entry:array.value()) result.add(new LongTag(entry));
        else fail("Not a list: "+jsonDebug(value));
        return result;
    }
    private static String identifier(String raw) {
        int at=raw.indexOf(':');
        String namespace=at<=0 ? "minecraft" : raw.substring(0,at);
        String path=at<0 ? raw : raw.substring(at+1);
        String qualified=namespace+":"+path;
        if (namespace.equals("..") || !namespace.matches("[a-z0-9_.-]*"))
            fail("Not a valid resource location: "+raw+" Non [a-z0-9_.-] character in namespace of identifier: "+escape(qualified));
        if (!path.matches("[a-z0-9/._-]*"))
            fail("Not a valid resource location: "+raw+" Non [a-z0-9/._-] character in path of location: "+escape(qualified));
        return qualified;
    }
    private static String escape(String string) {
        var output=new StringBuilder();
        for (int i=0;i<string.length();i++) {
            char c=string.charAt(i);
            switch (c) {
                case '\\' -> output.append("\\\\"); case '"' -> output.append("\\\"");
                case '\b' -> output.append("\\b"); case '\n' -> output.append("\\n");
                case '\r' -> output.append("\\r"); case '\t' -> output.append("\\t"); case '\f' -> output.append("\\f");
                default -> {
                    if (c<32 || c>127) output.append(String.format("\\u%04X",(int)c));
                    else output.append(c);
                }
            }
        }
        return output.toString();
    }
    private static String string(Tag value) {
        if (!(value instanceof StringTag string)) throw new Invalid("Not a string: "+jsonDebug(value));
        return string.value();
    }
    private static Number number(Tag tag) {
        return switch (tag) {
            case ByteTag n -> n.value(); case ShortTag n -> n.value(); case IntTag n -> n.value();
            case LongTag n -> n.value(); case FloatTag n -> n.value(); case DoubleTag n -> n.value();
            default -> null;
        };
    }
    private static int integer(Tag value) {
        Number number=number(value);
        if (number==null) throw new Invalid("Not a number: "+jsonDebug(value));
        if (!(number instanceof Double || number instanceof Float)) return number.intValue();
        if (!Double.isFinite(number.doubleValue())) throw new Invalid("Not a number: "+number);
        return BigDecimal.valueOf(number.doubleValue()).intValue();
    }
    private static String jsonDebug(Tag value) {
        Number number=number(value);
        if (number!=null) return "Number("+number+")";
        if (value instanceof StringTag string) return "Str("+string.value()+")";
        if (value instanceof CompoundTag || value instanceof ListTag || value instanceof ByteArrayTag
                || value instanceof IntArrayTag || value instanceof LongArrayTag)
            throw new CommandParser.UnsupportedArgument("structured inline feature type-error display");
        return "Null";
    }
    private static String show(Tag tag) { return CommandSnbtPrefix.print(tag); }
    private static String why(Runnable action) {
        try { action.run();return null; }
        catch (Invalid invalid) { return invalid.getMessage(); }
    }
    private static void fail(String message) { throw new Invalid(message); }
    private static final class Invalid extends IllegalArgumentException {
        private static final long serialVersionUID=1L;
        Invalid(String message) { super(message); }
    }
}
