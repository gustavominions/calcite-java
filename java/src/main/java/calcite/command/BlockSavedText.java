package calcite.command;

// Detached projection of pinned MIT Calcite chat/component.calx, registry/codecs.calx.
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import calcite.world.CommandSnbtPrefix;
import calcite.world.PassiveHoverItem;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Canonical saved component data for supported block entities. No component is resolved or dispatched. */
public final class BlockSavedText {
    public record Projection(Tag tag,String error) {}
    private static final List<String> KINDS=List.of("text","translatable","keybind","score","selector","nbt","object");
    private static final List<String> FLAGS=List.of("bold","italic","underlined","strikethrough","obfuscated");
    private static final Set<String> COLORS=Set.of("black","dark_blue","dark_green","dark_aqua","dark_red",
            "dark_purple","gold","gray","dark_gray","blue","green","aqua","red","light_purple","yellow","white");
    private static final class Grammar { static final CommandGrammar VALUE=CommandGrammar.load(); }
    private enum Format { SAVED, DETACHED_JSON, DETACHED_NBT }
    private BlockSavedText() {}

    public static Projection read(Tag tag) { return read(tag,0,Format.SAVED); }

    /** Opt-in for the detached text rig. Existing saved/live consumers keep their own acceptance gates. */
    public static Projection readDetachedHover(Tag tag,boolean json) {
        return read(tag,0,json?Format.DETACHED_JSON:Format.DETACHED_NBT);
    }

    public static boolean hasRegistry(String registry) { return Grammar.VALUE.registries.containsKey(registry); }

    public static boolean builtInName(String registry,String id) {
        var names=Grammar.VALUE.registries.get(registry);
        return names!=null && names.contains(id);
    }

    private static Projection read(Tag tag,int depth,Format format) {
        if(depth>64) throw new UnsupportedOperationException("saved text nesting budget");
        if(tag instanceof StringTag) return new Projection(tag,null);
        if(tag instanceof ListTag list) {
            var values=new ArrayList<Tag>();
            var errors=new ArrayList<String>();
            for(Tag entry:list.elements()) {
                var field=read(unwrap(entry),depth+1,format);
                if(field.tag!=null) values.add(field.tag);
                if(field.error!=null) errors.add(field.error);
            }
            if (!values.isEmpty()) {
                Tag first=values.removeFirst();
                if(values.isEmpty()) return new Projection(first,join(errors));
                var result=asFields(first);
                if(result.get("extra") instanceof ListTag siblings) {
                    var together=new ArrayList<Tag>();
                    for(Tag item:siblings.elements()) together.add(unwrap(item));
                    together.addAll(values);
                    values=together;
                }
                result.put("extra",list(values));
                return new Projection(new CompoundTag(result),join(errors));
            }
            String reason=join(errors);
            if(reason==null) reason="List must have contents";
            return fail(either(either("Not a string",reason),"Not a map: "+show(tag)));
        }
        if(!(tag instanceof CompoundTag map))
            return fail(either(either("Not a string","Not a list: "+show(tag)),"Not a map: "+show(tag)));
        var fields=map.children();
        Projection contents=contents(map,depth,format);
        var errors=new ArrayList<String>();
        add(errors,contents.error);
        var saved=new HashMap<String,Tag>();
        if(contents.tag instanceof CompoundTag body) saved.putAll(body.children());
        if(fields.containsKey("extra")) {
            var extra=children(fields.get("extra"),depth+1,true,false,format);
            add(errors,extra.error);
            if(extra.tag instanceof ListTag list && !list.elements().isEmpty()) saved.put("extra",list);
        }
        style(fields,saved,errors,depth,format);
        String diagnostic=join(errors);
        if(contents.tag==null)
            return fail(either(either("Not a string","Not a list: "+show(tag)),diagnostic==null?"No matching codec found":diagnostic));
        if(saved.size()==1 && saved.get("text") instanceof StringTag text) return new Projection(text,diagnostic);
        return new Projection(new CompoundTag(saved),diagnostic);
    }

