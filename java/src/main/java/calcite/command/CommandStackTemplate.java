package calcite.command;

// Port of pinned MIT Calcite's ItemStackTemplate command-facing codec.
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import calcite.world.CommandSnbtPrefix;
import java.util.ArrayList;
import java.util.Set;
import java.util.function.Function;

final class CommandStackTemplate {
    private CommandStackTemplate() {}

    static String error(Tag value,CommandGrammar grammar,Function<String,Set<String>> snapshot) {
        if (value instanceof StringTag name) {
            String item=item(name,grammar);
            return item==null ? null : either("Not a map: "+show(value),item);
        }
        if (!(value instanceof CompoundTag record))
            return either("Not a map: "+show(value),"Not a string");
        var errors=new ArrayList<String>();
        Tag id=record.children().get("id");
        String item=id==null ? "No key id in MapLike["+show(value)+"]" : item(id,grammar);
        if (item!=null) errors.add(item);
        if (record.children().containsKey("count")) {
            Number n=number(record.children().get("count"));
            if (n==null) errors.add("Not a number");
            else if (n.intValue()<1 || n.intValue()>99) errors.add("Value must be within range [1;99]: "+n.intValue());
        }
        if (record.children().containsKey("components")) {
            var raw=record.children().get("components");
            if (!(raw instanceof CompoundTag fields)) errors.add("Not a map: "+show(raw));
            else if (!fields.children().isEmpty()) {
                for (var entry:fields.children().entrySet()) {
                    String kind=qualify(entry.getKey());
                    if (!grammar.registries.get("minecraft:data_component_type").contains(kind))
                        throw new CommandParser.UnsupportedArgument("nested component key diagnostic");
                    if (!Set.of("minecraft:repairable","minecraft:consumable","minecraft:custom_data",
                            "minecraft:max_stack_size","minecraft:max_damage","minecraft:bundle_contents").contains(kind))
                        throw new CommandParser.UnsupportedArgument("nested stack template components");
                    var reader=new CommandReader("",0);
                    try { CommandItemArgument.validate(reader,kind,entry.getValue(),0,grammar,snapshot); }
                    catch (CommandReader.Syntax invalid) {
                        if (!invalid.key.equals("arguments.item.component.malformed") || invalid.arguments.size()!=2
                                || !(invalid.arguments.get(1) instanceof StringTag message))
                            throw new CommandParser.UnsupportedArgument("nested stack template partial diagnostic");
                        errors.add(message.value()+" missed input: "+show(new CompoundTag(java.util.Map.of(entry.getKey(),entry.getValue()))));
                    }
                }
            }
        }
        if (errors.isEmpty()) return null;
        String problem=String.join("; ",errors.reversed());
        return item==null ? problem : either(problem,"Not a string");
    }

    private static String item(Tag value,CommandGrammar grammar) {
        if (!(value instanceof StringTag name)) return "Not a string";
        String error=CommandItemValueCodecs.entryError(name.value(),grammar.registries.get("minecraft:item"),
                "minecraft:item",false);
        if (error!=null) return error;
        return qualify(name.value()).equals("minecraft:air") ? "Item must not be minecraft:air" : null;
    }
    private static String either(String first,String second) {
        return "Failed to parse either. First: "+first+"; Second: "+second;
    }
    private static String qualify(String id) { return id.indexOf(':')<0 ? "minecraft:"+id : id; }
    private static String show(Tag tag) { return CommandSnbtPrefix.print(tag); }
    private static Number number(Tag value) {
        return switch (value) {
            case ByteTag n -> n.value(); case ShortTag n -> n.value(); case IntTag n -> n.value();
            case LongTag n -> n.value(); case FloatTag n -> n.value(); case DoubleTag n -> n.value();
            default -> null;
        };
    }
}
