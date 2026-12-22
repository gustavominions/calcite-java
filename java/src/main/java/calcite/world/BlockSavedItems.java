package calcite.world;

// Port of pinned MIT Calcite registry/components.calx, codecs.calx and predicates.calx.
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.command.BlockSavedText;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks;
import calcite.wire.StockDispenseName;
import calcite.wire.StockEnchantmentRegistry;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;

import static calcite.world.BlockEntitySaveOracle.*;

final class BlockSavedItems {
    record Decoded(Tag value,String error) {}
    private record Defaults(String rarity,String song,Set<String> names) {}
    private enum Kind { STACK, SLOTTED, TEMPLATE }
    private static final String M="minecraft:";
    private static final CompoundTag EMPTY=new CompoundTag(Map.of());
    private static final Set<String> TRANSIENT=Set.of(M+"creative_slot_lock",M+"additional_trade_cost",M+"map_post_processing");
    private static final Set<String> RARITIES=Set.of("common","uncommon","rare","epic");
    private static final List<Defaults> DEFAULTS=loadDefaults();
    private static final Set<String> SONGS=DEFAULTS.stream().map(Defaults::song).filter(s -> !s.equals("-"))
            .collect(java.util.stream.Collectors.toUnmodifiableSet());
    private BlockSavedItems() {}

    static String defaultSong(String id) {
        String song=DEFAULTS.get(StockItemData.id(id)).song;
        return song.equals("-")?null:song;
    }

    private static final Function<String,Set<String>> NO_NAMES=name -> null;
    static Decoded stack(Tag value) { return stack(value,Kind.STACK,0,NO_NAMES); }
    static Decoded stack(Tag value,Function<String,Set<String>> names) { return stack(value,Kind.STACK,0,names); }
    static Decoded slotted(Tag value,Function<String,Set<String>> names) { return stack(value,Kind.SLOTTED,0,names); }
    static Decoded template(Tag value,Function<String,Set<String>> names) { return stack(value,Kind.TEMPLATE,0,names); }
    static Decoded template(Tag value,int depth,Function<String,Set<String>> names) { return stack(value,Kind.TEMPLATE,depth,names); }
    static Decoded components(Tag value,Function<String,Set<String>> names) { return components(value,0,names); }
    static Decoded components(Tag value,int depth,Function<String,Set<String>> names) {
        if(depth>16) throw new UnsupportedOperationException("saved item component recursion bound");
        return keyed(value,false,null,depth,names);
    }

    private static Decoded stack(Tag raw,Kind kind,int depth,Function<String,Set<String>> names) {
        if(depth>16) throw new UnsupportedOperationException("saved item template recursion bound");
        if(!(raw instanceof CompoundTag map)) {
            if(kind!=Kind.TEMPLATE) return bad(notMap(raw));
            var item=item(raw,true);
            return item.value!=null ? ok(new CompoundTag(Map.of("id",item.value))) : bad(either(notMap(raw),item.error));
        }
        var f=map.children();
        var errors=new ArrayList<String>();
        var out=new LinkedHashMap<String,Tag>();
        if(kind==Kind.SLOTTED) {
            Tag slot=f.get("Slot");
            Number n=number(slot);
            if(slot!=null && n==null) errors.add("Not a number");
            out.put("Slot",new ByteTag(n==null ? 0 : (byte)n.intValue()));
        }
        var item=f.containsKey("id") ? item(f.get("id"),true) : bad(missing(map,"id"));
        if(item.error!=null) errors.add(item.error);
        Tag count=f.get("count");
        Decoded readCount=count==null ? ok(new IntTag(1)) : integer(count,1,99,"Value must be within range [1;99]: ");
        if(readCount.error!=null) errors.add(readCount.error);
        int writtenCount=readCount.value instanceof IntTag n ? n.value() : 1;
        if(kind!=Kind.TEMPLATE || writtenCount!=1) out.put("count",new IntTag(writtenCount));
        Tag components=f.get("components");
        if(components!=null) {
            String id=item.value instanceof StringTag name && kind!=Kind.TEMPLATE ? name.value() : null;
            var patch=keyed(components,true,id,depth+1,names);
            if(patch.error!=null) errors.add(patch.error);
            if(patch.value instanceof CompoundTag written && !written.children().isEmpty()) out.put("components",written);
        }
        if(item.value==null) {
            String error=join(errors);
            return bad(kind==Kind.TEMPLATE ? either(error,"Not a string") : error);
        }
        out.put("id",item.value);
        return new Decoded(new CompoundTag(out),join(errors));
    }

