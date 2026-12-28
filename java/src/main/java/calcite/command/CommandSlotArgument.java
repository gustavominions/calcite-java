package calcite.command;

// Port of MIT Calcite world/slots.calx and its validation-context argument readers.
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import java.util.Map;
import java.util.Set;

final class CommandSlotArgument {
    private static final Set<String> SINGLE=Set.of("contents","weapon","weapon.mainhand","weapon.offhand",
            "armor.head","armor.chest","armor.legs","armor.feet","armor.body","saddle","horse.chest","player.cursor");
    private static final Map<String,Integer> RANGES=Map.of("container.",54,"hotbar.",9,"inventory.",27,
            "enderchest.",27,"mob.inventory.",8,"horse.",15,"player.crafting.",4);
    private CommandSlotArgument() {}

    /** SlotRanges' stock names, independently of which target actually holds a slot. */
    static java.util.List<String> sourceNames(){
        var names=new java.util.ArrayList<String>(SINGLE);
        names.add("weapon.*");names.add("armor.*");
        for(var range:RANGES.entrySet()){
            for(int i=0;i<range.getValue();i++)names.add(range.getKey()+i);
            names.add(range.getKey()+"*");
        }
        names.sort(String.CASE_INSENSITIVE_ORDER);
        return java.util.List.copyOf(names);
    }

    /** Native ItemSlotArgument.singleSlotNames, excluding range aliases. */
    static java.util.List<String> singleNames(){
        return sourceNames().stream().filter(name->count(name)==1).toList();
    }

    // Count of requested slots, or zero for an unknown name.
    private static int count(String name) {
        if (SINGLE.contains(name)) return 1;
        if (name.equals("weapon.*")) return 2;
        if (name.equals("armor.*")) return 5;
        for (var range:RANGES.entrySet()) {
            if (!name.startsWith(range.getKey())) continue;
            String suffix=name.substring(range.getKey().length());
            if (suffix.equals("*")) return range.getValue();
            for (int i=0;i<range.getValue();i++) if (Integer.toString(i).equals(suffix)) return 1;
            return 0;
        }
        return 0;
    }

    static void parse(CommandReader r,boolean source) {
        int start=r.at;
        while (r.more() && r.peek()!=' ') r.at++;
        String name=r.text.substring(start,r.at);
        int count=count(name);
        if (source) {
            if (count!=0) return;
            r.at=start;
            reloadableValidation(r,"minecraft:slot_source");
        } else if (count==0) throw r.error("slot.unknown",name);
        else if (count!=1) throw r.error("slot.only_single_allowed",name);
    }

    static void reloadableValidation(CommandReader r,String registry) {
        int start=r.at;
        while (r.more() && Character.isWhitespace(r.peek())) r.at++;
        int first=r.at;
        try {
            r.identifier();
        } catch (CommandReader.Syntax invalid) {
            r.at=first;
        }
        if (r.at==first) {
            r.at=start;
            r.snbt(false);
        }
        // Reloadable registries are deliberately absent in the pinned validation context.
        throw r.error("command.exception","Registry "+registry+" not found");
    }
}
