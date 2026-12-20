package calcite.oracle;

import calcite.command.BlockSavedText;
import calcite.data.JsonReader;
import calcite.data.JsonReader.NumberToken;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.world.CommandSnbtPrefix;
import calcite.world.BundledJsonTree;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** Detached text v1 subset. Context-dependent components are not resolved against a world. */
final class TextLiteralOracle {
    record Result(Map<String, Object> output, List<byte[]> blobs) {}

    private static final int MAX_DEPTH = 16, MAX_PLAIN = 65_536;
    private static final List<String> CONTENTS = List.of("text", "translate", "keybind", "score", "selector", "nbt", "sprite", "player");
    private static final Set<String> SOURCES = Set.of("entity", "block", "storage");
    private static final Set<String> SCORE_KEYS = Set.of("name", "objective");
    private static final List<String> WIRE_FIELDS = List.of("text", "translate", "keybind", "score", "selector", "nbt",
            "interpret", "plain", "separator", "entity", "block", "storage", "atlas", "sprite", "player", "hat", "fallback", "with",
            "extra", "color", "shadow_color", "bold", "italic", "underlined", "strikethrough", "obfuscated", "click_event", "hover_event", "insertion", "font");
    private static final Set<String> KEYS = Set.of("type", "object", "text", "translate", "keybind", "with", "atlas", "sprite", "player", "hat",
            "score", "selector", "separator", "nbt", "interpret", "plain", "source", "entity", "block", "storage",
            "fallback", "extra", "color", "shadow_color", "bold", "italic", "underlined", "strikethrough", "obfuscated", "click_event", "hover_event", "insertion", "font");
    private static final Set<String> HOVER_FIELDS=Set.of("action","id","uuid","name","value","count","components");
    private static final Set<String> PROFILE_KEYS = Set.of("name", "id");
    private static final Set<String> SIMPLE_FIELDS = Set.of("type","text","translate","fallback","with","keybind");
    private static final Set<String> COMPLEX_KINDS = Set.of("score","selector","nbt","object");
    private static final Set<String> NBT_FIELDS = Set.of("type","nbt","source","entity","block","storage",
            "interpret","plain","separator");
    private static final List<String> STYLE_FLAGS = List.of("obfuscated","strikethrough","underlined","italic","bold");
    private static final Set<String> SIMPLE_STYLE_FIELDS = Set.of("type","text","keybind","color","shadow_color",
            "obfuscated","strikethrough","underlined","italic","bold");

    private TextLiteralOracle() {}

    static Result run(Map<String, Object> input, List<byte[]> blobs) throws IOException {
        return run(input, blobs, null);
    }

    static Result run(Map<String, Object> input, List<byte[]> blobs, Map<String, String> language) throws IOException {
        return run(input,blobs,language,null);
    }

    static Result run(Map<String,Object> input,List<byte[]> blobs,Map<String,String> language,BundledJsonTree reader) throws IOException {
        return run(input,blobs,language,reader,BundledJsonTree.Decoding.VANILLA_UTF16);
    }

    static Result run(Map<String,Object> input,List<byte[]> blobs,Map<String,String> language,BundledJsonTree reader,
            BundledJsonTree.Decoding decoding) throws IOException {
        if (!blobs.isEmpty()) throw new IllegalArgumentException("text takes no blobs");
        if (input.size() != 1) throw outside();
        Tag tag;
        Set<Tag> booleanArguments=Collections.newSetFromMap(new IdentityHashMap<>());
        if (input.get("json") instanceof String json && json.length() <= 16_384) {
            Object value;
            if(reader!=null) {
                var parsed=reader.read(json,decoding);
                if(parsed.syntaxError()!=null)
                    return new Result(Map.of("exception","JsonSyntaxException","error",parsed.syntaxError()),List.of());
                value=parsed.value();
                String error=primitiveProblem(value);
                if(error==null&&language!=null) error=contextSyntaxProblem(value,language);
                if(error==null) error=simpleStyleProblem(value);
                if(error!=null) return new Result(Map.of("error",error),List.of());
                var simple=simpleJsonContents(value);
                if(simple.error()!=null) return new Result(Map.of("error",simple.error()),List.of());
                value=canonicalNbtOptions(simple.value());
            } else {
                try { value=JsonReader.parseComponent(json); }
                catch(IllegalArgumentException syntax) { throw outside(); }
            }
            tag=fromJson(value,0,booleanArguments);
        } else if (input.get("snbt") instanceof String snbt && snbt.length() <= 16_384) {
            var read = CommandSnbtPrefix.read(snbt, 0).orElseThrow(TextLiteralOracle::outside);
            if(read.value()==null) {
                if(language==null||read.translation()==null) throw outside();
                int at=read.end();
                var args=read.argument()==null?List.<Tag>of():List.<Tag>of(new StringTag(read.argument()));
                String error=localized(read.translation(),args,language)+" at position "+at+": "+(at>10?"...":"")
                        +snbt.substring(Math.max(0,at-10),at)+"<--[HERE]";
                return new Result(Map.of("exception","CommandSyntaxException","error",error),List.of());
            }
            if (!snbt.substring(read.end()).chars().allMatch(c -> " \t\r\n".indexOf(c) >= 0))
                throw outside();
            tag = read.value();
            String styleError=simpleSnbtStyleProblem(tag);
            if(styleError!=null) return new Result(Map.of("error",styleError),List.of());
            String argumentError=snbtTranslationProblem(tag);
            if(argumentError!=null) return new Result(Map.of("error",argumentError),List.of());
            if(numeric(tag)||tag instanceof CompoundTag map&&map.children().get("type") instanceof StringTag type
                    && Set.of("type","text").containsAll(map.children().keySet())&&!knownKind(type.value())) {
                var invalid=BlockSavedText.read(tag);
                if(invalid.tag()==null&&invalid.error()!=null) return new Result(Map.of("error",invalid.error()),List.of());
            }
        } else throw outside();

        boolean validOnly = check(tag, 0, language != null);
        var saved = BlockSavedText.readDetachedHover(tag,input.containsKey("json"));
        if (saved.error() != null) {
            if (validOnly && !containsClick(tag)) throw outside();
            return new Result(Map.of("error", saved.error()), List.of());
        }
        StringBuilder plain = new StringBuilder();
        appendPlain(saved.tag(),plain,language,booleanArguments);
        // The rig's UTF-8 output replaces unpaired UTF-16 units with '?'. NBT's
        // modified UTF-8 retains those units, so project only the textual output.
        return new Result(Map.of("json", wireText(Json.stringifyStableComponent(toJson(saved.tag(),booleanArguments))),
                        "plain", wireText(plain.toString())),
                List.of(NbtCodec.writeNetwork(networkOrder(saved.tag()))));
    }