    private static Decoded item(Tag value,boolean noAir) {
        if(!(value instanceof StringTag s)) return bad("Not a string");
        var id=parseId(s.value());
        if(id.error()!=null) return bad(identifierError(s.value(),id));
        if(!BlockSavedText.builtInName(M+"item",id.id())) return bad(unknown(M+"item",id.id()));
        if(noAir && id.id().equals(M+"air")) return bad("Item must not be minecraft:air");
        return ok(new StringTag(id.id()));
    }

    private static Decoded keyed(Tag raw,boolean patch,String item,int depth,Function<String,Set<String>> names) {
        if(!(raw instanceof CompoundTag map)) return bad(notMap(raw));
        if(map.children().size()>256) throw new UnsupportedOperationException("saved item component map bound");
        var out=new LinkedHashMap<String,Tag>();
        var missed=new LinkedHashMap<String,Tag>();
        var errors=new ArrayList<String>();
        for(var e:map.children().entrySet()) {
            String name=e.getKey();
            boolean remove=patch && name.startsWith("!");
            String bare=remove ? name.substring(1) : name;
            var id=parseId(bare);
            String key=id.id();
            String error=null;
            if(id.error()!=null) error=patch ? "No component with type: 'null'" : identifierError(bare,id);
            else if(TRANSIENT.contains(key)) error=patch ? "'"+key+"' is not a persistent component"
                    : "Encountered transient component "+key;
            else if(!BlockSavedText.builtInName(M+"data_component_type",key))
                error=patch ? "No component with type: '"+key+"'" : unknown(M+"data_component_type",key);
            if(error!=null) {
                errors.add(error+"; "+error);
                missed.put(name,e.getValue());
                continue;
            }
            String savedKey=remove ? "!"+key : key;
            Decoded value=remove ? unit(e.getValue()) : component(key,e.getValue(),depth,names);
            if(value.value!=null && out.putIfAbsent(savedKey,value.value)!=null) {
                String shown=patch ? "PatchKey[type="+key+", removed="+remove+"]" : key;
                errors.add("Duplicate entry for key: '"+shown+"'");
                missed.put(name,e.getValue());
                continue;
            }
            if(value.error!=null) {
                errors.add(value.error);
                missed.put(name,e.getValue());
            }
        }
        if(patch) {
            for(String key:List.copyOf(out.keySet())) {
                String opposite=key.startsWith("!") ? key.substring(1) : "!"+key;
                if(out.containsKey(opposite)) {
                    // The input map's later successful patch entry wins set versus remove.
                    out.remove(key);
                }
            }
        }
        if(patch && item!=null) out.entrySet().removeIf(entry -> isStockNoop(item,entry.getKey(),entry.getValue()));
        return new Decoded(new CompoundTag(out),mapError(errors,missed));
    }

    private static Decoded component(String key,Tag value,int depth,Function<String,Set<String>> names) {
        return switch(key.substring(10)) {
            case "damage","repair_cost" -> integer(value,0,Integer.MAX_VALUE,"Value must be non-negative: ");
            case "max_damage" -> integer(value,1,Integer.MAX_VALUE,"Value must be positive: ");
            case "max_stack_size" -> integer(value,1,99,"Value must be within range [1;99]: ");
            case "rarity" -> value instanceof StringTag s
                    ? (RARITIES.contains(s.value()) ? ok(value) : bad("Unknown element name: "+s.value()))
                    : bad("Not a string");
            case "custom_name","item_name" -> {
                var read=BlockSavedText.read(value);
                yield new Decoded(read.tag(),read.error());
            }
            case "unbreakable","waxed" -> unit(value);
            case "enchantment_glint_override" -> {
                Number n=number(value);
                yield n==null ? bad("Not a number") : ok(flag(n.doubleValue()!=0));
            }
            case "enchantments","stored_enchantments" -> enchantments(value);
            case "jukebox_playable" -> namedSong(value);
            case "written_book_content" -> BlockSavedMedia.book(value,true);
            case "writable_book_content" -> BlockSavedMedia.book(value,false);
            case "container" -> templates(value,true,depth,names);
            case "bundle_contents" -> templates(value,false,depth,names);
            case "custom_data" -> value instanceof CompoundTag ? ok(value) : bad(notMap(value));
            default -> SavedItemComponentCodecs.read(key.substring(10),value,depth,names);
        };
    }

