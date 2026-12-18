package calcite.command;

// Limited parse-only projection of MIT Calcite's component grammar.
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import java.util.Set;

/** Recognizes simple text and translation data without executing style events or selectors. */
final class CommandComponentArgument {
    private static final Set<String> FLAGS=Set.of("bold","italic","underlined","strikethrough","obfuscated");
    private static final Set<String> COLORS=Set.of("black","dark_blue","dark_green","dark_aqua","dark_red",
            "dark_purple","gold","gray","dark_gray","blue","green","aqua","red","light_purple","yellow","white");
    private static final Set<String> CONTENT=Set.of("text","translate","keybind","score","selector","nbt");
    private CommandComponentArgument() {}

    static void require(Tag input,Set<String> entities) { require(input,entities,0); }

    private static void require(Tag input,Set<String> entities,int depth) {
        if (depth>64) throw new CommandParser.UnsupportedArgument("bounded text component");
        if (input instanceof StringTag) return;
        if (input instanceof ListTag list) {
            if (list.elements().isEmpty()) throw new CommandParser.UnsupportedArgument("empty component list");
            for (Tag entry:list.elements()) require(unwrap(entry),entities,depth+1);
            return;
        }
        if (!(input instanceof CompoundTag compound)) throw new CommandParser.UnsupportedArgument("component codec");
        var fields=compound.children();
        long contents=fields.keySet().stream().filter(CONTENT::contains).count();
        if (contents!=1) throw new CommandParser.UnsupportedArgument("component content form");
        if (fields.containsKey("nbt")) {
            long sources=Set.of("entity","storage","block").stream().filter(fields::containsKey).count();
            if (sources!=1 || yes(fields.get("plain")) && yes(fields.get("interpret")))
                throw new CommandParser.UnsupportedArgument("component NBT source");
        }
        for (var field:fields.entrySet()) {
            String key=field.getKey();
            Tag value=field.getValue();
            if (key.equals("score") && value instanceof CompoundTag score) {
                if (score.children().get("name") instanceof StringTag && score.children().get("objective") instanceof StringTag) continue;
            } else if ((key.equals("selector") || key.equals("entity") && fields.containsKey("nbt")) &&
                    value instanceof StringTag pattern) {
                subject(pattern.value(),entities);
                continue;
            } else if (key.equals("nbt") && value instanceof StringTag pattern) {
                var path=new CommandReader(pattern.value(),0);
                try {
                    CommandNbtPath.parse(path);
                    if (!path.more()) continue;
                } catch (CommandReader.Syntax ignored) { }
            } else if (fields.containsKey("nbt") && key.equals("storage") && value instanceof StringTag name) {
                var identifier=new CommandReader(name.value(),0);
                try {
                    identifier.identifier();
                    if (!identifier.more()) continue;
                } catch (CommandReader.Syntax ignored) { }
            } else if (fields.containsKey("nbt") && key.equals("block") && value instanceof StringTag name) {
                var place=new CommandReader(name.value(),0);
                try {
                    place.coordinates(3,true,true,"argument.pos3d.incomplete");
                    if (!place.more()) continue;
                } catch (CommandReader.Syntax ignored) { }
            } else if (fields.containsKey("nbt") && (key.equals("interpret") || key.equals("plain"))) {
                if (value instanceof ByteTag) continue;
            } else if ((fields.containsKey("selector") || fields.containsKey("nbt")) && key.equals("separator")) {
                require(value,entities,depth+1);
                continue;
            } else if (key.equals("type") && value instanceof StringTag type) {
                if (type.value().equals("translatable") ? fields.containsKey("translate") : fields.containsKey(type.value())) continue;
            } else if (CONTENT.contains(key) || key.equals("fallback") && fields.containsKey("translate")) {
                if (value instanceof StringTag) continue;
            } else if (FLAGS.contains(key)) {
                if (value instanceof ByteTag) continue;
            } else if (key.equals("color")) {
                if (value instanceof StringTag color &&
                        (COLORS.contains(color.value()) || color.value().matches("#[a-fA-F0-9]{6}"))) continue;
            } else if (key.equals("extra") && value instanceof ListTag siblings) {
                for (Tag child:siblings.elements()) require(unwrap(child),entities,depth+1);
                continue;
            } else if (key.equals("with") && fields.containsKey("translate") && value instanceof ListTag values) {
                for (Tag wrapped:values.elements()) {
                    Tag argument=unwrap(wrapped);
                    if (argument.type()>=1 && argument.type()<=6) continue;
                    require(argument,entities,depth+1);
                }
                continue;
            }
            throw new CommandParser.UnsupportedArgument("component field "+key);
        }
    }

    private static boolean yes(Tag tag) { return tag instanceof ByteTag flag && flag.value()!=0; }

    private static void subject(String pattern,Set<String> entities) {
        var detached=new CommandReader(pattern,0);
        try {
            CommandSelectors.parse(detached,entities,true);
            if (!detached.more()) return;
        } catch (CommandReader.Syntax ignored) { }
        throw new CommandParser.UnsupportedArgument("component selector diagnostic");
    }

    private static Tag unwrap(Tag tag) {
        if (tag instanceof CompoundTag compound && compound.children().size()==1 &&
                compound.children().containsKey("")) return compound.children().get("");
        return tag;
    }
}