    private static String wireText(String text) {
        return new String(text.getBytes(java.nio.charset.StandardCharsets.UTF_8),java.nio.charset.StandardCharsets.UTF_8);
    }

    private static boolean containsClick(Tag tag) {
        if(tag instanceof CompoundTag c) {
            if(c.children().containsKey("click_event"))return true;
            return c.children().values().stream().anyMatch(TextLiteralOracle::containsClick);
        }
        return tag instanceof ListTag list && list.elements().stream().anyMatch(TextLiteralOracle::containsClick);
    }

    private static UnsupportedOperationException outside() {
        return new UnsupportedOperationException("outside the detached text slice");
    }

    private static String primitiveProblem(Object value) {
        if(value==null||value instanceof Boolean||value instanceof NumberToken) {
            return jsonComponentError(displayJsonPrimitive(value),"Not a json array: "+displayJsonPrimitive(value));
        }
        if(!(value instanceof List<?> list)) return null;
        if(list.isEmpty()) return jsonComponentError("[]","List must have contents");
        if(list.stream().anyMatch(v->v instanceof Map<?,?>||v instanceof List<?>)) return null;
        var rejected=new ArrayList<String>();
        for(int i=list.size()-1;i>=0;i--) {
            String problem=primitiveProblem(list.get(i));
            if(problem!=null) rejected.add(problem);
        }
        if(rejected.isEmpty()) return null;
        String errors=String.join("; ",rejected);
        return rejected.size()==list.size()?jsonComponentError(displayJsonPrimitive(list),errors+"; List must have contents"):errors;
    }

    private static String jsonComponentError(String view,String listError) {
        return jsonComponentError(view,listError,"Not a JSON object: "+view);
    }

    private static String jsonComponentError(String view,String listError,String mapError) {
        String prefix="Failed to parse either. First: ";
        return prefix+prefix+"Not a string: "+view+"; Second: "+listError+"; Second: "+mapError;
    }

    private static String contextSyntaxProblem(Object value,Map<String,String> language) {
        if(!(value instanceof Map<?,?> map)) return null;
        if(map.get("selector") instanceof String selector&&Set.of("type","selector","separator").containsAll(map.keySet()))
            return selectorProblem(map,selector,language);
        if(map.get("nbt") instanceof String path&&NBT_FIELDS.containsAll(map.keySet()))
            return nbtProblem(map,path,language);
        if("score".equals(map.get("type"))&&Set.of("type","score").containsAll(map.keySet()))
            return scoreProblem(map);
        if("object".equals(map.get("type"))&&"player".equals(map.get("object"))&&map.get("player") instanceof String name
                &&Set.of("type","object","player").containsAll(map.keySet())) {
            String problem=BlockSavedText.nameProblem(name);
            if(problem!=null) return jsonMapProblem(map,either("Not a JSON object: "+displayJsonPrimitive(name),problem));
        }
        if("object".equals(map.get("type"))&&map.get("sprite") instanceof String sprite
                &&Set.of("type","sprite").containsAll(map.keySet())) {
            var tag=new CompoundTag(Map.of("type",new StringTag("object"),"sprite",new StringTag(sprite)));
            if(BlockSavedText.read(tag).tag()==null) return jsonMapProblem(map,"No matching codec found");
        }
        if("object".equals(map.get("type"))&&Set.of("type","object","fallback").containsAll(map.keySet())
                &&(map.get("fallback")==null||map.get("fallback") instanceof String)) {
            var kind=map.get("object");
            String problem=switch(kind) {
                case null -> "No matching codec found";
                case String s -> switch(s) {
                    case "atlas" -> missingJsonField(map,"sprite");
                    case "player" -> missingJsonField(map,"player");
                    default -> "Unknown element id: "+s;
                };
                default -> "Not a string: "+displayJsonPrimitive(kind);
            };
            return jsonMapProblem(map,problem);
        }
        return null;
    }

    private static String either(String left,String right) {
        return "Failed to parse either. First: "+left+"; Second: "+right;
    }

    private static String snbtTranslationProblem(Tag tag) {
        if(!(tag instanceof CompoundTag map)||!Set.of("type","translate","with").containsAll(map.children().keySet())
                ||!(map.children().get("translate") instanceof StringTag)||!(map.children().get("with") instanceof ListTag args))
            return null;
        var type=map.children().get("type");
        if(type!=null&&!new StringTag("translatable").equals(type)) return null;
        var errors=new ArrayList<String>();
        for(int i=args.elements().size()-1;i>=0;i--) {
            var argument=BlockSavedText.unwrap(args.elements().get(i));
            if(argument instanceof StringTag||numeric(argument)) continue;
            String problem=null;
            if(argument instanceof CompoundTag compound&&unknownComponentFields(compound.children())
                    &&compound.children().values().stream().allMatch(child->child instanceof StringTag||numeric(child)))
                problem=BlockSavedText.read(argument).error();
            else if(argument instanceof ByteArrayTag||argument instanceof IntArrayTag||argument instanceof LongArrayTag)
                problem=snbtNumericArrayProblem(argument);
            if(problem==null) return null;
            errors.add(either("This value needs to be parsed as component",problem));
        }
        if(errors.isEmpty()) return null;
        if(type!=null) return String.join("; ",errors);
        return either(either("Not a string","Not a list: "+CommandSnbtPrefix.print(tag)),"No matching codec found");
    }

    private static String snbtNumericArrayProblem(Tag array) {
        List<Tag> values=switch(array) {
            case ByteArrayTag b -> {
                var items=new ArrayList<Tag>();
                for(byte value:b.value()) items.add(new ByteTag(value));
                yield items;
            }
            case IntArrayTag i -> Arrays.stream(i.value()).<Tag>mapToObj(IntTag::new).toList();
            case LongArrayTag l -> Arrays.stream(l.value()).<Tag>mapToObj(LongTag::new).toList();
            default -> throw new AssertionError(array);
        };
        if(values.size()>256) return null;
        var errors=new ArrayList<String>();
        for(int i=values.size()-1;i>=0;i--) errors.add(BlockSavedText.read(values.get(i)).error());
        errors.add("List must have contents");
        return either(either("Not a string",String.join("; ",errors)),"Not a map: "+CommandSnbtPrefix.print(array));
    }