    private static Decoded namedSong(Tag raw) {
        if(!(raw instanceof StringTag name)) {
            if(raw instanceof CompoundTag)
                throw new UnsupportedOperationException("inline saved jukebox song codec");
            return bad("Not a string");
        }
        var id=parseId(name.value());
        if(id.error()!=null) return bad(identifierError(name.value(),id));
        if(!SONGS.contains(id.id())) return bad("Failed to get element "+id.id()+" from registry minecraft:jukebox_song");
        return ok(new StringTag(id.id()));
    }

    private static Decoded enchantments(Tag raw) {
        if(!(raw instanceof CompoundTag map)) return bad(notMap(raw));
        var out=new LinkedHashMap<String,Tag>();
        var missed=new LinkedHashMap<String,Tag>();
        var errors=new ArrayList<String>();
        for(var e:map.children().entrySet()) {
            var id=parseId(e.getKey());
            var level=integer(e.getValue(),1,255,"");
            String error=id.error()!=null ? identifierError(e.getKey(),id)
                    : StockEnchantmentRegistry.builtin().index(id.id())<0 ? unknown(M+"enchantment",id.id()) : null;
            if(level.error!=null) error=error==null ? level.error : level.error+"; "+error;
            if(error==null && out.putIfAbsent(id.id(),level.value)!=null)
                error="Duplicate entry for key: '"+id.id()+"'";
            if(error!=null) {
                missed.put(e.getKey(),e.getValue());
                errors.add(error);
            }
        }
        return new Decoded(new CompoundTag(out),mapError(errors,missed));
    }

    static Decoded templates(Tag raw,boolean slotted,int depth,Function<String,Set<String>> names) {
        var list=elements(raw);
        if(list==null) return bad("Not a list: "+print(raw));
        if(list.size()>256) throw new UnsupportedOperationException("saved item sequence bound");
        var ordered=new TreeMap<Integer,Tag>();
        var items=new ArrayList<Tag>();
        var errors=new ArrayList<String>();
        for(Tag child:list) {
            if(!slotted) {
                var read=stack(child,Kind.TEMPLATE,depth,names);
                if(read.error!=null) errors.add(read.error);
                if(read.value!=null) items.add(read.value);
            } else if(child instanceof CompoundTag ent) {
                var f=ent.children();
                var slot=f.containsKey("slot") ? integer(f.get("slot"),0,255,"") : bad(missing(ent,"slot"));
                var item=f.containsKey("item") ? stack(f.get("item"),Kind.TEMPLATE,depth,names) : bad(missing(ent,"item"));
                if(slot.error!=null) errors.add(slot.error);
                if(item.error!=null) errors.add(item.error);
                if(slot.value instanceof IntTag at && item.value!=null)
                    ordered.put(at.value(),new CompoundTag(Map.of("slot",at,"item",item.value)));
            } else {
                errors.add(notMap(child));
            }
        }
        if(slotted) items.addAll(ordered.values());
        return new Decoded(new ListTag(items.isEmpty()?0:10,items),join(errors));
    }

    static Decoded lock(Tag value,Function<String,Set<String>> authenticatedNames) {
        return lock(value,0,authenticatedNames);
    }

    static Decoded lock(Tag value,int depth,Function<String,Set<String>> authenticatedNames) {
        if(!(value instanceof CompoundTag map)) return bad(notMap(value));
        var out=new LinkedHashMap<String,Tag>();
        var errors=new ArrayList<String>();
        var f=map.children();
        if(f.containsKey("items")) put(out,errors,"items",holders(f.get("items"),authenticatedNames));
        if(f.containsKey("count")) put(out,errors,"count",interval(f.get("count")));
        if(f.containsKey("components")) {
            var exact=components(f.get("components"),depth+1,authenticatedNames);
            if(exact.error!=null) errors.add(exact.error);
            if(exact.value instanceof CompoundTag compound && !compound.children().isEmpty())
                out.put("components",compound);
        }
        if(f.containsKey("predicates")) {
            var partial=emptyPartialPredicate(f.get("predicates"));
            if(partial.error!=null)errors.add(partial.error);
        }
        return new Decoded(new CompoundTag(out),join(errors));
    }

