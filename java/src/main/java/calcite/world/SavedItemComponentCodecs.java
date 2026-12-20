package calcite.world;

import calcite.command.BlockSavedText;
import calcite.wire.ScalarItemStacks;
import calcite.wire.StockDispenseName;
import calcite.wire.StockItemOrnaments;
import calcite.wire.StockItemTuning;
import calcite.wire.NbtCodec.*;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

import static calcite.world.BlockSavedItems.*;
import static calcite.world.BlockEntitySaveOracle.*;

/** Saved component codecs used by item stacks in block entities and nested containers. */
final class SavedItemComponentCodecs {
    private interface Codec { Decoded read(Tag tag); }
    private record Field(String key,Codec codec,boolean required,Tag fallback) {}
    private static final CompoundTag EMPTY=new CompoundTag(Map.of());
    private static final ListTag NO_LIST=new ListTag(0,List.of());
    private static final Codec INT=t->integer(t,Integer.MIN_VALUE,Integer.MAX_VALUE,""),
            NONNEG=t->integer(t,0,Integer.MAX_VALUE,"Value must be non-negative: "),
            POS=t->integer(t,1,Integer.MAX_VALUE,"Value must be positive: "),
            FLOAT=t->{Number n=number(t);return n==null?bad("Not a number"):ok(new FloatTag(n.floatValue()));},
            DOUBLE=t->{Number n=number(t);return n==null?bad("Not a number"):ok(new DoubleTag(n.doubleValue()));},
            LONG=t->{Number n=number(t);return n==null?bad("Not a number"):ok(new LongTag(n.longValue()));},
            BOOL=t->{Number n=number(t);return n==null?bad("Not a number"):ok(new ByteTag((byte)(n.doubleValue()==0?0:1)));},
            STRING=t->t instanceof StringTag?ok(t):bad("Not a string"),
            ID=SavedItemComponentCodecs::id,
            TEXT=t->{var p=BlockSavedText.read(t);return new Decoded(p.tag(),p.error());};
    private final Function<String,Set<String>> authenticatedNames;
    private SavedItemComponentCodecs(Function<String,Set<String>> authenticatedNames) {
        this.authenticatedNames=authenticatedNames;
    }