    private static Projection contents(CompoundTag input,int depth,Format format) {
        var f=input.children();
        if(f.containsKey("type")) {
            if(!(f.get("type") instanceof StringTag name)) return fail("Not a string");
            if(!KINDS.contains(name.value())) return fail("Unknown element id: "+name.value());
            return kind(name.value(),input,depth,format);
        }
        for(String name:KINDS) {
            var candidate=kind(name,input,depth,format);
            if(candidate.error==null) return candidate;
        }
        return fail("No matching codec found");
    }
    private static Projection kind(String type,CompoundTag input,int depth,Format format) {
        var f=input.children();
        var values=new HashMap<String,Tag>();
        var errors=new ArrayList<String>();
        switch(type) {
            case "text","keybind" -> {
                if(!(f.get(type) instanceof StringTag text)) return fail(stringError(input,type));
                values.put(type,text);
            }
            case "translatable" -> {
                if(!(f.get("translate") instanceof StringTag text)) return fail(stringError(input,"translate"));
                values.put("translate",text);
                if(f.get("fallback") instanceof StringTag fallback) values.put("fallback",fallback);
                if(f.containsKey("with")) {
                    var with=children(f.get("with"),depth+1,false,true,format);
                    add(errors,with.error);
                    if(with.tag instanceof ListTag list && !list.elements().isEmpty()) values.put("with",list);
                }
            }
            case "score" -> {
                if(!(f.get("score") instanceof CompoundTag score))
                    return fail(f.containsKey("score")?"Not a map: "+show(f.get("score")):missing(input,"score"));
                var v=score.children();
                if(!(v.get("name") instanceof StringTag)) add(errors,stringError(score,"name"));
                if(!(v.get("objective") instanceof StringTag)) add(errors,stringError(score,"objective"));
                if(!errors.isEmpty()) return fail(join(errors));
                values.put("score",new CompoundTag(Map.of("name",v.get("name"),"objective",v.get("objective"))));
            }
            case "selector" -> {
                if (!(f.get("selector") instanceof StringTag pattern)) return fail(stringError(input,"selector"));
                String problem=compiled("selector",pattern.value());
                if(problem!=null) return fail(problem);
                values.put("selector",pattern);
                optional(f,"separator",values,errors,depth+1,false,format);
            }
            case "nbt" -> {
                if(!(f.get("nbt") instanceof StringTag path)) return fail(stringError(input,"nbt"));
                String p=compiled("nbt",path.value());
                var at=nbtSource(input);
                if(p!=null || at.error!=null) {
                    add(errors,p);add(errors,at.error);
                    return fail(join(errors));
                }
                if(bool(f.get("interpret")) && bool(f.get("plain"))) return fail("'interpret' and 'plain' flags can't be both on");
                values.put("nbt",path);
                if(bool(f.get("interpret"))) values.put("interpret",new ByteTag((byte)1));
                if(bool(f.get("plain"))) values.put("plain",new ByteTag((byte)1));
                optional(f,"separator",values,errors,depth+1,true,format);
                values.putAll(((CompoundTag)at.tag).children());
            }
            case "object" -> {
                var object=objectInfo(input);
                if(object.tag==null) return object;
                values.putAll(((CompoundTag)object.tag).children());
                optional(f,"fallback",values,errors,depth+1,false,format);
            }
            default -> throw new AssertionError(type);
        }
        return new Projection(new CompoundTag(values),join(errors));
    }

    private static Projection nbtSource(CompoundTag input) {
        var f=input.children();
        if(f.containsKey("source")) {
            if(!(f.get("source") instanceof StringTag named)) return fail("Not a string");
            if(!Set.of("entity","block","storage").contains(named.value()))
                return fail("Unknown element id: "+named.value());
            return sourceField(input,named.value());
        }
        for(String key:List.of("entity","block","storage")) {
            var source=sourceField(input,key);
            if(source.error==null) return source;
        }
        return fail("No matching codec found");
    }
    private static Projection sourceField(CompoundTag input,String key) {
        if(!(input.children().get(key) instanceof StringTag name)) return fail(stringError(input,key));
        String problem=key.equals("storage")?identifierProblem(name.value()):compiled(key,name.value());
        if(problem!=null) return fail(problem);
        return new Projection(new CompoundTag(Map.of(key,key.equals("storage")?new StringTag(qualified(name.value())):name)),null);
    }