    static Decoded emptyPartialPredicate(Tag value) {
        if(!(value instanceof CompoundTag map))return bad(notMap(value));
        if(map.children().isEmpty())return ok(EMPTY);
        var out=new LinkedHashMap<String,Tag>();
        var errors=new ArrayList<String>();
        for(var entry:map.children().entrySet()) {
            var id=parseId(entry.getKey());
            if(id.error()!=null){errors.add(identifierError(entry.getKey(),id));continue;}
            boolean test=BlockSavedText.builtInName("minecraft:data_component_predicate_type",id.id());
            boolean component=BlockSavedText.builtInName("minecraft:data_component_type",id.id());
            if(!test&&!component){errors.add("Unknown element: "+id.id());continue;}
            if(!(entry.getValue() instanceof CompoundTag body)){errors.add(notMap(entry.getValue()));continue;}
            out.put(id.id(),body);
        }
        return new Decoded(new CompoundTag(out),join(errors));
    }

    private static Decoded holders(Tag raw,Function<String,Set<String>> authenticatedNames) {
        if(raw instanceof StringTag s && s.value().startsWith("#")) {
            String bare=s.value().substring(1);
            var id=parseId(bare);
            if(id.error()!=null) return bad(identifierError(bare,id));
            Set<String> tags=authenticatedNames.apply(M+"item_tag");
            if(tags==null) throw new UnsupportedOperationException("item tag registry needed for saved lock");
            if(!tags.contains(id.id())) return bad("Missing tag: '"+id.id()+"' in 'minecraft:item'");
            return ok(new StringTag("#"+id.id()));
        }
        var list=elements(raw);
        if(list==null) {
            var read=holder(raw);
            return read.value!=null ? read
                    : bad(either("Not a tag id",either("Not a list: "+print(raw),read.error)));
        }
        var names=new ArrayList<Tag>();
        var errors=new ArrayList<String>();
        for(Tag entry:list) {
            var read=holder(entry);
            if(read.error!=null) errors.add(read.error);
            if(read.value!=null) names.add(read.value);
        }
        return new Decoded(names.size()==1 ? names.getFirst() : new ListTag(names.isEmpty()?0:8,names),join(errors));
    }

    private static Decoded holder(Tag raw) {
        if(!(raw instanceof StringTag s)) return bad("Not a string");
        var id=parseId(s.value());
        if(id.error()!=null) return bad(identifierError(s.value(),id));
        return BlockSavedText.builtInName(M+"item",id.id()) ? ok(new StringTag(id.id()))
                : bad("Failed to get element "+id.id()+" from registry minecraft:item");
    }

    private static Decoded interval(Tag raw) {
        if(raw instanceof CompoundTag map) {
            var errors=new ArrayList<String>();
            var fields=new LinkedHashMap<String,Tag>();
            for(String field:List.of("min","max")) if(map.children().containsKey(field)) {
                Number n=number(map.children().get(field));
                if(n==null) errors.add("Not a number");
                else fields.put(field,new IntTag(n.intValue()));
            }
            if(fields.get("min") instanceof IntTag a && fields.get("max") instanceof IntTag b) {
                if(a.value()>b.value())
                    return bad("Swapped bounds in range: Optional["+a.value()+"] is higher than Optional["+b.value()+"]");
                if(a.value()==b.value()) return new Decoded(a,join(errors));
            }
            return new Decoded(fields.isEmpty()?null:new CompoundTag(fields),join(errors));
        }
        Number n=number(raw);
        return n==null ? bad(either(notMap(raw),"Not a number")) : ok(new IntTag(n.intValue()));
    }

    static String mapError(List<String> errors,Map<String,Tag> missed) {
        return errors.isEmpty()?null:join(errors)+" missed input: "+print(new CompoundTag(missed));
    }