    private static String scoreProblem(Map<?,?> map) {
        var score=map.get("score");
        if(score==null) return jsonMapProblem(map,missingJsonField(map,"score"));
        if(!(score instanceof Map<?,?> inner)) return jsonMapProblem(map,"Not a JSON object: "+displayJsonPrimitive(score));
        var errors=new ArrayList<String>();
        var objective=inner.get("objective");
        if(objective==null) errors.add(missingJsonField(inner,"objective"));
        else if(!(objective instanceof String)) errors.add("Not a string: "+displayJsonPrimitive(objective));
        var name=inner.get("name");
        if(name==null) errors.add(missingJsonField(inner,"name"));
        else if(!(name instanceof String)) {
            String typeError="Not a string: "+displayJsonPrimitive(name);
            errors.add("Failed to parse either. First: "+typeError+"; Second: "+typeError);
        }
        return errors.isEmpty()?null:jsonMapProblem(map,String.join("; ",errors));
    }

    private static String selectorProblem(Map<?,?> map,String selector,Map<String,String> language) {
        boolean explicit="selector".equals(map.get("type"));
        if(!explicit&&map.containsKey("type")) return null;
        String problem=passiveSyntaxProblem("selector",selector,language);
        var separator=map.get("separator");
        if(separator instanceof Boolean||separator instanceof NumberToken) {
            var separatorError=primitiveProblem(separator);
            if(explicit&&problem==null) return separatorError;
            if(explicit) problem=separatorError+"; "+problem;
            else problem=separatorError;
        } else if(separator!=null&&problem!=null) {
            return null;
        }
        if(problem==null) return null;
        return jsonMapProblem(map,explicit?problem:"No matching codec found");
    }

    private static String nbtProblem(Map<?,?> map,String path, Map<String,String> language) {
        boolean explicit="nbt".equals(map.get("type"));
        if(!explicit&&map.containsKey("type")) return null;
        String sourceProblem;
        switch(map.get("source")) {
            case null -> {
                var keys=SOURCES.stream().filter(map::containsKey).toList();
                if(keys.size()>1) return null;
                if(keys.isEmpty()||!(map.get(keys.getFirst()) instanceof String reference))
                    sourceProblem="No matching codec found";
                else sourceProblem=passiveSyntaxProblem(keys.getFirst(),reference,language)==null?null:"No matching codec found";
            }
            case String kind -> {
                if(!SOURCES.contains(kind)) sourceProblem="Unknown element id: "+kind;
                else if(map.get(kind) instanceof String reference) sourceProblem=passiveSyntaxProblem(kind,reference,language);
                else if(map.get(kind)==null) sourceProblem=missingJsonField(map,kind);
                else sourceProblem="Not a string: "+displayJsonPrimitive(map.get(kind));
            }
            default -> sourceProblem="Not a string: "+displayJsonPrimitive(map.get("source"));
        }
        String pathProblem=passiveSyntaxProblem("nbt",path,language);
        String problem=sourceProblem==null?pathProblem:pathProblem==null?sourceProblem:sourceProblem+"; "+pathProblem;
        if(problem==null&&Boolean.TRUE.equals(map.get("interpret"))&&Boolean.TRUE.equals(map.get("plain")))
            problem="'interpret' and 'plain' flags can't be both on";
        return problem==null?null:jsonMapProblem(map,explicit?problem:"No matching codec found");
    }

    private static Object canonicalNbtOptions(Object value) {
        if(!(value instanceof Map<?,?> map)||!(map.get("nbt") instanceof String)||!NBT_FIELDS.containsAll(map.keySet())
                ||map.get("type")!=null&&!"nbt".equals(map.get("type"))) return value;
        var copy=new LinkedHashMap<>(map);
        for(String flag:List.of("plain","interpret")) if(!(map.get(flag) instanceof Boolean)) copy.remove(flag);
        var separator=map.get("separator");
        if(separator==null||separator instanceof NumberToken||separator instanceof Boolean) copy.remove("separator");
        if(copy.get("source")==null) copy.remove("source");
        if(copy.get("type")==null) copy.remove("type");
        return copy;
    }

    private static String missingJsonField(Map<?,?> map,String field) {
        return "No key "+field+" in MapLike["+displayJsonPrimitive(map)+"]";
    }

    private static String passiveSyntaxProblem(String kind,String pattern,Map<String,String> language) {
        return BlockSavedText.passiveSyntaxProblem(kind,pattern,(key,args)->localized(key,args,language));
    }

    private static String localized(String key,List<Tag> args,Map<String,String> language) {
        var out=new StringBuilder();
        appendTranslation(language.getOrDefault(key,key),args,out,language,Set.of());
        return out.toString();
    }

    private static String jsonMapProblem(Map<?,?> map,String problem) {
        String view=displayJsonPrimitive(map);
        return jsonComponentError(view,"Not a json array: "+view,problem);
    }

    private static String simpleStyleProblem(Object value) {
        if(!(value instanceof Map<?,?> map)||!SIMPLE_STYLE_FIELDS.containsAll(map.keySet())) return null;
        var errors=new ArrayList<String>();
        for(String flag:STYLE_FLAGS)
            if(map.get(flag)!=null&&!(map.get(flag) instanceof Boolean))
                errors.add("Not a boolean: "+displayJsonPrimitive(map.get(flag)));
        var shadow=map.get("shadow_color");
        if(shadow!=null&&!(shadow instanceof NumberToken||shadow instanceof List<?>)) {
            String display=displayJsonPrimitive(shadow);
            errors.add("Failed to parse either. First: Not a number: "+display+"; Second: Not a json array: "+display);
        }
        var color=map.get("color");
        if(color instanceof String name) {
            var tag=new CompoundTag(Map.of("text",new StringTag(""),"color",new StringTag(name)));
            var diagnostic=BlockSavedText.read(tag).error();
            if(diagnostic!=null) errors.add(diagnostic);
        } else if(color!=null) errors.add("Not a string: "+displayJsonPrimitive(color));
        if(errors.isEmpty()) return null;
        Object type=map.get("type");
        if(type==null) {
            if(map.get("text") instanceof String||map.get("keybind") instanceof String) return String.join("; ",errors);
            errors.add("No matching codec found");
        } else if("text".equals(type)||"keybind".equals(type)) {
            Object contents=map.get(type);
            if(contents instanceof String) return String.join("; ",errors);
            errors.add(contents==null?missingJsonField(map,(String)type):"Not a string: "+displayJsonPrimitive(contents));
        } else return null;
        return jsonMapProblem(map,String.join("; ",errors));
    }