    private static Projection objectInfo(CompoundTag input) {
        var f=input.children();
        Tag given=f.get("object");
        if(given!=null && !(given instanceof StringTag)) return fail("Not a string");
        String named=given instanceof StringTag name?name.value():null;
        if(named!=null&&!Set.of("atlas","player").contains(named)) return fail("Unknown element id: "+named);
        if(named==null || named.equals("atlas")) {
            var errors=new ArrayList<String>();
            String atlas="minecraft:blocks";
            if(f.containsKey("atlas")) {
                if(f.get("atlas") instanceof StringTag id) {
                    atlas=qualified(id.value());add(errors,identifierProblem(id.value()));
                } else add(errors,"Not a string");
            }
            Tag sprite=f.get("sprite");
            if(sprite instanceof StringTag id) add(errors,identifierProblem(id.value()));
            else add(errors,stringError(input,"sprite"));
            if(errors.isEmpty()) {
                var result=new HashMap<String,Tag>();
                if(!atlas.equals("minecraft:blocks")) result.put("atlas",new StringTag(atlas));
                result.put("sprite",new StringTag(qualified(((StringTag)sprite).value())));
                return new Projection(new CompoundTag(result),null);
            }
            if(named!=null) return fail(join(errors));
        }
        if(named!=null||f.containsKey("player")) {
            if(!f.containsKey("player")) return fail(missing(input,"player"));
            var profile=profile(f.get("player"));
            if(profile.tag==null) return profile;
            var object=new HashMap<String,Tag>();
            object.put("player",profile.tag);
            if(f.containsKey("hat") && !numeric(f.get("hat"))) return fail("Not a number");
            if(f.containsKey("hat") && !bool(f.get("hat"))) object.put("hat",new ByteTag((byte)0));
            return new Projection(new CompoundTag(object),profile.error);
        }
        return fail("No matching codec found");
    }

    public static Projection profile(Tag value) {
        if(value instanceof StringTag name) {
            String problem=nameProblem(name.value());
            if(problem!=null) return fail(either("Not a map: "+show(value),problem));
            return new Projection(new CompoundTag(Map.of("name",name)),null);
        }
        if(!(value instanceof CompoundTag map)) return fail(either("Not a map: "+show(value),"Not a string"));
        var f=map.children();
        var result=new HashMap<String,Tag>();
        if(f.containsKey("name")) {
            Tag name=f.get("name");
            String why=name instanceof StringTag t?nameProblem(t.value()):"Not a string";
            if(why!=null && f.size()==1)
                return fail(either(why+"; "+why+"; "+missing(map,"id"),"Not a string"));
            if(why!=null) throw new UnsupportedOperationException("combined saved profile name diagnostics");
            result.put("name",name);
        }
        if(f.containsKey("id")) {
            if(!(f.get("id") instanceof IntArrayTag id) || id.value().length!=4)
                throw new UnsupportedOperationException("saved profile UUID diagnostic");
            result.put("id",id);
        }
        if(f.containsKey("properties")) {
            if(!(f.get("properties") instanceof ListTag list && list.elements().isEmpty())
                    && !(f.get("properties") instanceof CompoundTag entries && entries.children().isEmpty()))
                throw new UnsupportedOperationException("saved profile properties codec");
        }
        for(String skin:List.of("texture","cape","elytra")) {
            if(f.containsKey(skin)) {
                if(!(f.get(skin) instanceof StringTag id) || identifierProblem(id.value())!=null)
                    throw new UnsupportedOperationException("saved profile skin identifier diagnostic");
                result.put(skin,new StringTag(qualified(id.value())));
            }
        }
        if(f.containsKey("model")) {
            if(!(f.get("model") instanceof StringTag kind) || !Set.of("slim","wide").contains(kind.value()))
                throw new UnsupportedOperationException("saved profile skin model diagnostic");
            result.put("model",kind);
        }
        return new Projection(new CompoundTag(result),null);
    }
    public static String nameProblem(String name) {
        if(name.length()>16) return "String \""+name+"\" is too long: "+name.length()+", expected range [0-16]";
        return name.chars().allMatch(c -> c>32 && c<127) ? null : "Player name contained disallowed characters: '"+name+"'";
    }