    private static Field req(String key,Codec c){return new Field(key,c,true,null);}
    private static Field opt(String key,Codec c){return new Field(key,c,false,null);}
    private static Field def(String key,Codec c,Tag fallback){return new Field(key,c,false,fallback);}
    private Codec names(String... names) {
        Set<String> allowed=Set.of(names);
        return t->t instanceof StringTag s?(allowed.contains(s.value())?ok(t):bad("Unknown element name: "+s.value())):bad("Not a string");
    }
    private Codec registry(String name) {
        return t->{
            Decoded parsed=id(t);
            if(!(parsed.value() instanceof StringTag s))return parsed;
            String registry="minecraft:"+name;
            Set<String> names=BlockSavedText.hasRegistry(registry) ? null : authenticatedNames.apply(registry);
            if(!BlockSavedText.hasRegistry(registry) && names==null)
                throw new UnsupportedOperationException("saved item component requires registry "+registry);
            boolean known=names==null ? BlockSavedText.builtInName(registry,s.value()) : names.contains(s.value());
            return known ? parsed : bad("Failed to get element "+s.value()+" from registry "+registry);
        };
    }
    private static Decoded id(Tag t) {
        if(!(t instanceof StringTag s))return bad("Not a string");
        var parsed=parseId(s.value());
        return parsed.error()==null?ok(new StringTag(parsed.id())):bad(identifierError(s.value(),parsed));
    }
    private Codec rangeFloat(float min,float max,boolean positive) {
        return t->{
            Number n=number(t);if(n==null)return bad("Not a number");
            float f=n.floatValue();
            if(!Float.isFinite(f)||f<min||f>max||positive&&f==0)
                return bad("Value "+f+" outside of range ["+min+":"+max+"]");
            return ok(new FloatTag(f));
        };
    }
    private Codec list(Codec child) {
        return t->{
            var entries=elements(t);if(entries==null)return bad("Not a list: "+print(t));
            var values=new ArrayList<Tag>();var errors=new ArrayList<String>();
            for(Tag entry:entries) {
                var result=child.read(entry);
                if(result.value()!=null)values.add(result.value());
                if(result.error()!=null)errors.add(result.error());
            }
            int type=values.isEmpty()?0:values.getFirst().type();
            for(Tag value:values)if(value.type()!=type)return bad("Inconsistent list element types");
            return new Decoded(new ListTag(type,values),join(errors));
        };
    }
    private Codec record(Field... fields) {
        return t->{
            if(!(t instanceof CompoundTag map))return bad(notMap(t));
            var out=new LinkedHashMap<String,Tag>();var errors=new ArrayList<String>();
            for(Field field:fields) {
                Tag raw=map.children().get(field.key);
                if(raw==null) {
                    if(field.required)errors.add(missing(map,field.key));
                    continue;
                }
                Decoded value=field.codec.read(raw);
                if(value.error()!=null)errors.add(value.error());
                if(value.value()!=null&&!value.value().equals(field.fallback))out.put(field.key,value.value());
            }
            return new Decoded(new CompoundTag(out),join(errors));
        };
    }
    private Codec stack(int depth){return t->template(t,depth+1,authenticatedNames);}
    private Codec holders(String registry) {
        Codec one=registry(registry);
        return t->{
            if(t instanceof StringTag s&&s.value().startsWith("#")) {
                var id=parseId(s.value().substring(1));
                return id.error()==null?ok(new StringTag("#"+id.id())):bad(identifierError(s.value(),id));
            }
            if(t instanceof ListTag) {
                var result=list(one).read(t);
                if(result.value() instanceof ListTag l&&l.elements().size()==1)return new Decoded(l.elements().getFirst(),result.error());
                return result;
            }
            return one.read(t);
        };
    }
    private static Decoded alternative(Decoded first,Decoded second) {
        if(second.error()==null)return second;
        if(first.value()!=null)return first;
        if(second.value()!=null)return second;
        return bad(either(first.error(),second.error()));
    }
    private static Decoded compact(List<Tag> values,String error,int elementType) {
        return new Decoded(values.size()==1?values.getFirst():new ListTag(values.isEmpty()?0:elementType,values),error);
    }
    private Codec adventureBlocks() {
        Codec block=registry("block");
        return raw->{
            var values=elements(raw);
            if(values!=null) {
                var items=new ArrayList<Tag>();
                var errors=new ArrayList<String>();
                for(Tag value:values) {
                    var read=block.read(BlockSavedText.unwrap(value));
                    if(read.value()!=null)items.add(read.value());
                    if(read.error()!=null)errors.add(read.error());
                }
                return compact(items,join(errors),8);
            }
            Decoded tag=bad("Not a string");
            if(raw instanceof StringTag text) {
                if(text.value().startsWith("#")) {
                    var bare=text.value().substring(1);
                    var id=parseId(bare);
                    if(id.error()!=null)tag=bad(identifierError(bare,id));
                    else {
                        var known=authenticatedNames.apply("minecraft:block_tag");
                        if(known==null)throw new UnsupportedOperationException("saved block selector requires block tags");
                        if(known.contains(id.id()))return ok(new StringTag("#"+id.id()));
                        tag=bad("Missing tag: '"+id.id()+"' in 'minecraft:block'");
                    }
                }else tag=bad("Not a tag id");
            }
            return alternative(tag,alternative(bad("Not a list: "+print(raw)),block.read(raw)));
        };
    }
    private static Decoded adventureNbt(Tag raw) {
        Tag value=raw;
        if(raw instanceof StringTag text) {
            try { value=SnbtInspection.parse(text.value(),false); }
            catch(NbtInspection.Error badSnbt) {
                return bad(either(badSnbt.getMessage(),"Not a compound tag: "+print(raw)));
            }
            if(!(value instanceof CompoundTag))
                return bad(either("Expected compound tag, got "+print(value),"Not a compound tag: "+print(raw)));
        }else if(!(value instanceof CompoundTag)) {
            return bad(either("Not a string","Not a compound tag: "+print(raw)));
        }
        return ok(new StringTag(print(value)));
    }
    private Codec adventurePredicate(int depth) {
        Codec bounds=record(opt("min",STRING),opt("max",STRING));
        Codec matcher=t->t instanceof StringTag?ok(t):alternative(STRING.read(t),bounds.read(t));
        Codec state=t->{
            if(!(t instanceof CompoundTag properties))return bad(notMap(t));
            var out=new LinkedHashMap<String,Tag>();
            var missed=new LinkedHashMap<String,Tag>();
            var errors=new ArrayList<String>();
            for(var entry:properties.children().entrySet()) {
                var read=matcher.read(entry.getValue());
                if(read.value()!=null)out.put(entry.getKey(),read.value());
                if(read.error()!=null) {
                    errors.add(read.error());
                    missed.put(entry.getKey(),entry.getValue());
                }
            }
            return new Decoded(new CompoundTag(out),mapError(errors,missed));
        };
        Codec selector=record(opt("blocks",adventureBlocks()),opt("state",state),
                opt("nbt",SavedItemComponentCodecs::adventureNbt),
                def("components",t->components(t,depth+1,authenticatedNames),EMPTY),
                def("predicates",BlockSavedItems::emptyPartialPredicate,EMPTY));
        return raw->{
            var values=elements(raw);
            if(values==null)return alternative(bad("Not a list: "+print(raw)),selector.read(raw));
            var items=new ArrayList<Tag>();
            var errors=new ArrayList<String>();
            for(Tag value:values) {
                var read=selector.read(BlockSavedText.unwrap(value));
                if(read.value()!=null)items.add(read.value());
                if(read.error()!=null)errors.add(read.error());
            }
            if(items.isEmpty()) {
                var error=join(errors);
                return bad(either(error==null?"List must have contents":error+"; List must have contents",notMap(raw)));
            }
            return compact(items,join(errors),10);
        };
    }

    private static final Set<String> UNIT_DISPENSE=Set.of(
            "brush_armadillo","charge_respawn_anchor","convert_to_mud","drop_item","empty_bucket","equip",
            "equip_chest","equip_sulfur_cube","fill_bottle","fill_bucket","grow_plant","ignite","insert_into_container",
            "place_armor_stand","place_boat","place_minecart","place_block","shear","spawn_golem_from_carved_pumpkin",
            "spawn_mob","spawn_tnt","spawn_wither_from_wither_skeleton_skull");