    private static String simpleSnbtStyleProblem(Tag tag) {
        if(!(tag instanceof CompoundTag map)||!SIMPLE_STYLE_FIELDS.containsAll(map.children().keySet())
                ||map.children().containsKey("type")||!(map.children().get("text") instanceof StringTag)) return null;
        var fields=map.children();
        var errors=new ArrayList<String>();
        for(String flag:STYLE_FLAGS) if(fields.containsKey(flag)&&!numeric(fields.get(flag))) errors.add("Not a number");
        if(fields.get("color")!=null&&!(fields.get("color") instanceof StringTag)) errors.add("Not a string");
        return errors.isEmpty()?null:String.join("; ",errors);
    }

    private record SimpleContents(Object value,String error) {}

    private static boolean knownKind(String name) {
        return name.equals("text")||name.equals("keybind")||name.equals("translatable")||COMPLEX_KINDS.contains(name);
    }

    private static SimpleContents simpleJsonContents(Object value) {
        if(!(value instanceof Map<?,?> map)) return new SimpleContents(value,null);
        if(map.get("text") instanceof String&&map.containsKey("extra")
                &&Set.of("type","text","extra").containsAll(map.keySet())
                &&(map.get("type")==null||"text".equals(map.get("type"))))
            return simpleJsonExtra(map);
        if(unknownComponentFields(map)) return new SimpleContents(null,jsonMapProblem(map,"No matching codec found"));
        if(!SIMPLE_FIELDS.containsAll(map.keySet())) return new SimpleContents(value,null);
        Object type=map.get("type");
        if(type!=null) {
            if(!(type instanceof String named))
                return new SimpleContents(null,jsonMapProblem(map,"Not a string: "+displayJsonPrimitive(type)));
            if(COMPLEX_KINDS.contains(named)) return new SimpleContents(value,null);
            if(!knownKind(named)) return new SimpleContents(null,jsonMapProblem(map,"Unknown element id: "+named));
            String field=named.equals("translatable")?"translate":named;
            if(!(map.get(field) instanceof String)) {
                String problem=map.get(field)!=null?"Not a string: "+displayJsonPrimitive(map.get(field))
                        :missingJsonField(map,field);
                return new SimpleContents(null,jsonMapProblem(map,problem));
            }
            if(field.equals("translate")&&map.get("with")!=null) {
                if(!(map.get("with") instanceof List<?> args))
                    return new SimpleContents(null,"Not a json array: "+displayJsonPrimitive(map.get("with")));
                var errors=simpleArgumentErrors(args);
                if(errors!=null&&!errors.isEmpty()) return new SimpleContents(null,String.join("; ",errors));
            }
            return new SimpleContents(simpleBody(map,field),null);
        }
        for(String field:List.of("text","translate","keybind")) {
            if(!(map.get(field) instanceof String)) continue;
            if(field.equals("translate")&&map.get("with")!=null) {
                if(!(map.get("with") instanceof List<?> list)) continue;
                var errors=simpleArgumentErrors(list);
                if(errors==null) return new SimpleContents(value,null);
                if(!errors.isEmpty()) continue;
            }
            return new SimpleContents(simpleBody(map,field),null);
        }
        return new SimpleContents(null,jsonMapProblem(map,"No matching codec found"));
    }

    private static SimpleContents simpleJsonExtra(Map<?,?> map) {
        Object extra=map.get("extra");
        if(extra==null) return new SimpleContents(Map.of("text",map.get("text")),null);
        if(!(extra instanceof List<?> list)) return new SimpleContents(null,"Not a json array: "+displayJsonPrimitive(extra));
        var errors=new ArrayList<String>();
        for(int i=list.size()-1;i>=0;i--) {
            Object item=list.get(i);
            if(item instanceof Map<?,?>||item instanceof List<?>) return new SimpleContents(map,null);
            String error=primitiveProblem(item);
            if(error!=null) errors.add(error);
        }
        if(errors.size()==list.size()) errors.add("List must have contents");
        return errors.isEmpty()?new SimpleContents(map,null):new SimpleContents(null,String.join("; ",errors));
    }

    private static List<String> simpleArgumentErrors(List<?> arguments) {
        var errors=new ArrayList<String>();
        for(int i=arguments.size()-1;i>=0;i--) {
            var argument=arguments.get(i);
            if(argument instanceof String||argument instanceof NumberToken||argument instanceof Boolean) continue;
            String problem=argument instanceof Map<?,?> map&&unknownComponentFields(map)
                    ?jsonMapProblem(map,"No matching codec found")
                    :argument==null||argument instanceof List<?> list&&list.isEmpty()?primitiveProblem(argument):null;
            if(problem==null) return null;
            errors.add("Failed to parse either. First: This value needs to be parsed as component; Second: "+problem);
        }
        return errors;
    }

    private static boolean unknownComponentFields(Map<?,?> map) {
        return map.keySet().stream().noneMatch(key->KEYS.contains(key)||"click_event".equals(key)||"hover_event".equals(key))
                &&map.values().stream().noneMatch(value->value instanceof Map<?,?>||value instanceof List<?>);
    }

    private static Map<String,Object> simpleBody(Map<?,?> raw,String field) {
        var result=new LinkedHashMap<String,Object>();
        result.put(field,raw.get(field));
        if(field.equals("translate")) {
            if(raw.get("fallback") instanceof String fallback) result.put("fallback",fallback);
            if(raw.get("with")!=null) result.put("with",raw.get("with"));
        }
        return result;
    }