    private static void style(Map<String,Tag> fields,Map<String,Tag> saved,List<String> problems,int depth,Format format) {
        if(fields.containsKey("color")) {
            Tag raw=fields.get("color");
            if(raw instanceof StringTag name) {
                String v=name.value();
                if(COLORS.contains(v)) saved.put("color",raw);
                else if(v.startsWith("#")) {
                    try {
                        int hex=Integer.parseInt(v,1,v.length(),16);
                        if(hex>=0&&hex<=0xffffff) saved.put("color",new StringTag(String.format("#%06X",hex)));
                        else add(problems,"Color value out of range: "+v);
                    } catch(NumberFormatException wrong) { add(problems,"Invalid color value: "+v); }
                } else add(problems,"Invalid color name: "+v);
            } else add(problems,"Not a string");
        }
        if(fields.containsKey("shadow_color")) saved.put("shadow_color",shadow(fields.get("shadow_color")));
        for(String flag:FLAGS) if(fields.containsKey(flag)) {
            Tag value=fields.get(flag);
            if(numeric(value)) saved.put(flag,new ByteTag((byte)(bool(value)?1:0)));
            else add(problems,"Not a number");
        }
        if(fields.containsKey("click_event")) {
            if(format!=Format.SAVED)throw new UnsupportedOperationException("click actions are outside detached hover");
            var event=click(fields.get("click_event"));
            add(problems,event.error);
            if(event.tag!=null) saved.put("click_event",event.tag);
        }
        if(fields.containsKey("hover_event")) {
            var event=hover(fields.get("hover_event"),depth+1,format);
            add(problems,event.error);
            if(event.tag!=null) saved.put("hover_event",event.tag);
        }
        if(fields.containsKey("insertion")) {
            if(fields.get("insertion") instanceof StringTag text) saved.put("insertion",text);
            else add(problems,"Not a string");
        }
        if(fields.containsKey("font")) {
            if(fields.get("font") instanceof StringTag name) {
                String error=identifierProblem(name.value());
                add(problems,error);
                if(error==null) saved.put("font",new StringTag(qualified(name.value())));
            } else add(problems,"Not a string");
        }
    }