    private Codec requiredRecord(Field... fields) {
        Codec read=record(fields);
        return raw->{
            var result=read.read(raw);
            if(result.value() instanceof CompoundTag values)
                for(Field field:fields)
                    if(field.required()&&!values.children().containsKey(field.key()))
                        return new Decoded(null,result.error());
            return result;
        };
    }
    private static Decoded typedRecord(StringTag type,Decoded body) {
        if(!(body.value() instanceof CompoundTag fields))return body;
        var out=new LinkedHashMap<>(fields.children());
        out.put("type",type);
        return new Decoded(new CompoundTag(out),body.error());
    }
    private static Decoded thenError(String before,String next) {
        return bad(before==null?next:before+"; "+next);
    }
    private static Decoded dispenseFloat(Tag raw) {
        Number number=number(raw);
        if(number==null)return bad("Not a number");
        float value=number.floatValue();
        return ok(new FloatTag(value==0f?0f:value));
    }
    private static Decoded dispenseDouble(Tag raw) {
        Number number=number(raw);
        if(number==null)return bad("Not a number");
        double value=number.doubleValue();
        return ok(new DoubleTag(value==0.0?0.0:value));
    }
    private static Decoded dispenseRange(Tag raw) {
        Number number=number(raw);
        if(number==null)return bad("Not a number");
        float value=number.floatValue();
        if(Float.compare(value,0f)<0||Float.compare(value,128f)>0)
            return bad("Value must be within range [0.0;128.0]: "+value);
        return ok(new FloatTag(value));
    }
    private static Decoded dispenseOffset(Tag raw) {
        var values=elements(raw);
        if(values==null)return bad("Not a list: "+print(raw));
        var out=new ArrayList<Tag>();
        var errors=new ArrayList<String>();
        for(Tag value:values) {
            var read=dispenseDouble(BlockSavedText.unwrap(value));
            if(read.value()!=null)out.add(read.value());
            if(read.error()!=null)errors.add(read.error());
        }
        String error=join(errors);
        if(out.size()==3)return new Decoded(new ListTag(6,out),error);
        String size="Input is not a list of 3 elements";
        String problem=error==null?size:error+"; "+size;
        return out.size()<3?bad(problem):new Decoded(new ListTag(6,out.subList(0,3)),problem);
    }
    private Codec dispenseFloatProvider() {
        Codec f=SavedItemComponentCodecs::dispenseFloat;
        Codec constant=requiredRecord(req("value",f));
        Codec uniform=requiredRecord(req("min_inclusive",f),req("max_exclusive",f));
        Codec clamped=requiredRecord(req("mean",f),req("deviation",f),req("min",f),req("max",f));
        Codec trapezoid=requiredRecord(req("min",f),req("max",f),req("plateau",f));
        return raw->{
            var number=f.read(raw);
            if(number.error()==null)return number;
            if(!(raw instanceof CompoundTag row))return alternative(number,bad(notMap(raw)));
            Tag rawType=row.children().get("type");
            if(rawType==null)return alternative(number,bad(missing(row,"type")));
            var type=ID.read(rawType);
            if(!(type.value() instanceof StringTag name))return alternative(number,type);
            var codec=switch(name.value()) {
                case "minecraft:constant" -> constant;
                case "minecraft:uniform" -> uniform;
                case "minecraft:clamped_normal" -> clamped;
                case "minecraft:trapezoid" -> trapezoid;
                default -> null;
            };
            if(codec==null)return alternative(number,bad(unknown("minecraft:float_provider_type",name.value())));
            var body=codec.read(raw);
            if(!(body.value() instanceof CompoundTag values))return alternative(number,body);
            var v=values.children();
            if(codec==constant)return new Decoded(v.get("value"),body.error());
            if(codec==uniform) {
                float low=((FloatTag)v.get("min_inclusive")).value(),high=((FloatTag)v.get("max_exclusive")).value();
                if(high<=low)return alternative(number,thenError(body.error(),"Max must be larger than min, min: "+low+", max: "+high));
            }else {
                float low=((FloatTag)v.get("min")).value(),high=((FloatTag)v.get("max")).value();
                if(high<low)return alternative(number,thenError(body.error(),"Max must be larger than min: ["+low+", "+high+"]"));
                if(codec==trapezoid&&((FloatTag)v.get("plateau")).value()>high-low)
                    return alternative(number,thenError(body.error(),"Plateau can at most be the full span: ["+low+", "+high+"]"));
            }
            return typedRecord(name,body);
        };
    }
    private Codec soundHolder() {
        Codec named=registry("sound_event");
        Codec range=t->{
            var value=dispenseFloat(t);
            return value.error()==null?value:new Decoded(null,null);
        };
        Codec inline=requiredRecord(req("sound_id",ID),opt("range",range));
        return raw->raw instanceof StringTag s&&parseId(s.value()).error()==null?named.read(raw):inline.read(raw);
    }
    private Codec dispenseTransformer() {
        return raw->{
            var id=ID.read(raw);
            if(!(id.value() instanceof StringTag name))return id;
            var known=authenticatedNames.apply("minecraft:block_transformer");
            boolean present=known!=null?known.contains(name.value()):StockItemTuning.Transformer.parse(name.value())!=null;
            return present?id:bad("Failed to get element "+name.value()+" from registry minecraft:block_transformer");
        };
    }
    private Codec dispenseBehavior() {
        Codec provider=dispenseFloatProvider();
        Codec sound=requiredRecord(req("sound",soundHolder()),req("volume",provider),req("pitch",provider));
        Codec shoot=requiredRecord(req("offset",SavedItemComponentCodecs::dispenseOffset),
                req("scale",SavedItemComponentCodecs::dispenseDouble),
                req("uncertainty",SavedItemComponentCodecs::dispenseRange),req("power",SavedItemComponentCodecs::dispenseRange),
                opt("sound",sound));
        Codec transform=requiredRecord(req("transformer",dispenseTransformer()));
        Codec actions=list(raw->{
            Tag value=BlockSavedText.unwrap(raw);
            if(!(value instanceof CompoundTag row))return bad(notMap(value));
            var rawType=row.children().get("type");
            if(rawType==null)return bad(missing(row,"type"));
            var type=ID.read(rawType);
            if(!(type.value() instanceof StringTag name))return type;
            var id=name.value();
            if(id.equals("minecraft:shoot_projectile"))return typedRecord(name,shoot.read(value));
            if(id.equals("minecraft:transform_block"))return typedRecord(name,transform.read(value));
            if(id.startsWith("minecraft:")&&UNIT_DISPENSE.contains(id.substring(10)))return typedRecord(name,ok(EMPTY));
            return bad(unknown("minecraft:dispense_behavior_type",id));
        });
        return raw->{
            if(raw instanceof StringTag s) {
                var id=parseId(s.value());
                if(id.error()==null) {
                    var known=authenticatedNames.apply("minecraft:dispense_behavior");
                    boolean present=known!=null?known.contains(id.id()):StockDispenseName.parse(id.id())!=null;
                    return present?ok(new StringTag(id.id())):bad("Failed to get element "+id.id()+" from registry minecraft:dispense_behavior");
                }
            }
            return actions.read(raw);
        };
    }