    private static String displayJsonPrimitive(Object value) {
        if(value instanceof NumberToken n)return n.text();
        if(value instanceof List<?> list)
            return "["+String.join(",",list.stream().map(TextLiteralOracle::displayJsonPrimitive).toList())+"]";
        if(value instanceof Map<?,?> map) {
            var pairs=new ArrayList<String>();
            map.forEach((key,item)->pairs.add(displayJsonPrimitive(key)+":"+displayJsonPrimitive(item)));
            return "{"+String.join(",",pairs)+"}";
        }
        if(value instanceof String s)return Json.stringifyStableComponent(s);
        return String.valueOf(value);
    }

    private static Tag fromJson(Object value,int depth,Set<Tag> booleanArguments) {
        while(value instanceof List<?> singleton&&singleton.size()==1) value=singleton.getFirst();
        if (depth > MAX_DEPTH) throw outside();
        if (value instanceof String s) return new StringTag(s);
        if (value instanceof Boolean b) return new ByteTag((byte) (b ? 1 : 0));
        if (value instanceof List<?> list)
            return BlockSavedText.list(list.stream().map(item -> fromJson(item,depth+1,booleanArguments)).toList());
        if (value instanceof Map<?, ?> map && KEYS.containsAll(map.keySet())) {
            var fields = new HashMap<String, Tag>();
            map.forEach((key, item) -> fields.put((String) key, switch ((String) key) {
                case "player" -> profileFromJson(item);
                case "score" -> scoreFromJson(item);
                case "extra" -> {
                    if(!(item instanceof List<?> extra)) throw outside();
                    yield BlockSavedText.list(extra.stream().map(child->fromJson(child,depth+2,booleanArguments)).toList());
                }
                case "with" -> {
                    if(!(item instanceof List<?> args))throw outside();
                    yield BlockSavedText.list(args.stream().map(arg->translationArgument(arg,depth+2,booleanArguments)).toList());
                }
                case "shadow_color" -> jsonShadow(item);
                case "hover_event" -> hoverFromJson(item,depth+1,booleanArguments);
                case "click_event" -> clickFromJson(item,depth+1,booleanArguments);
                default -> fromJson(item,depth+1,booleanArguments);
            }));
            return new CompoundTag(fields);
        }
        throw outside();
    }

    private static Tag clickFromJson(Object raw,int depth,Set<Tag> bools) {
        if(!(raw instanceof Map<?,?> map))throw outside();
        var out=new HashMap<String,Tag>();
        map.forEach((key,value)->out.put((String)key,rawJsonTag(value,depth+1,bools)));
        return new CompoundTag(out);
    }

    private static Tag rawJsonTag(Object value,int depth,Set<Tag> bools) {
        if(depth>MAX_DEPTH)throw outside();
        if(value instanceof String s)return new StringTag(s);
        if(value instanceof Boolean b) {
            var tag=new ByteTag((byte)(b?1:0));
            bools.add(tag);
            return tag;
        }
        if(value instanceof NumberToken n)return narrowNumber(n.text());
        if(value instanceof List<?> list)
            return BlockSavedText.list(list.stream().map(v->rawJsonTag(v,depth+1,bools)).toList());
        if(value instanceof Map<?,?> map) {
            var out=new HashMap<String,Tag>();
            map.forEach((k,v)->out.put((String)k,rawJsonTag(v,depth+1,bools)));
            return new CompoundTag(out);
        }
        throw outside();
    }

    private static Tag hoverFromJson(Object raw,int depth,Set<Tag> booleanArguments) {
        if(depth>MAX_DEPTH||!(raw instanceof Map<?,?> map)||!HOVER_FIELDS.containsAll(map.keySet()))throw outside();
        var fields=new HashMap<String,Tag>();
        map.forEach((key,value)->fields.put((String)key,switch((String)key){
            case "name","value" -> fromJson(value,depth+1,booleanArguments);
            case "action","id" -> {
                if(!(value instanceof String text))throw outside();
                yield new StringTag(text);
            }
            case "uuid" -> {
                if(value instanceof String text)yield new StringTag(text);
                if(!(value instanceof List<?> list)||list.stream().anyMatch(x->!(x instanceof NumberToken)))throw outside();
                var ints=new int[list.size()];
                try {
                    for(int i=0;i<ints.length;i++)ints[i]=Integer.parseInt(((NumberToken)list.get(i)).text());
                }catch(NumberFormatException invalid){throw outside();}
                yield new IntArrayTag(ints);
            }
            case "count" -> {
                if(!(value instanceof NumberToken count))throw outside();
                yield narrowNumber(count.text());
            }
            case "components" -> {
                if(!"show_item".equals(map.get("action"))||!(value instanceof Map<?,?> components))throw outside();
                yield heldFromJson(components,depth+1);
            }
            default -> throw outside();
        }));
        return new CompoundTag(fields);
    }

    private static Tag heldFromJson(Object input,int depth){
        if(depth>MAX_DEPTH)throw outside();
        if(input instanceof String value)return new StringTag(value);
        if(input instanceof Boolean flag)return new ByteTag((byte)(flag?1:0));
        if(input instanceof NumberToken number)try{return new IntTag(Integer.parseInt(number.text()));}
        catch(NumberFormatException invalid){throw outside();}
        if(input instanceof List<?> rows)
            return BlockSavedText.list(rows.stream().map(row->heldFromJson(row,depth+1)).toList());
        if(input instanceof Map<?,?> raw){
            var fields=new LinkedHashMap<String,Tag>();
            raw.forEach((key,value)->fields.put((String)key,heldFromJson(value,depth+1)));
            return new CompoundTag(fields);
        }
        throw outside();
    }

    private static Tag translationArgument(Object value,int depth,Set<Tag> booleanArguments) {
        if(value instanceof Boolean flag) {
            // Both 1 and true travel as a byte in NBT, but remain distinct JSON/plain arguments.
            var tag=new ByteTag((byte)(flag?1:0));
            booleanArguments.add(tag);
            return tag;
        }
        if(value instanceof NumberToken number) return narrowNumber(number.text());
        return fromJson(value,depth,booleanArguments);
    }

    private static Tag scoreFromJson(Object value) {
        if (!(value instanceof Map<?, ?> map) || !SCORE_KEYS.equals(map.keySet())
                || !(map.get("name") instanceof String name) || !(map.get("objective") instanceof String objective))
            throw outside();
        return new CompoundTag(Map.of("name", new StringTag(name), "objective", new StringTag(objective)));
    }