    private static IntTag shadow(Tag tag) {
        if(numeric(tag))return new IntTag(switch(tag){
            case ByteTag n -> n.value();case ShortTag n -> n.value();case IntTag n -> n.value();case LongTag n -> (int)n.value();
            case FloatTag n -> (int)(long)n.value();case DoubleTag n -> (int)(long)n.value();
            default -> throw new AssertionError();
        });
        if(!(tag instanceof ListTag list)||list.elements().size()!=4)
            throw new UnsupportedOperationException("saved shadow color diagnostic");
        int[] channels=new int[4];
        for(int i=0;i<4;i++){
            float value=switch(unwrap(list.elements().get(i))){
                case ByteTag n -> n.value();case ShortTag n -> n.value();case IntTag n -> n.value();case LongTag n -> n.value();
                case FloatTag n -> n.value();case DoubleTag n -> (float)n.value();
                default -> throw new UnsupportedOperationException("saved shadow color channel diagnostic");
            };
            if(!Float.isFinite(value))throw new UnsupportedOperationException("non-finite saved shadow color");
            float scaled=value*255.0f;
            int truncated=(int)scaled;
            channels[i]=(scaled<(double)truncated?truncated-1:truncated)&255;
        }
        return new IntTag((channels[3]<<24)|(channels[0]<<16)|(channels[1]<<8)|channels[2]);
    }
    private static Projection click(Tag tag) {
        if(!(tag instanceof CompoundTag event)) return fail("Not a map: "+show(tag));
        var f=event.children();
        if(!(f.get("action") instanceof StringTag action)) return fail(stringError(event,"action"));
        String member=switch(action.value()) {
            case "run_command","suggest_command" -> "command";
            case "copy_to_clipboard" -> "value";
            default -> throw new UnsupportedOperationException("saved click action kind");
        };
        if(!(f.get(member) instanceof StringTag text)) return fail(stringError(event,member));
        if(member.equals("command") && text.value().chars().anyMatch(c -> c<32 || c==127 || c==167))
            throw new UnsupportedOperationException("saved command text diagnostic");
        // The saved payload is opaque: this code never routes it to an executor, URL or client.
        return new Projection(new CompoundTag(Map.of("action",action,member,text)),null);
    }
    private static Projection hover(Tag tag,int depth,Format format) {
        if(!(tag instanceof CompoundTag event)) return fail("Not a map: "+show(tag));
        var f=event.children();
        if(!(f.get("action") instanceof StringTag action)) return fail(stringError(event,"action"));
        if(action.value().equals("show_text")) {
            if(!f.containsKey("value")) return fail(missing(event,"value"));
            var content=read(unwrap(f.get("value")),depth,format);
            return new Projection(content.tag==null?null:new CompoundTag(Map.of("action",action,"value",content.tag)),content.error);
        }
        if(format!=Format.SAVED&&action.value().equals("show_entity"))return hoverEntity(event,action,depth,format);
        if(!action.value().equals("show_item")) {
            if(format!=Format.SAVED)return fail("Unknown element name: "+action.value());
            throw new UnsupportedOperationException("saved hover action kind");
        }
        if(!(f.get("id") instanceof StringTag id)) return fail(stringError(event,"id"));
        String problem=CommandItemValueCodecs.entryError(id.value(),Grammar.VALUE.registries.get("minecraft:item"),"minecraft:item",false);
        if(problem!=null) return fail(problem);
        String normalized=qualified(id.value());
        if(normalized.equals("minecraft:air")) return fail("Item must not be minecraft:air");
        var result=new HashMap<String,Tag>();
        result.put("action",action);
        result.put("id",new StringTag(normalized));
        int count=1;
        if(f.containsKey("count")) {
            int value=integer(f.get("count"));
            if(value<1 || value>99) {
                if(format!=Format.SAVED)return fail("Value must be within range [1;99]: "+value);
                throw new UnsupportedOperationException("saved hover item count diagnostic");
            }
            count=value;
            if(count!=1) result.put("count",new IntTag(count));
        }
        if(f.containsKey("components")) {
            if(!(f.get("components") instanceof CompoundTag map))throw new UnsupportedOperationException("saved hover item components");
            if(!map.children().isEmpty()){
                if(format==Format.SAVED)throw new UnsupportedOperationException("saved hover item components");
                var patch=PassiveHoverItem.project(normalized,count,map);
                if(!patch.children().isEmpty())result.put("components",patch);
            }
        }
        return new Projection(new CompoundTag(result),null);
    }

    private static Projection hoverEntity(CompoundTag event,StringTag action,int depth,Format format) {
        var fields=event.children();
        if(!(fields.get("id") instanceof StringTag id))return fail(stringError(event,"id"));
        String problem=CommandItemValueCodecs.entryError(id.value(),Grammar.VALUE.entities,"minecraft:entity_type",false);
        if(problem!=null)return fail(problem);
        Tag raw=fields.get("uuid");
        if(raw==null)return fail(format==Format.DETACHED_NBT?"No key uuid in MapLike":missing(event,"uuid"));
        int[] parts;
        if(raw instanceof StringTag text){
            try {
                var uuid=UUID.fromString(text.value());
                long high=uuid.getMostSignificantBits(),low=uuid.getLeastSignificantBits();
                parts=new int[]{(int)(high>>>32),(int)high,(int)(low>>>32),(int)low};
            }catch(IllegalArgumentException malformed){
                String message="Invalid UUID "+text.value();
                if(format==Format.DETACHED_JSON)
                    message=either("Not a json array: "+jsonString(text.value()),message+": "+malformed.getMessage());
                return fail(message);
            }
        }else if(raw instanceof IntArrayTag ints)parts=ints.value();
        else if(raw instanceof ListTag list){
            parts=new int[list.elements().size()];
            for(int i=0;i<parts.length;i++){
                Tag entry=unwrap(list.elements().get(i));
                if(!numeric(entry))return fail("Not a number: "+show(entry));
                parts[i]=integer(entry);
            }
        }else parts=new int[0];
        if(parts.length!=4)return fail("Input is not a list of 4 ints");
        var out=new HashMap<String,Tag>();
        out.put("action",action);
        out.put("id",new StringTag(qualified(id.value())));
        out.put("uuid",new IntArrayTag(parts));
        if(fields.containsKey("name")){
            var name=read(unwrap(fields.get("name")),depth,format);
            if(name.error!=null)return fail(name.error);
            if(name.tag!=null)out.put("name",name.tag);
        }
        return new Projection(new CompoundTag(out),null);
    }

