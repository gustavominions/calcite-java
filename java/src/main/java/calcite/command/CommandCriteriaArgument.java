package calcite.command;

// Port of MIT Calcite world/stats.calx and the ObjectiveCriteria argument syntax.
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.world.CommandBlockProperties;
import java.util.Map;
import java.util.Set;

final class CommandCriteriaArgument {
    private static final Set<String> CUSTOM=Set.of("dummy","trigger","deathCount","playerKillCount",
            "totalKillCount","health","food","air","armor","xp","level");
    private static final Map<String,String> TYPES=Map.of("minecraft:mined","minecraft:block",
            "minecraft:crafted","minecraft:item","minecraft:used","minecraft:item","minecraft:broken","minecraft:item",
            "minecraft:picked_up","minecraft:item","minecraft:dropped","minecraft:item",
            "minecraft:killed","minecraft:entity_type","minecraft:killed_by","minecraft:entity_type",
            "minecraft:custom","minecraft:custom_stat");
    private CommandCriteriaArgument() {}

    static void parse(CommandReader r,CommandGrammar grammar,Set<String> colors) {
        int start=r.at;
        while (r.more() && r.peek()!=' ') r.at++;
        String name=r.text.substring(start,r.at);
        if (CUSTOM.contains(name) || name.startsWith("teamkill.") && colors.contains(name.substring(9)) ||
                name.startsWith("killedByTeam.") && colors.contains(name.substring(13))) return;
        int cut=name.indexOf(':');
        if (cut>=0) {
            String registry=TYPES.get(byDot(r,name.substring(0,cut)));
            if (registry!=null) {
                String value=byDot(r,name.substring(cut+1));
                if (registry.equals("minecraft:block") ? CommandBlockProperties.defined(value) :
                        grammar.registries.getOrDefault(registry,Set.of()).contains(value)) return;
            }
        }
        r.at=start;
        throw r.error("argument.criteria.invalid",name);
    }

    private static String byDot(CommandReader r,String given) {
        int dot=given.indexOf('.');
        String namespace=dot<=0?"minecraft":given.substring(0,dot), path=given.substring(dot+1);
        String combined=namespace+":"+path;
        if (!namespace.matches("[a-z0-9_.-]*"))
            throw r.error("command.exception","Non [a-z0-9_.-] character in namespace of identifier: "+escaped(combined));
        if (!path.matches("[a-z0-9/._-]*"))
            throw r.error("command.exception","Non [a-z0-9/._-] character in path of location: "+escaped(combined));
        return combined;
    }

    private static String escaped(String text) {
        var out=new StringBuilder();
        for (int i=0;i<text.length();i++) {
            char c=text.charAt(i);
            if (c=='\\' || c=='"') out.append('\\').append(c);
            else if (c<32 || c>126) out.append(String.format(java.util.Locale.ROOT,"\\u%04X",(int)c));
            else out.append(c);
        }
        return out.toString();
    }
}
