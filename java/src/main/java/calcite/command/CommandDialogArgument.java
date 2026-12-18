package calcite.command;

// Port of pinned MIT Calcite registry/codecs.calx dialog definitions.
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import calcite.world.CommandSnbtPrefix;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

/** Detached validation of the inert dialog title/body/button schema; never opens a dialog. */
final class CommandDialogArgument {
    private static final String REGISTRY="minecraft:dialog";
    private static final Set<String> TYPES=Set.of("minecraft:notice","minecraft:server_links","minecraft:dialog_list",
            "minecraft:multi_action","minecraft:confirmation");
    private static final Set<String> BODIES=Set.of("minecraft:item","minecraft:plain_message");
    private static final Set<String> AFTER=Set.of("close","none","wait_for_response");
    private final CommandGrammar grammar;
    private final Function<String,Set<String>> snapshot;
    private CommandDialogArgument(CommandGrammar grammar,Function<String,Set<String>> snapshot) {
        this.grammar=grammar;
        this.snapshot=snapshot;
    }

    static void parse(CommandReader reader,CommandGrammar grammar,Function<String,Set<String>> snapshot) {
        Set<String> names=snapshot.apply(REGISTRY);
        if (names==null) throw new CommandParser.UnsupportedArgument("dialog (verified registry data required)");
        int before=reader.at;
        while (reader.more() && Character.isWhitespace(reader.peek())) reader.at++;
        int start=reader.at;
        String name=null;
        try { name=reader.identifier(); }
        catch (CommandReader.Syntax invalid) { reader.at=start; }
        if (reader.at!=start) {
            if (!names.contains(name)) throw reader.error("argument.resource_or_id.no_such_element",name,REGISTRY);
            return;
        }
        reader.at=before;
        Tag value=reader.snbt(false);
        String error=new CommandDialogArgument(grammar,snapshot).dialog(value);
        if (error!=null) throw reader.error("argument.resource_or_id.failed_to_parse",error);
    }

    private String dialog(Tag value) {
        if (!(value instanceof CompoundTag map)) return "Not a map: "+show(value);
        var type=map.children().get("type");
        if (!(type instanceof StringTag name)) return type==null ? missing(map,"type") : "Not a string";
        String key=qualified(name.value());
        String dispatch=CommandItemValueCodecs.entryError(name.value(),TYPES,"minecraft:dialog_type",false);
        if (dispatch!=null) return dispatch;
        var row=new Row(map).error(common(map));
        return switch (key) {
            case "minecraft:notice" -> row.field("action",this::button).finish();
            case "minecraft:server_links" -> row.field("exit_action",this::button)
                    .field("columns",CommandDialogArgument::positive)
                    .field("button_width",tag -> range(tag,1024)).finish();
            case "minecraft:confirmation" -> row.required("yes",this::button).required("no",this::button).finish();
            case "minecraft:multi_action" -> row.required("actions",tag -> {
                        if (tag instanceof ListTag list && list.elements().isEmpty()) return "List must have contents";
                        return list(tag,this::button);
                    }).field("exit_action",this::button).field("columns",CommandDialogArgument::positive).finish();
            default -> throw new CommandParser.UnsupportedArgument("dialog list holder set");
        };
    }

    private String common(CompoundTag map) {
        var fields=map.children();
        var errors=new Row(map).required("title",this::component).field("external_title",this::component)
                .field("can_close_with_escape",CommandDialogArgument::flag).field("pause",CommandDialogArgument::flag)
                .field("after_action",tag -> tag instanceof StringTag name
                        ? AFTER.contains(name.value()) ? null : "Unknown element name: "+name.value() : "Not a string")
                .field("body",this::body).field("inputs",tag -> {
                    if (tag instanceof ListTag list && list.elements().isEmpty()) return null;
                    throw new CommandParser.UnsupportedArgument("dialog input controls");
                });
        Tag pause=fields.get("pause"), after=fields.get("after_action");
        if ((pause==null || yes(pause)) && after instanceof StringTag name && name.value().equals("none"))
            return combine(errors.finish(),"Dialogs that pause the game must use after_action values that unpause it after user action!");
        return errors.finish();
    }