    private static Tag jsonShadow(Object value){
        if(value instanceof NumberToken n)return new IntTag(new BigDecimal(n.text()).intValue());
        if(!(value instanceof List<?> list)||list.size()!=4)throw outside();
        var channels=new ArrayList<Tag>(4);
        for(Object channel:list){
            if(!(channel instanceof NumberToken n))throw outside();
            float f=Float.parseFloat(n.text());
            if(!Float.isFinite(f))throw outside();
            channels.add(new FloatTag(f));
        }
        return BlockSavedText.list(channels);
    }

    private static Tag profileFromJson(Object value) {
        if (value instanceof String name) return new StringTag(name);
        if (!(value instanceof Map<?, ?> map) || !Set.of("name","id","properties","texture","cape","elytra","model").containsAll(map.keySet())) throw outside();
        var profile = new HashMap<String, Tag>();
        if (map.containsKey("name")) {
            if (!(map.get("name") instanceof String name)) throw outside();
            profile.put("name", new StringTag(name));
        }
        if (map.containsKey("id")) {
            if (!(map.get("id") instanceof List<?> parts) || parts.size() != 4) throw outside();
            int[] id = new int[4];
            for (int i = 0; i < id.length; i++) {
                if (!(parts.get(i) instanceof NumberToken part))throw outside();
                try{id[i]=Integer.parseInt(part.text());}catch(NumberFormatException bad){throw outside();}
            }
            profile.put("id", new IntArrayTag(id));
        }
        for(String key:List.of("properties","texture","cape","elytra","model"))
            if(map.containsKey(key))profile.put(key,rawJsonTag(map.get(key),1,Set.of()));
        return new CompoundTag(profile);
    }

    // Returns true for trees whose diagnostics are outside this slice.
    private static boolean check(Tag tag, int depth, boolean translates) {
        if (depth > MAX_DEPTH) throw outside();
        if (tag instanceof StringTag text) {
            if (!scalarString(text)) throw outside();
            return false;
        }
        if (tag instanceof ListTag list && !list.elements().isEmpty()) {
            boolean validOnly = false;
            for (Tag child : list.elements()) validOnly |= check(BlockSavedText.unwrap(child), depth + 1, translates);
            return validOnly;
        }
        if (!(tag instanceof CompoundTag component)) throw outside();
        var fields = component.children();
        if (!KEYS.containsAll(fields.keySet())) throw outside();
        String content = null;
        for (String field : CONTENTS) if (fields.containsKey(field)) {
            if (content != null) throw outside();
            content = field;
        }
        if (content == null) throw outside();
        boolean sprite = content.equals("sprite"), player = content.equals("player"),
                translation = content.equals("translate"), nbt = content.equals("nbt"), selector = content.equals("selector");
        if (translation && !translates) throw outside();
        if (nbt && !fields.containsKey("source") && SOURCES.stream().filter(fields::containsKey).count() != 1)
            throw outside();
        boolean object = sprite || player;
        boolean validOnly = object || nbt || selector || content.equals("score");
        String type = object ? "object" : translation ? "translatable" : content;
        for (var entry : fields.entrySet()) {
            Tag value = entry.getValue();
            switch (entry.getKey()) {
                case "type" -> {
                    if (!(value instanceof StringTag kind) || !kind.value().equals(type)) throw outside();
                }
                case "object" -> {
                    if ((!sprite && !player) || !(value instanceof StringTag kind) || !kind.value().equals(sprite ? "atlas" : "player")) throw outside();
                }
                case "text", "translate", "keybind", "sprite", "color", "font", "insertion", "selector", "nbt" -> {
                    if (!scalarString(value)) throw outside();
                }
                case "score" -> {
                    if (!(value instanceof CompoundTag score) || !SCORE_KEYS.equals(score.children().keySet())
                            || !score.children().values().stream().allMatch(TextLiteralOracle::scalarString)) throw outside();
                }
                case "source" -> {
                    if (!nbt || !(value instanceof StringTag source) || !SOURCES.contains(source.value())
                            || !fields.containsKey(source.value())) throw outside();
                }
                case "entity", "block", "storage" -> { if (!nbt || !scalarString(value)) throw outside(); }
                case "interpret", "plain" -> { if (!nbt || value.type() < 1 || value.type() > 6) throw outside(); }
                case "separator" -> {
                    if (!selector && !nbt) throw outside();
                    check(value, depth + 1, translates);
                }
                case "atlas" -> { if (!sprite || !scalarString(value)) throw outside(); }
                case "player" -> checkProfile(value);
                case "click_event" -> { if(!(value instanceof CompoundTag))throw outside(); }
                case "hat" -> { if (!player || !flag(value)) throw outside(); }
                case "fallback" -> {
                    if (translation) {
                        if (!scalarString(value)) throw outside();
                    } else {
                        if (!sprite && !player) throw outside();
                        check(value, depth + 1, translates);
                    }
                }
                case "extra", "with" -> {
                    if ((entry.getKey().equals("with") && !translation) || !(value instanceof ListTag list))
                        throw outside();
                    for (Tag child : list.elements()) {
                        var argument=BlockSavedText.unwrap(child);
                        if(!entry.getKey().equals("with")||!numeric(argument))validOnly|=check(argument,depth+1,translates);
                    }
                }
                case "shadow_color" -> {
                    if(!numeric(value)&&(!(value instanceof ListTag channels)||channels.elements().size()!=4||
                            channels.elements().stream().map(BlockSavedText::unwrap).anyMatch(v->!numeric(v))))throw outside();
                }
                case "hover_event" -> checkHover(value,depth+1,translates);
                default -> { if (!flag(value)) throw outside(); }
            }
        }
        return validOnly;
    }

    private static void checkHover(Tag raw,int depth,boolean translates){
        if(depth>MAX_DEPTH||!(raw instanceof CompoundTag hover)||!HOVER_FIELDS.containsAll(hover.children().keySet()))
            throw outside();
        for(var field:hover.children().entrySet())switch(field.getKey()){
            case "action","id" -> {if(!scalarString(field.getValue()))throw outside();}
            case "name","value" -> check(field.getValue(),depth+1,translates);
            case "uuid" -> {
                if(!scalarString(field.getValue())&&!(field.getValue() instanceof IntArrayTag)
                        &&!(field.getValue() instanceof ListTag list&&list.elements().stream().allMatch(TextLiteralOracle::numeric)))
                    throw outside();
            }
            case "count" -> {if(!numeric(field.getValue()))throw outside();}
            case "components" -> {
                if(!new StringTag("show_item").equals(hover.children().get("action"))
                        ||!(field.getValue() instanceof CompoundTag))throw outside();
            }
            default -> throw outside();
        }
    }