    private static boolean isStockNoop(String id,String key,Tag value) {
        int index=StockItemData.id(id);
        var defaults=DEFAULTS.get(index);
        if(key.startsWith("!")) return !defaults.names.contains(key.substring(11));
        if(key.equals(M+"rarity")) return value instanceof StringTag s && s.value().equals(defaults.rarity);
        if(key.equals(M+"jukebox_playable")) return value instanceof StringTag s && s.value().equals(defaults.song);
        if(key.equals(M+"writable_book_content")) return defaults.names.contains("writable_book_content") && value.equals(EMPTY);
        var facts=ScalarItemStacks.builtin().item(index).defaults();
        for(var e:facts.entrySet()) if(e.getKey().key().equals(key)) {
            return switch(e.getValue()) {
                case ScalarItemStacks.NumberValue n -> value instanceof IntTag t && t.value()==n.value();
                case ScalarItemStacks.FlagValue b -> value.equals(flag(b.value()));
                case ScalarItemStacks.UnitValue unused -> value.equals(EMPTY);
                case ScalarItemStacks.EnchantmentValue v -> v.empty() && value.equals(EMPTY);
                case ScalarItemStacks.ContainerValue v -> v.occupied().isEmpty() && value instanceof ListTag l && l.elements().isEmpty();
                case ScalarItemStacks.BundleValue v -> v.contents().isEmpty() && value instanceof ListTag l && l.elements().isEmpty();
                case StockDispenseName v -> v.saved().equals(value);
                default -> false;
            };
        }
        return false;
    }

    private static List<Defaults> loadDefaults() {
        var stream=BlockSavedItems.class.getResourceAsStream("/calcite/world/saved-item-defaults-26.4.1.tsv");
        if(stream==null) throw new IllegalStateException("Missing pinned saved-item component facts");
        try(var reader=new BufferedReader(new InputStreamReader(stream,StandardCharsets.UTF_8))) {
            var profiles=new ArrayList<Defaults>();
            var byItem=new ArrayList<Defaults>();
            for (String line;(line=reader.readLine())!=null;) {
                if(line.startsWith("#")) continue;
                var fields=line.split("\\t",-1);
                if(fields.length==5 && fields[0].equals("P") && Integer.parseInt(fields[1])==profiles.size())
                    profiles.add(new Defaults(fields[2],fields[3],Set.of(fields[4].split(","))));
                else if(fields.length==2 && fields[0].equals("I"))
                    for(String id:fields[1].split(",")) byItem.add(profiles.get(Integer.parseInt(id)));
                else throw new IllegalStateException("Invalid saved-item component facts");
            }
            if(byItem.size()!=ScalarItemStacks.builtin().itemCount()) throw new IllegalStateException("Wrong item registry size");
            return List.copyOf(byItem);
        } catch(IOException|IllegalArgumentException|IndexOutOfBoundsException e) {
            throw new IllegalStateException("Could not read pinned saved-item facts",e);
        }
    }

    static void put(Map<String,Tag> fields,List<String> errors,String key,Decoded d) {
        if(d.value!=null) fields.put(key,d.value);
        if(d.error!=null) errors.add(d.error);
    }
    static String unknown(String registry,String id) {
        return "Unknown registry key in ResourceKey[minecraft:root / "+registry+"]: "+id;
    }
    static String identifierError(String input,Id id) { return "Not a valid resource location: "+input+" "+id.error(); }
    static String notMap(Tag t) { return "Not a map: "+print(t); }
    static Decoded unit(Tag tag) { return tag instanceof CompoundTag ? ok(EMPTY) : bad(notMap(tag)); }
    static Decoded ok(Tag tag) { return new Decoded(tag,null); }
    static Decoded bad(String error) { return new Decoded(null,error); }
    static Decoded integer(Tag value,int min,int max,String messageStart) {
        Number n=number(value);
        if(n==null) return bad("Not a number");
        int i=n.intValue();
        if(i>=min && i<=max) return ok(new IntTag(i));
        return bad(messageStart.isEmpty() ? "Value "+i+" outside of range ["+min+":"+max+"]" : messageStart+i);
    }
    static String join(List<String> errors) { return errors.isEmpty()?null:String.join("; ",errors.reversed()); }
}