    private String body(Tag value) {
        return value instanceof ListTag ? list(value,this::oneBody) : oneBody(value);
    }
    private String oneBody(Tag value) {
        if (!(value instanceof CompoundTag map)) return "Not a map: "+show(value);
        var raw=map.children().get("type");
        if (!(raw instanceof StringTag name)) return raw==null ? missing(map,"type") : "Not a string";
        String dispatch=CommandItemValueCodecs.entryError(name.value(),BODIES,"minecraft:dialog_body_type",false);
        if (dispatch!=null) return dispatch;
        if (qualified(name.value()).equals("minecraft:plain_message"))
            return new Row(map).required("contents",this::component).field("width",tag -> range(tag,1024)).finish();
        return new Row(map).required("item",tag -> CommandStackTemplate.error(tag,grammar,snapshot))
                .field("description",this::description)
                .field("show_decorations",CommandDialogArgument::flag).field("show_tooltip",CommandDialogArgument::flag)
                .field("width",tag -> range(tag,256)).field("height",tag -> range(tag,256)).finish();
    }
    private String description(Tag tag) {
        if (tag instanceof StringTag) return null;
        if (!(tag instanceof CompoundTag map)) throw new CommandParser.UnsupportedArgument("dialog description form");
        var row=new Row(map).required("contents",this::component).field("width",value -> range(value,1024));
        if (row.finish()==null || component(tag)==null) return null;
        throw new CommandParser.UnsupportedArgument("dialog description either diagnostic");
    }
    private String button(Tag tag) {
        if (!(tag instanceof CompoundTag map)) return "Not a map: "+show(tag);
        if (map.children().containsKey("action")) throw new CommandParser.UnsupportedArgument("active dialog button codec");
        return new Row(map).required("label",this::component).field("tooltip",this::component)
                .field("width",value -> range(value,1024)).finish();
    }
    private String component(Tag tag) { return CommandComponentArgument.error(tag,grammar.entities); }

    private record Row(CompoundTag value,List<String> errors) {
        Row(CompoundTag value) { this(value,new ArrayList<>()); }
        Row error(String issue) { if (issue!=null) errors.add(issue);return this; }
        Row required(String key,Function<Tag,String> parser) {
            return value.children().containsKey(key) ? field(key,parser) : error(missing(value,key));
        }
        Row field(String key,Function<Tag,String> parser) {
            Tag input=value.children().get(key);
            return input==null ? this : error(parser.apply(input));
        }
        String finish() { return errors.isEmpty() ? null : String.join("; ",errors.reversed()); }
    }
    private static String list(Tag value,Function<Tag,String> parser) {
        if (!(value instanceof ListTag list)) return "Not a list: "+show(value);
        var errors=new ArrayList<String>();
        for (Tag entry:list.elements()) {
            if (entry instanceof CompoundTag map && map.children().size()==1 && map.children().containsKey(""))
                entry=map.children().get("");
            String issue=parser.apply(entry);
            if (issue!=null) errors.add(issue);
        }
        return errors.isEmpty() ? null : String.join("; ",errors.reversed());
    }
    private static String missing(CompoundTag node,String key) { return "No key "+key+" in MapLike["+show(node)+"]"; }
    private static String combine(String first,String second) { return first==null ? second : first+"; "+second; }
    private static String flag(Tag tag) { return number(tag)==null ? "Not a number" : null; }
    private static boolean yes(Tag tag) { var value=number(tag);return value!=null && value.doubleValue()!=0; }
    private static String positive(Tag input) {
        Number n=number(input);
        return n==null ? "Not a number" : n.intValue()>0 ? null : "Value must be positive: "+n.intValue();
    }
    private static String range(Tag input,int max) {
        Number n=number(input);
        if (n==null) return "Not a number";
        int size=n.intValue();
        return size>=1 && size<=max ? null : "Value must be within range [1;"+max+"]: "+size;
    }
    private static Number number(Tag value) {
        return switch (value) {
            case ByteTag n -> n.value(); case ShortTag n -> n.value(); case IntTag n -> n.value();
            case LongTag n -> n.value(); case FloatTag n -> n.value(); case DoubleTag n -> n.value();
            case null, default -> null;
        };
    }
    private static String qualified(String name) { return name.indexOf(':')<0 ? "minecraft:"+name : name.startsWith(":") ? "minecraft"+name : name; }
    private static String show(Tag tag) { return CommandSnbtPrefix.print(tag); }
}