    private static String jsonString(String raw){
        var out=new StringBuilder("\"");
        for(int i=0;i<raw.length();i++)switch(raw.charAt(i)){
            case '"' -> out.append("\\\"");
            case '\\' -> out.append("\\\\");
            case '\n' -> out.append("\\n");
            case '\r' -> out.append("\\r");
            case '\t' -> out.append("\\t");
            case '\b' -> out.append("\\b");
            case '\f' -> out.append("\\f");
            default -> {
                char ch=raw.charAt(i);
                if(ch<32||ch=='\u2028'||ch=='\u2029')out.append(String.format("\\u%04x",(int)ch));
                else out.append(ch);
            }
        }
        return out.append('"').toString();
    }

    private static Projection children(Tag raw,int depth,boolean nonempty,boolean primitives,Format format) {
        if(!(raw instanceof ListTag list)) return fail("Not a list: "+show(raw));
        if(nonempty && list.elements().isEmpty()) return fail("List must have contents");
        var result=new ArrayList<Tag>();
        var errors=new ArrayList<String>();
        for(Tag t:list.elements()) {
            t=unwrap(t);
            if(primitives && numeric(t)) { result.add(t);continue; }
            var p=read(t,depth,format);
            add(errors,primitives && p.tag==null && p.error!=null
                    ? either("This value needs to be parsed as component",p.error) : p.error);
            if(p.tag!=null) result.add(p.tag);
        }
        return new Projection(list(result),join(errors));
    }
    private static void optional(Map<String,Tag> fields,String key,Map<String,Tag> result,List<String> errors,int depth,boolean loose,Format format) {
        if(!fields.containsKey(key)) return;
        var read=read(fields.get(key),depth,format);
        if(loose&&read.error!=null) return;
        add(errors,read.error);
        if(read.tag!=null) result.put(key,read.tag);
    }

    private static String compiled(String key,String pattern) {
        var r=new CommandReader(pattern,0);
        String prefix=key.equals("nbt")?"Invalid NBT path":key.equals("block")?"Invalid coordinates path":"Invalid selector component";
        try {
            parseCompiled(key,r);
            if(!r.more()) return null;
            throw new UnsupportedOperationException("unported saved "+key+" trailing-data diagnostic");
        } catch(CommandReader.Syntax failed) {
            String message=switch(failed.key) {
                case "arguments.nbtpath.node.invalid" -> "Invalid NBT path element";
                default -> throw new UnsupportedOperationException("unported saved "+key+" syntax diagnostic");
            };
            int at=failed.at;
            if(at>=0) message+=" at position "+at+": "+(at>10?"...":"")+pattern.substring(Math.max(0,at-10),at)+"<--[HERE]";
            return prefix+": "+pattern+": "+message;
        }
    }

    private static void parseCompiled(String key,CommandReader reader) {
        switch(key) {
            case "nbt" -> CommandNbtPath.parse(reader);
            case "block" -> reader.coordinates(3,true,true,"argument.pos3d.incomplete");
            default -> CommandSelectors.parse(reader,Grammar.VALUE.entities,true);
        }
    }

