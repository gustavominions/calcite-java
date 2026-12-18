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
    private static final Set<String> CONTENT=Set.of("text","translate","keybind");
    private CommandComponentArgument() {}

    static void require(Tag input) { require(input,0); }

    private static void require(Tag input,int depth) {
        if (depth>64) throw new CommandParser.UnsupportedArgument("bounded text component");
        if (input instanceof StringTag) return;
        if (input instanceof ListTag list) {
            if (list.elements().isEmpty()) throw new CommandParser.UnsupportedArgument("empty component list");
            for (Tag entry:list.elements()) require(unwrap(entry),depth+1);
            return;
        }
        if (!(input instanceof CompoundTag compound)) throw new CommandParser.UnsupportedArgument("component codec");
        var fields=compound.children();
        long contents=fields.keySet().stream().filter(CONTENT::contains).count();
        if (contents!=1) throw new CommandParser.UnsupportedArgument("component content form");
        for (var field:fields.entrySet()) {
            String key=field.getKey();
            Tag value=field.getValue();
            if (CONTENT.contains(key) || key.equals("fallback") && fields.containsKey("translate")) {
                if (value instanceof StringTag) continue;
            } else if (FLAGS.contains(key)) {
                if (value instanceof ByteTag) continue;
            } else if (key.equals("color")) {
                if (value instanceof StringTag color &&
                        (COLORS.contains(color.value()) || color.value().matches("#[a-fA-F0-9]{6}"))) continue;
            } else if (key.equals("extra") && value instanceof ListTag siblings) {
                for (Tag child:siblings.elements()) require(unwrap(child),depth+1);
                continue;
            } else if (key.equals("with") && fields.containsKey("translate") && value instanceof ListTag values) {
                for (Tag wrapped:values.elements()) {
                    Tag argument=unwrap(wrapped);
                    if (argument.type()>=1 && argument.type()<=6) continue;
                    require(argument,depth+1);
                }
                continue;
            }
            throw new CommandParser.UnsupportedArgument("component field "+key);
        }
    }

    private static Tag unwrap(Tag tag) {
        if (tag instanceof CompoundTag compound && compound.children().size()==1 &&
                compound.children().containsKey("")) return compound.children().get("");
        return tag;
    }
}