    private static void checkProfile(Tag tag) {
        if (scalarString(tag)) return;
        if (!(tag instanceof CompoundTag profile)) throw outside();
        var fields = profile.children();
        if (fields.isEmpty() || !Set.of("name","id","properties","texture","cape","elytra","model").containsAll(fields.keySet())) throw outside();
        if (fields.containsKey("name") && !scalarString(fields.get("name"))) throw outside();
        if (fields.containsKey("id") && (!(fields.get("id") instanceof IntArrayTag id) || id.value().length != 4))
            throw outside();
    }

    private static boolean flag(Tag value) {
        return value instanceof ByteTag tag && (tag.value() == 0 || tag.value() == 1);
    }

    private static boolean scalarString(Tag tag) {
        return tag instanceof StringTag;
    }

    private static Tag networkOrder(Tag tag) {
        if (tag instanceof ListTag list)
            return new ListTag(list.elementType(), list.elements().stream().map(TextLiteralOracle::networkOrder).toList());
        if (!(tag instanceof CompoundTag component)) return tag;
        var fields = component.children();
        if (fields.containsKey("")) return new CompoundTag(Map.of("", networkOrder(fields.get(""))));
        // the network codec inserts contents, siblings and style in this order into a default hashmap
        var ordered = new HashMap<String, Tag>(16);
        for (String key : WIRE_FIELDS) {
            if (fields.containsKey(key)) ordered.put(key, switch (key) {
                case "player" -> fields.get(key);
                case "score" -> scoreNetworkOrder((CompoundTag) fields.get(key));
                case "hover_event" -> hoverNetworkOrder((CompoundTag)fields.get(key));
                case "click_event" -> clickNetworkOrder((CompoundTag)fields.get(key));
                default -> networkOrder(fields.get(key));
            });
        }
        return new CompoundTag(ordered);
    }

    private static Tag clickNetworkOrder(CompoundTag click) {
        var out=new HashMap<String,Tag>(16);
        var fields=click.children();
        out.put("action",fields.get("action"));
        for(String key:List.of("url","command","dialog","page","value","id","payload"))
            if(fields.containsKey(key))out.put(key,key.equals("dialog")?dialogNetworkOrder(fields.get(key)):fields.get(key));
        return new CompoundTag(out);
    }

    private static Tag dialogNetworkOrder(Tag value) {
        if(!(value instanceof CompoundTag dialog))return value;
        var fields=dialog.children();
        var out=new HashMap<String,Tag>(16);
        for(String key:List.of("title","external_title","can_close_with_escape","pause","after_action","body","inputs","action","type"))
            if(fields.containsKey(key))out.put(key,fields.get(key));
        return new CompoundTag(out);
    }

    private static Tag hoverNetworkOrder(CompoundTag hover){
        var fields=hover.children();
        var out=new HashMap<String,Tag>(16);
        out.put("action",fields.get("action"));
        for(String key:List.of("id","uuid","name","count","value","components"))
            if(fields.containsKey(key))out.put(key,key.equals("name")||key.equals("value")
                    ?networkOrder(fields.get(key)):fields.get(key));
        return new CompoundTag(out);
    }

    private static Tag scoreNetworkOrder(CompoundTag score) {
        var fields = new HashMap<String, Tag>(16);
        fields.put("name", score.children().get("name"));
        fields.put("objective", score.children().get("objective"));
        return new CompoundTag(fields);
    }

    private static Object toJson(Tag tag,Set<Tag> booleanArguments) {
        if (tag instanceof StringTag text) return text.value();
        if (tag instanceof ByteTag flag) return flag.value() != 0;
        if (tag instanceof IntArrayTag id) return Arrays.stream(id.value()).boxed().toList();
        if (tag instanceof ListTag list) return list.elements().stream().map(BlockSavedText::unwrap).map(child->toJson(child,booleanArguments)).toList();
        var sorted = new TreeMap<String, Object>();
        ((CompoundTag) tag).children().forEach((key, child) -> sorted.put(key,switch(key){
            case "shadow_color" -> ((IntTag)child).value();
            case "hover_event" -> hoverToJson((CompoundTag)child,booleanArguments);
            case "click_event" -> clickToJson((CompoundTag)child,booleanArguments);
            case "with" -> ((ListTag)child).elements().stream().map(BlockSavedText::unwrap)
                    .map(argument->booleanArguments.contains(argument)?((ByteTag)argument).value()!=0
                            :numeric(argument)?new NumberToken(numberText(argument)):toJson(argument,booleanArguments)).toList();
            default -> toJson(child,booleanArguments);
        }));
        return sorted;
    }

    private static Object clickToJson(CompoundTag click,Set<Tag> bools) {
        var out=new TreeMap<String,Object>();
        click.children().forEach((key,value)->out.put(key,rawTagJson(value,bools,key.equals("dialog"))));
        return out;
    }

    private static Object rawTagJson(Tag value,Set<Tag> bools,boolean dialog) {
        if(value instanceof StringTag text)return text.value();
        if(value instanceof ByteTag n)return dialog && (n.value()==0||n.value()==1)
                ? n.value()!=0 : new NumberToken(Byte.toString(n.value()));
        if(numeric(value))return new NumberToken(numberText(value));
        if(value instanceof ListTag list)
            return list.elements().stream().map(BlockSavedText::unwrap).map(v->rawTagJson(v,bools,dialog)).toList();
        if(value instanceof ByteArrayTag array) {
            var out=new ArrayList<Number>();
            for(byte n:array.value())out.add((int)n);
            return out;
        }
        if(value instanceof IntArrayTag array)return Arrays.stream(array.value()).boxed().toList();
        if(value instanceof LongArrayTag array)return Arrays.stream(array.value()).boxed().toList();
        if(value instanceof CompoundTag body) {
            var out=new TreeMap<String,Object>();
            body.children().forEach((key,v)->out.put(key,rawTagJson(v,bools,dialog)));
            return out;
        }
        throw outside();
    }