    /** Localize parser output without looking up a world or evaluating a component. */
    public static String passiveSyntaxProblem(String kind,String pattern,
            java.util.function.BiFunction<String,List<Tag>,String> localize) {
        if(kind.equals("storage")) return identifierProblem(pattern);
        String prefix=switch(kind) {
            case "nbt" -> "Invalid NBT path";
            case "block" -> "Invalid coordinates path";
            case "selector","entity" -> "Invalid selector component";
            default -> throw new IllegalArgumentException("unknown passive text syntax: "+kind);
        };
        var reader=new CommandReader(pattern,0);
        String message;
        try {
            parseCompiled(kind,reader);
            if(!reader.more()) return null;
            String cursor=pattern.substring(0,reader.at)+"["+pattern.substring(reader.at)+"]";
            message=localize.apply("command.trailing_data",List.of(new StringTag(cursor)));
        } catch(CommandReader.Syntax failure) {
            if(failure.key.equals("command.exception")) throw new UnsupportedOperationException("passive text parser exception");
            message=localize.apply(failure.key,failure.arguments);
            int at=failure.at;
            if(at>=0) message+=" at position "+at+": "+(at>10?"...":"")+pattern.substring(Math.max(0,at-10),at)+"<--[HERE]";
        }
        return prefix+": "+pattern+": "+message;
    }
    private static int integer(Tag tag) {
        return switch(tag) {
            case ByteTag b -> b.value();case ShortTag s -> s.value();case IntTag i -> i.value();case LongTag l -> (int)l.value();
            case FloatTag f -> (int)f.value();case DoubleTag d -> (int)d.value();
            default -> throw new UnsupportedOperationException("saved hover numeric tag diagnostic");
        };
    }
    private static boolean numeric(Tag tag) { return tag!=null && tag.type()>=1 && tag.type()<=6; }
    private static boolean bool(Tag tag) {
        return switch(tag) {
            case ByteTag n -> n.value()!=0;case ShortTag n -> n.value()!=0;case IntTag n -> n.value()!=0;
            case LongTag n -> n.value()!=0;case FloatTag n -> n.value()!=0;case DoubleTag n -> n.value()!=0;
            case null,default -> false;
        };
    }
    public static ListTag list(List<Tag> elements) {
        if(elements.isEmpty()) return new ListTag(0,List.of());
        int type=elements.getFirst().type();
        if(elements.stream().allMatch(tag -> tag.type()==type)) return new ListTag(type,elements);
        return new ListTag(10,elements.stream().map(tag -> tag instanceof CompoundTag?tag:new CompoundTag(Map.of("",tag))).toList());
    }
    public static Tag unwrap(Tag tag) {
        if(tag instanceof CompoundTag map && map.children().size()==1 && map.children().containsKey("")) return map.children().get("");
        return tag;
    }
    private static HashMap<String,Tag> asFields(Tag tag) {
        var result=new HashMap<String,Tag>();
        if(tag instanceof CompoundTag map) result.putAll(map.children());
        else if(tag instanceof StringTag text) result.put("text",text);
        else throw new AssertionError("canonical saved component");
        return result;
    }
    private static String identifierProblem(String raw) {
        if(qualified(raw).startsWith("..:"))
            return "Not a valid resource location: "+raw+" Non [a-z0-9_.-] character in namespace of identifier: "+qualified(raw);
        return CommandItemValueCodecs.entryError(raw,Set.of(qualified(raw)),"",false);
    }
    private static String qualified(String name) {
        return name.indexOf(':')<0?"minecraft:"+name:name.startsWith(":")?"minecraft"+name:name;
    }
    private static Projection fail(String error) { return new Projection(null,error); }
    private static void add(List<String> errors,String error) { if(error!=null) errors.add(error); }
    private static String join(List<String> errors) { return errors.isEmpty()?null:String.join("; ",errors.reversed()); }
    private static String show(Tag tag) { return CommandSnbtPrefix.print(tag); }
    private static String missing(CompoundTag map,String field) { return "No key "+field+" in MapLike["+show(map)+"]"; }
    private static String stringError(CompoundTag map,String field) { return map.children().containsKey(field)?"Not a string":missing(map,field); }
    private static String either(String first,String second) { return "Failed to parse either. First: "+first+"; Second: "+second; }
}