    private Codec effect(boolean withId,boolean stripHidden) {
        return t->{
            Codec unsigned=t0->{Number n=number(t0);return n==null?bad("Not a number"):ok(new ByteTag((byte)n.intValue()));};
            var fields=new ArrayList<Field>();
            if(withId)fields.add(req("id",registry("mob_effect")));
            fields.add(def("amplifier",unsigned,new ByteTag((byte)0)));
            fields.add(def("duration",INT,new IntTag(0)));
            fields.add(def("ambient",BOOL,new ByteTag((byte)0)));
            fields.add(def("show_particles",BOOL,new ByteTag((byte)1)));
            fields.add(opt("show_icon",BOOL));fields.add(opt("hidden_effect",effect(false,stripHidden)));
            var decoded=record(fields.toArray(Field[]::new)).read(t);
            if(!(decoded.value() instanceof CompoundTag c))return decoded;
            var out=new LinkedHashMap<>(c.children());
            out.putIfAbsent("show_icon",out.getOrDefault("show_particles",new ByteTag((byte)1)));
            if(stripHidden)out.remove("hidden_effect");
            return new Decoded(new CompoundTag(out),decoded.error());
        };
    }
    private Codec consumeEffect() {
        return t->{
            if(!(t instanceof CompoundTag c))return bad(notMap(t));
            if(!c.children().containsKey("type"))return bad(missing(c,"type"));
            var type=ID.read(c.children().get("type"));
            if(!(type.value() instanceof StringTag name))return type;
            Codec body=switch(name.value()) {
                case "minecraft:apply_effects" -> record(req("effects",list(effect(true,false))),
                        def("probability",rangeFloat(0,1,false),new FloatTag(1)));
                case "minecraft:remove_effects" -> record(req("effects",holders("mob_effect")));
                case "minecraft:clear_all_effects" -> BlockSavedItems::unit;
                case "minecraft:teleport_randomly" -> record(def("diameter",rangeFloat(0,Float.MAX_VALUE,true),new FloatTag(16)),
                        def("directional_particles",BOOL,new ByteTag((byte)1)));
                case "minecraft:play_sound" -> record(req("sound",ID));
                default -> null;
            };
            if(body==null)return bad("Unknown type: "+name.value());
            var data=body.read(t);
            if(!(data.value() instanceof CompoundTag result))return data;
            var out=new LinkedHashMap<>(result.children());out.put("type",name);
            return new Decoded(new CompoundTag(out),data.error());
        };
    }
    private Codec attribute() {
        Codec display=t->{
            if(!(t instanceof CompoundTag c))return bad(notMap(t));
            if(!c.children().containsKey("type"))return bad(missing(c,"type"));
            var kind=names("default","hidden","override").read(c.children().get("type"));
            if(!(kind.value() instanceof StringTag s))return kind;
            return s.value().equals("override")?record(req("type",names("override")),req("value",TEXT)).read(t)
                    :ok(new CompoundTag(Map.of("type",s)));
        };
        return list(record(req("type",registry("attribute")),req("id",ID),req("amount",DOUBLE),
                req("operation",names("add_value","add_multiplied_base","add_multiplied_total")),
                def("slot",names("any","mainhand","offhand","hand","feet","legs","chest","head","armor","body","saddle"),new StringTag("any")),
                def("display",display,new CompoundTag(Map.of("type",new StringTag("default"))))));
    }
    private Codec dye() {
        return names(java.util.Arrays.stream(ScalarItemStacks.DyeColor.values()).map(ScalarItemStacks.DyeColor::saved).toArray(String[]::new));
    }
    private Codec rgb() {
        return t->{
            if(!(t instanceof ListTag l))return INT.read(t);
            if(l.elements().size()!=3)return bad("Input is not a list of 3 elements");
            int color=0;
            for(Tag v:l.elements()) {
                Number n=number(v);if(n==null)return bad("Not a number");
                color=(color<<8)|((int)(n.floatValue()*255)&255);
            }
            return ok(new IntTag(color));
        };
    }
    private Codec vector(int size) {
        return t->{
            if(t instanceof IntArrayTag a&&a.value().length==size)return ok(t);
            var list=elements(t);
            if(list==null||list.size()!=size)return bad("Input is not a list of "+size+" elements");
            int[] out=new int[size];
            for(int i=0;i<size;i++) {
                Number n=number(list.get(i));if(n==null)return bad("Not a number");out[i]=n.intValue();
            }
            return ok(new IntArrayTag(out));
        };
    }
    private Codec uuid() {
        return vector(4);
    }
    private Codec typed(String registry) {
        return t->{
            if(!(t instanceof CompoundTag m))return bad(notMap(t));
            if(!m.children().containsKey("id"))return bad(missing(m,"id"));
            var id=registry(registry).read(m.children().get("id"));
            if(id.value()==null)return id;
            var out=new LinkedHashMap<>(m.children());out.put("id",id.value());return ok(new CompoundTag(out));
        };
    }
    private Codec profile() {
        return t->{
            Codec name=raw->{
                if(!(raw instanceof StringTag s))return bad("Not a string");
                if(s.value().length()>16)return bad("String \""+s.value()+"\" is too long: "+s.value().length()+", expected range [0-16]");
                if(s.value().chars().anyMatch(c->c<33||c>126))return bad("Player name contained disallowed characters: '"+s.value()+"'");
                return ok(raw);
            };
            if(t instanceof StringTag) {
                var parsed=name.read(t);
                return parsed.value()==null?parsed:ok(new CompoundTag(Map.of("name",parsed.value())));
            }
            Codec property=record(req("name",sizedString(64)),req("value",sizedString(32767)),opt("signature",sizedString(1024)));
            Codec properties=raw->{
                var rows=new ArrayList<Tag>();var errors=new ArrayList<String>();
                if(raw instanceof CompoundTag map) {
                    if(map.children().size()>16)return bad("Cannot have more than 16 properties, but was "+map.children().size());
                    for(var entry:map.children().entrySet()) {
                        var values=elements(entry.getValue());
                        if(values==null){errors.add("Not a list: "+print(entry.getValue()));continue;}
                        for(Tag value:values) {
                            var parsed=STRING.read(BlockSavedText.unwrap(value));
                            if(parsed.error()!=null)errors.add(parsed.error());
                            if(parsed.value()!=null)rows.add(new CompoundTag(Map.of("name",new StringTag(entry.getKey()),"value",parsed.value())));
                        }
                    }
                } else {
                    var values=elements(raw);
                    if(values==null)return bad("Not a list: "+print(raw));
                    if(values.size()>16)return bad("List is too long: "+values.size()+", expected range [0-16]");
                    var groups=new LinkedHashMap<String,List<Tag>>();
                    for(Tag value:values) {
                        var parsed=property.read(BlockSavedText.unwrap(value));
                        if(parsed.error()!=null)errors.add(parsed.error());
                        if(parsed.value() instanceof CompoundTag row && row.children().get("name") instanceof StringTag n
                                && row.children().containsKey("value"))
                            groups.computeIfAbsent(n.value(),ignored->new ArrayList<>()).add(row);
                    }
                    groups.values().forEach(rows::addAll);
                }
                return new Decoded(new ListTag(rows.isEmpty()?0:10,rows),join(errors));
            };
            return record(opt("name",name),opt("id",uuid()),def("properties",properties,NO_LIST),
                    opt("texture",ID),opt("cape",ID),opt("elytra",ID),opt("model",names("slim","wide"))).read(t);
        };
    }
    private Codec sizedString(int max) {
        return raw->{
            if(!(raw instanceof StringTag s))return bad("Not a string");
            return s.value().length()<=max?ok(raw):bad("String \""+s.value()+"\" is too long: "+s.value().length()+", expected range [0-"+max+"]");
        };
    }
    private Codec keyed(Codec child,Codec key) {
        return t->{
            if(!(t instanceof CompoundTag m))return bad(notMap(t));
            var out=new LinkedHashMap<String,Tag>();var errors=new ArrayList<String>();
            for(var e:m.children().entrySet()) {
                var k=key.read(new StringTag(e.getKey()));var v=child.read(e.getValue());
                if(k.error()!=null)errors.add(k.error());
                if(v.error()!=null)errors.add(v.error());
                if(k.value() instanceof StringTag s&&v.value()!=null)out.put(s.value(),v.value());
            }
            return new Decoded(new CompoundTag(out),join(errors));
        };
    }
    private static Decoded instrumentFloat(Tag raw,boolean positive) {
        Number n=number(raw);
        if(n==null)return bad("Not a number");
        float value=n.floatValue();
        int order=Float.compare(value,0f);
        if(!Float.isFinite(value)||order<0||positive&&order==0)
            return bad((positive?"Value must be positive: ":"Value must be non-negative: ")+value);
        return ok(new FloatTag(value));
    }
    private Codec inlineTrimPattern() {
        Codec fields=requiredRecord(req("asset_id",ID),req("description",TEXT),opt("decal",BOOL));
        return raw->{
            var read=fields.read(raw);
            if(!(read.value() instanceof CompoundTag row))return read;
            var out=new LinkedHashMap<>(row.children());
            out.putIfAbsent("decal",new ByteTag((byte)0));
            return new Decoded(new CompoundTag(out),read.error());
        };
    }
    private Codec inlineHolder(String registry,StockItemOrnaments.Registry stock,Codec direct) {
        String key="minecraft:"+registry;
        return value->{
            if(value instanceof StringTag text) {
                var id=parseId(text.value());
                if(id.error()==null) {
                    var known=authenticatedNames.apply(key);
                    boolean present=known!=null?known.contains(id.id()):StockItemOrnaments.Named.parse(stock,id.id())!=null;
                    return present?ok(new StringTag(id.id())):bad("Failed to get element "+id.id()+" from registry "+key);
                }
            }
            return direct.read(value);
        };
    }
    private Codec trimMaterial() {
        return inlineHolder("trim_material",StockItemOrnaments.Registry.MATERIAL,
                requiredRecord(req("palette_id",ID),req("description",TEXT)));
    }
    private Codec trimPattern() {
        return inlineHolder("trim_pattern",StockItemOrnaments.Registry.PATTERN,inlineTrimPattern());
    }
    private Codec bannerLayers() {
        var pattern=inlineHolder("banner_pattern",StockItemOrnaments.Registry.BANNER,
                requiredRecord(req("asset_id",ID),req("translation_key",STRING)));
        var layer=requiredRecord(req("pattern",pattern),req("color",dye()));
        return list(raw->layer.read(BlockSavedText.unwrap(raw)));
    }
    private Codec instrument() {
        return inlineHolder("instrument",StockItemOrnaments.Registry.INSTRUMENT,
                requiredRecord(req("sound_event",soundHolder()),
                        req("use_duration",tag->instrumentFloat(tag,false)),req("range",tag->instrumentFloat(tag,true)),
                        def("durability_damage",NONNEG,new IntTag(0)),req("description",TEXT)));
    }
    private Codec resolvable(Codec number) {
        return t->t instanceof StringTag?ID.read(t):number.read(t);
    }
    private Codec debugProperties() {
        return t->{
            if(!(t instanceof CompoundTag m))return bad(notMap(t));
            var out=new LinkedHashMap<String,Tag>();var errors=new ArrayList<String>();
            for(var e:m.children().entrySet()) {
                var block=registry("block").read(new StringTag(e.getKey()));
                if(!(block.value() instanceof StringTag id)){if(block.error()!=null)errors.add(block.error());continue;}
                if(!(e.getValue() instanceof StringTag property)){errors.add("Not a string");continue;}
                int state=SurfaceAssets.state(id.value());
                var def=VanillaWorldRegistries.v26_4_1().blockAt(state);
                boolean found=false;for(var p:def.props())if(p.name().equals(property.value())){found=true;break;}
                if(found)out.put(id.value(),property);
                else errors.add("No property on "+id.value()+" with name: "+property.value());
            }
            return new Decoded(new CompoundTag(out),join(errors));
        };
    }
    private Codec sign() {
        return t->{
            if(!(t instanceof CompoundTag c))return bad(notMap(t));
            var lines=list(TEXT).read(c.children().getOrDefault("messages",End.INSTANCE));
            if(!(lines.value() instanceof ListTag l)||l.elements().size()!=4)return bad("Input is not a list of 4 elements");
            var out=new LinkedHashMap<String,Tag>();out.put("messages",l);
            var errors=new ArrayList<String>();if(lines.error()!=null)errors.add(lines.error());
            if(c.children().containsKey("filtered_messages")) {
                var filtered=list(TEXT).read(c.children().get("filtered_messages"));
                if(filtered.error()!=null)errors.add(filtered.error());
                if(filtered.value() instanceof ListTag f&&f.elements().size()==4&&!f.equals(l))out.put("filtered_messages",f);
            }
            var color=dye().read(c.children().getOrDefault("color",new StringTag("black")));
            var glow=BOOL.read(c.children().getOrDefault("has_glowing_text",new ByteTag((byte)0)));
            if(color.error()!=null)errors.add(color.error());if(glow.error()!=null)errors.add(glow.error());
            if(color.value()!=null)out.put("color",color.value());if(glow.value()!=null)out.put("has_glowing_text",glow.value());
            return new Decoded(new CompoundTag(out),join(errors));
        };
    }
    private Codec explosion() {
        return record(req("shape",names("small_ball","large_ball","star","creeper","burst")),
                def("colors",list(INT),NO_LIST),def("fade_colors",list(INT),NO_LIST),
                def("has_trail",BOOL,new ByteTag((byte)0)),def("has_twinkle",BOOL,new ByteTag((byte)0)));
    }
    static Decoded read(String key,Tag value,int depth,Function<String,Set<String>> authenticatedNames) {
        return new SavedItemComponentCodecs(authenticatedNames).decode(key,value,depth);
    }
    private Decoded decode(String key,Tag value,int depth) {
        Codec codec=switch(key) {
            case "food" -> record(req("nutrition",NONNEG),req("saturation",FLOAT),def("can_always_eat",BOOL,new ByteTag((byte)0)));
            case "consumable" -> record(def("consume_seconds",rangeFloat(0,Float.MAX_VALUE,false),new FloatTag(1.6f)),
                    def("animation",names("none","eat","drink","block","bow","trident","crossbow","spyglass","toot_horn","brush","bundle","spear"),new StringTag("eat")),
                    opt("sound",ID),def("has_consume_particles",BOOL,new ByteTag((byte)1)),def("on_consume_effects",list(consumeEffect()),NO_LIST));
            case "death_protection" -> record(def("death_effects",list(consumeEffect()),NO_LIST));
            case "potion_contents" -> t->{
                if(t instanceof StringTag) {
                    var potion=registry("potion").read(t);
                    return potion.value()==null?potion:ok(new CompoundTag(Map.of("potion",potion.value())));
                }
                return record(opt("potion",registry("potion")),opt("custom_color",INT),
                        def("custom_effects",list(effect(true,true)),NO_LIST),opt("custom_name",STRING)).read(t);
            };
            case "can_break","can_place_on" -> adventurePredicate(depth);
            case "lock" -> tag->BlockSavedItems.lock(tag,depth,authenticatedNames);
            case "attribute_modifiers" -> attribute();
            case "profile" -> profile();
            case "bees" -> list(record(req("entity_data",typed("entity_type")),req("ticks_in_hive",INT),req("min_ticks_in_hive",INT)));
            case "trim" -> requiredRecord(req("material",trimMaterial()),req("pattern",trimPattern()));
            case "banner_patterns" -> bannerLayers();
            case "sign_text_front","sign_text_back" -> sign();
            case "lodestone_tracker" -> record(opt("target",record(req("dimension",ID),req("pos",vector(3)))),
                    def("tracked",BOOL,new ByteTag((byte)1)));
            case "map_decorations" -> keyed(record(req("type",registry("map_decoration_type")),req("x",DOUBLE),req("z",DOUBLE),req("rotation",FLOAT)),STRING);
            case "dye","base_color" -> dye();
            case "dyed_color" -> rgb();
            case "map_id" -> INT;
            case "break_sound" -> soundHolder();
            case "mob_visibility" -> record(req("targeting_entity_types",holders("entity_type")),req("visibility",rangeFloat(0,10,false)));
            case "debug_stick_state" -> debugProperties();
            case "instrument" -> instrument();
            case "provides_trim_material" -> trimMaterial();
            case "provides_pottery_pattern" -> registry("decorated_pot_pattern");
            case "damage_type" -> registry("damage_type");
            case "block_transformer" -> registry("block_transformer");
            case "villager/variant" -> registry("villager_type");
            case "wolf/variant" -> registry("wolf_variant");
            case "wolf/sound_variant" -> registry("wolf_sound_variant");
            case "pig/variant" -> registry("pig_variant");
            case "pig/sound_variant" -> registry("pig_sound_variant");
            case "cow/variant" -> registry("cow_variant");
            case "cow/sound_variant" -> registry("cow_sound_variant");
            case "chicken/variant" -> registry("chicken_variant");
            case "chicken/sound_variant" -> registry("chicken_sound_variant");
            case "zombie_nautilus/variant" -> registry("zombie_nautilus_variant");
            case "frog/variant" -> registry("frog_variant");
            case "painting/variant" -> registry("painting_variant");
            case "cat/variant" -> registry("cat_variant");
            case "cat/sound_variant" -> registry("cat_sound_variant");
            case "wolf/collar","tropical_fish/base_color","tropical_fish/pattern_color","cat/collar","sheep/color","shulker/color","cushion/color" -> dye();
            case "fox/variant","mooshroom/variant" -> key.equals("fox/variant")?names("red","snow"):names("red","brown");
            case "salmon/size" -> names("small","medium","large");
            case "parrot/variant" -> names("red_blue","blue","green","yellow_blue","gray");
            case "rabbit/variant" -> names("brown","white","black","white_splotched","gold","salt","evil");
            case "horse/variant" -> names("white","creamy","chestnut","brown","black","gray","dark_brown");
            case "llama/variant" -> names("creamy","white","brown","gray");
            case "axolotl/variant" -> names("lucy","wild","gold","cyan","blue");
            case "tropical_fish/pattern" -> names("kob","sunstreak","snooper","dasher","brinely","spotty","flopper","stripey","glitter","blockfish","betty","clayfish");
            case "tool" -> {
                var rule=record(req("blocks",holders("block")),opt("speed",rangeFloat(0,Float.MAX_VALUE,true)),opt("correct_for_drops",BOOL));
                yield record(req("rules",list(rule)),def("default_mining_speed",FLOAT,new FloatTag(1)),
                        def("damage_per_block",NONNEG,new IntTag(1)),def("can_destroy_blocks_in_creative",BOOL,new ByteTag((byte)1)));
            }
            case "damage_resistant" -> record(req("types",holders("damage_type")));
            case "repairable" -> record(req("items",holders("item")));
            case "attack_animation","interact_animation" -> record(def("type",names("none","whack","stab"),new StringTag("whack")),
                    def("duration",NONNEG,new IntTag(6)));
            case "kinetic_weapon" -> {
                var condition=record(req("max_duration_ticks",NONNEG),def("min_speed",FLOAT,new FloatTag(0)),
                        def("min_relative_speed",FLOAT,new FloatTag(0)));
                yield record(def("contact_cooldown_ticks",NONNEG,new IntTag(10)),def("delay_ticks",NONNEG,new IntTag(0)),
                        opt("dismount_conditions",condition),opt("knockback_conditions",condition),opt("damage_conditions",condition),
                        def("forward_movement",FLOAT,new FloatTag(0)),def("damage_multiplier",FLOAT,new FloatTag(1)),
                        opt("sound",ID),opt("hit_sound",ID));
            }
            case "blocks_attacks" -> {
                var reduction=record(def("horizontal_blocking_angle",rangeFloat(0,Float.MAX_VALUE,true),new FloatTag(90)),
                        opt("type",holders("damage_type")),req("base",FLOAT),req("factor",FLOAT));
                var damage=record(req("threshold",rangeFloat(0,Float.MAX_VALUE,false)),req("base",FLOAT),req("factor",FLOAT));
                yield record(def("block_delay_seconds",rangeFloat(0,Float.MAX_VALUE,false),new FloatTag(0)),
                        def("disable_cooldown_scale",rangeFloat(0,Float.MAX_VALUE,false),new FloatTag(1)),
                        opt("damage_reductions",list(reduction)),opt("item_damage",damage),opt("bypassed_by",holders("damage_type")),
                        opt("block_sound",ID),opt("disabled_sound",ID));
            }
            case "suspicious_stew_effects" -> list(record(req("id",registry("mob_effect")),opt("duration",INT)));
            case "provides_banner_patterns" -> holders("banner_pattern");
            case "recipes" -> list(ID);
            case "glider","intangible_projectile" -> BlockSavedItems::unit;
            case "dispense_behavior" -> dispenseBehavior();
            case "compostable" -> record(req("layers",resolvable(INT)));
            case "cooking_fuel" -> record(req("burn_time",resolvable(INT)),req("speed_multiplier",resolvable(FLOAT)));
            case "brewing_fuel" -> record(req("uses",resolvable(INT)),req("speed_multiplier",resolvable(FLOAT)));
            case "use_effects" -> record(def("can_sprint",BOOL,new ByteTag((byte)0)),
                    def("interact_vibrations",BOOL,new ByteTag((byte)1)),def("speed_multiplier",rangeFloat(0,1,false),new FloatTag(.2f)));
            case "use_cooldown" -> record(req("seconds",rangeFloat(0,Float.MAX_VALUE,true)),opt("cooldown_group",ID));
            case "weapon" -> record(def("item_damage_per_attack",NONNEG,new IntTag(1)),
                    def("disable_blocking_for_seconds",rangeFloat(0,Float.MAX_VALUE,false),new FloatTag(0)));
            case "attack_range" -> {
                Codec reach=rangeFloat(0,64,false);
                yield record(def("min_reach",reach,new FloatTag(0)),def("max_reach",reach,new FloatTag(3)),
                        def("min_creative_reach",reach,new FloatTag(0)),def("max_creative_reach",reach,new FloatTag(5)),
                        def("hitbox_margin",rangeFloat(0,1,false),new FloatTag(.3f)),def("mob_factor",rangeFloat(0,2,false),new FloatTag(1)));
            }
            case "enchantable" -> record(req("value",POS));
            case "villager_food" -> record(req("nutrition",POS));
            case "custom_model_data" -> record(def("floats",list(FLOAT),NO_LIST),def("flags",list(BOOL),NO_LIST),
                    def("strings",list(STRING),NO_LIST),def("colors",list(INT),NO_LIST));
            case "tooltip_display" -> record(def("split_lines",BOOL,new ByteTag((byte)1)),
                    def("hide_tooltip",BOOL,new ByteTag((byte)0)),def("hidden_components",list(registry("data_component_type")),NO_LIST));
            case "firework_explosion" -> explosion();
            case "fireworks" -> record(def("flight_duration",t->{Number n=number(t);return n==null?bad("Not a number"):ok(new ByteTag((byte)n.intValue()));},new ByteTag((byte)0)),
                    def("explosions",list(explosion()),NO_LIST));
            case "container_loot" -> record(req("loot_table",ID),def("seed",LONG,new LongTag(0)));
            case "piercing_weapon" -> record(def("deals_knockback",BOOL,new ByteTag((byte)1)),
                    def("dismounts",BOOL,new ByteTag((byte)0)),opt("sound",ID),opt("hit_sound",ID));
            case "equippable" -> record(req("slot",names("mainhand","offhand","feet","legs","chest","head","body","saddle")),
                    opt("equip_sound",ID),opt("asset_id",ID),opt("camera_overlay",ID),opt("allowed_entities",holders("entity_type")),
                    def("dispensable",BOOL,new ByteTag((byte)1)),def("swappable",BOOL,new ByteTag((byte)1)),
                    def("damage_on_hurt",BOOL,new ByteTag((byte)1)),def("equip_on_interact",BOOL,new ByteTag((byte)0)),
                    def("can_be_sheared",BOOL,new ByteTag((byte)0)),opt("shearing_sound",ID));
            case "item_model","tooltip_style","note_block_sound" -> ID;
            case "potion_duration_scale","minimum_attack_charge" -> FLOAT;
            case "ominous_bottle_amplifier" -> t->integer(t,0,4,"");
            case "lore" -> list(TEXT);
            case "charged_projectiles" -> list(stack(depth));
            case "use_remainder","sulfur_cube_content" -> stack(depth);
            case "pot_decorations" -> record(opt("back",stack(depth)),opt("left",stack(depth)),opt("right",stack(depth)),opt("front",stack(depth)));
            case "bucket_entity_data" -> t->t instanceof CompoundTag?ok(t):bad(notMap(t));
            case "entity_data","block_entity_data" -> typed(key.equals("entity_data")?"entity_type":"block_entity_type");
            case "block_state" -> t->{
                if(!(t instanceof CompoundTag m))return bad(notMap(t));
                var out=new LinkedHashMap<String,Tag>();var errors=new ArrayList<String>();
                for(var e:m.children().entrySet()) {
                    var v=STRING.read(e.getValue());
                    if(v.value()!=null)out.put(e.getKey(),v.value());
                    if(v.error()!=null)errors.add(v.error());
                }
                return new Decoded(new CompoundTag(out),join(errors));
            };
            default -> throw new UnsupportedOperationException("saved item component codec minecraft:"+key);
        };
        return codec.read(value);
    }
}