    private static Object hoverToJson(CompoundTag hover,Set<Tag> bools){
        var sorted=new TreeMap<String,Object>();
        hover.children().forEach((key,value)->sorted.put(key,switch(key){
            case "components" -> heldToJson(value);
            case "count" -> ((IntTag)value).value();
            default -> toJson(value,bools);
        }));
        return sorted;
    }

    private static Object heldToJson(Tag value){
        if(value instanceof IntTag number)return number.value();
        if(value instanceof ByteTag flag)return flag.value()!=0;
        if(value instanceof StringTag text)return text.value();
        if(value instanceof ListTag rows)return rows.elements().stream().map(TextLiteralOracle::heldToJson).toList();
        if(value instanceof CompoundTag body){
            var sorted=new TreeMap<String,Object>();
            body.children().forEach((key,tag)->sorted.put(key,heldToJson(tag)));
            return sorted;
        }
        throw outside();
    }

    private static void appendPlain(Tag tag,StringBuilder out,Map<String,String> language,Set<Tag> booleanArguments) {
        if (tag instanceof StringTag text) append(out, text.value());
        else {
            var fields = ((CompoundTag) tag).children();
            if (fields.get("text") instanceof StringTag literal) append(out, literal.value());
            else if (fields.get("keybind") instanceof StringTag keybind) append(out, keybind.value());
            else if (fields.get("selector") instanceof StringTag selector) append(out, selector.value());
            else if (fields.get("translate") instanceof StringTag key) {
                String fallback = fields.get("fallback") instanceof StringTag f ? f.value() : key.value();
                String format = language.getOrDefault(key.value(), fallback);
                List<Tag> args = fields.get("with") instanceof ListTag with ? with.elements() : List.of();
                appendTranslation(format,args,out,language,booleanArguments);
            } else if (fields.containsKey("fallback")) appendPlain(fields.get("fallback"),out,language,booleanArguments);
            else if (fields.get("sprite") instanceof StringTag sprite) {
                String atlas = fields.get("atlas") instanceof StringTag a ? "@" + shortName(a.value()) : "";
                append(out, "[" + shortName(sprite.value()) + atlas + "]");
            } else if (fields.get("player") instanceof CompoundTag profile) {
                if (profile.children().get("name") instanceof StringTag name) append(out, "[" + name.value() + " head]");
                else append(out, "[unknown player head]");
            }
            // Scores and NBT contribute no plain text before command-time resolution.
            if (fields.get("extra") instanceof ListTag extra)
                for (Tag child : extra.elements()) appendPlain(BlockSavedText.unwrap(child),out,language,booleanArguments);
        }
    }

    private record Placeholder(int start, int end, int argument) {}

    private static void appendTranslation(String format,List<Tag> args,StringBuilder out,
                                          Map<String,String> language,Set<Tag> booleanArguments) {
        // Validate the complete template before rendering: one invalid token leaves the format intact.
        var placeholders = new ArrayList<Placeholder>();
        int next = 0;
        for (int start = format.indexOf('%'); start >= 0;) {
            int kind = start + 1;
            long position = 0;
            while (kind < format.length() && digit(format.charAt(kind))) {
                position = position * 10 + format.charAt(kind) - '0';
                if (position > Integer.MAX_VALUE) { append(out, format); return; }
                kind++;
            }
            boolean positional = kind > start + 1 && kind < format.length() && format.charAt(kind) == '$';
            kind = positional ? kind + 1 : start + 1;
            if (kind == format.length()) { append(out, format); return; }
            char letter = format.charAt(kind);
            int argument = -1;
            if (letter != '%' || positional) {
                argument = positional ? (int) position - 1 : next++;
                if (letter != 's' || argument < 0 || argument >= args.size()) { append(out, format); return; }
            }
            placeholders.add(new Placeholder(start, kind + 1, argument));
            start = format.indexOf('%', kind + 1);
        }
        int copied = 0;
        var rendered = new String[args.size()];
        for (Placeholder part : placeholders) {
            append(out, format.substring(copied, part.start));
            if (part.argument < 0) append(out, "%");
            else {
                if (rendered[part.argument] == null) {
                    var argument = new StringBuilder();
                    var value=BlockSavedText.unwrap(args.get(part.argument));
                    if(booleanArguments.contains(value)) append(argument,Boolean.toString(((ByteTag)value).value()!=0));
                    else if(numeric(value)) append(argument,numberText(value));
                    else appendPlain(value,argument,language,booleanArguments);
                    rendered[part.argument] = argument.toString();
                }
                append(out, rendered[part.argument]);
            }
            copied = part.end;
        }
        append(out, format.substring(copied));
    }

    private static boolean digit(char c) { return c >= '0' && c <= '9'; }

    private static Tag narrowNumber(String token) {
        if(token.length()>256)throw outside();
        var decimal=new BigDecimal(token);
        try{
            long n=decimal.longValueExact();
            if(n==(byte)n)return new ByteTag((byte)n);
            if(n==(short)n)return new ShortTag((short)n);
            if(n==(int)n)return new IntTag((int)n);
            return new LongTag(n);
        }catch(ArithmeticException fractional){
            double n=decimal.doubleValue();
            if(!Double.isFinite(n))throw outside();
            float f=(float)n;
            return (double)f==n?new FloatTag(f):new DoubleTag(n);
        }
    }

    private static boolean numeric(Tag tag){
        return tag.type()>=1&&tag.type()<=6&&(!(tag instanceof FloatTag f)||Float.isFinite(f.value()))&&
                (!(tag instanceof DoubleTag d)||Double.isFinite(d.value()));
    }

    private static String numberText(Tag tag){
        return switch(tag){
            case ByteTag n -> Byte.toString(n.value());case ShortTag n -> Short.toString(n.value());
            case IntTag n -> Integer.toString(n.value());case LongTag n -> Long.toString(n.value());
            case FloatTag n -> Float.toString(n.value());case DoubleTag n -> Double.toString(n.value());
            default -> throw outside();
        };
    }

    private static void append(StringBuilder out, String part) {
        if (part.length() > MAX_PLAIN - out.length()) throw outside();
        out.append(part);
    }

    private static String shortName(String name) {
        return name.startsWith("minecraft:") ? name.substring("minecraft:".length()) : name;
    }
}
