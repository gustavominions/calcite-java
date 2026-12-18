package calcite.command;

// Port of pinned MIT Calcite command/block_state.calx and dispatcher read_vague.
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.world.CommandBlockProperties;
import java.util.HashSet;

/** Recognizes block and tag arguments, sharing the production state registry. */
final class CommandBlockArgument {
    private static final String PREFIX="argument.block.property.";
    private CommandBlockArgument() {}

    static void parse(CommandReader reader,boolean tagAllowed) {
        int start=reader.at;
        boolean tag=reader.peek()=='#';
        if (tag && !tagAllowed) throw reader.error("argument.block.tag.disallowed");
        if (tag) reader.at++;
        String id=reader.identifier();
        if (!tag && !CommandBlockProperties.defined(id)) {
            reader.at=start;
            throw reader.error("argument.block.id.invalid",id);
        }
        if (reader.peek()=='[') properties(reader,tag?"minecraft:":id,tag);
        if (reader.peek()=='{') reader.snbt(true);
    }

    private static void properties(CommandReader r,String id,boolean vague) {
        var keys=new HashSet<String>();
        int valueStart=-1;
        r.at++;
        space(r);
        while (r.more() && r.peek()!=']') {
            space(r);
            int keyStart=r.at;
            String key=r.quotedOrWord();
            if (!vague && !CommandBlockProperties.hasProperty(id,key)) {
                r.at=keyStart;
                throw r.error(PREFIX+"unknown",id,key);
            }
            if (!keys.add(key)) {
                r.at=keyStart;
                throw r.error(PREFIX+"duplicate",key,id);
            }
            space(r);
            if (r.peek()!='=') {
                if (vague) r.at=keyStart;
                throw r.error(PREFIX+"novalue",key,id);
            }
            r.at++;
            space(r);
            valueStart=r.at;
            String value=r.quotedOrWord();
            if (!vague && !CommandBlockProperties.accepts(id,key,value)) {
                r.at=valueStart;
                throw r.error(PREFIX+"invalid",id,value,key);
            }
            space(r);
            if (r.more()) {
                valueStart=-1;
                if (r.peek()!=',') {
                    if (r.peek()!=']') throw r.error(PREFIX+"unclosed");
                    break;
                }
                r.at++;
            }
        }
        if (!r.more()) {
            if (vague && valueStart>=0) r.at=valueStart;
            throw r.error(PREFIX+"unclosed");
        }
        r.at++;
    }

    private static void space(CommandReader r) {
        while (r.more() && Character.isWhitespace(r.peek())) r.at++;
    }
}
