package calcite.runtime;

import calcite.command.BlockSavedText;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.util.*;

/**
 * The bounded saved stock banner/frame projection consumed by the actual
 * locked map owner. Saved frame IDs are only marker keys, never entity lookups.
 */
final class StockSavedMapDecorations {
    private StockSavedMapDecorations(){}
    static final int MAX_ROWS=256;
    // Native tracked_over(256) permits the 257th tracked banner.
    // Only the separately proved literal banner-only live owner
    // may opt into this one-row boundary; all general readers stay 256.
    static final int MAX_LITERAL_BANNERS=257;
    private static final int FRAME=1,BANNERS=10,MAX_LABEL_UNITS=256*1024;
    private static final int MAX_LABEL_WIRE=3*MAX_LABEL_UNITS+8*MAX_ROWS,MAX_ONE_LABEL=16384,MAX_NODES=512,MAX_POSITION_VALUES=64;
    record Mark(String key,int kind,int x,int z,double yaw,Optional<Tag> name){}

    record Projection(List<Mark> marks,int omittedBanners,int omittedFrames,int omittedNames){
        boolean omittedRows(){return omittedBanners!=0||omittedFrames!=0;}
        boolean partial(){return omittedRows()||omittedNames!=0;}
    }
    private static final Projection EMPTY=new Projection(List.of(),0,0,0);

    /** Strict admission used for native saved-copy and fixed-frame
     * owners. Partial direct display is a separate read-only projection. */
    static List<Mark> read(StockMapScaling.SavedContents contents){
        var projection=read(contents.banners(),contents.frames(),true,false,false);
        return projection==null?null:projection.marks();
    }
    static Projection readDirect(StockMapScaling.SavedContents contents){
        return read(contents.banners(),contents.frames(),true,true,true);
    }
    /** Only the scoped ordinary cartography result may normalize a
     * definitively absent optional saved name. It still needs every
     * row; no partial row, guest/interactive label or saved-frame
     * combination obtains that normalization.
     */
    static List<Mark> readCartography(StockMapScaling.SavedContents contents){
        var projection=read(contents.banners(),contents.frames(),true,false,contents.frames()==null);
        return projection==null?null:projection.marks();
    }
    /** Generic durable copy retains its bounded literal/style admission.
     * Only the actual cartography preview/result owner may copy the
     * already source-proved passive client labels. Neither path may
     * take a partial display projection or interpret interactive text. */
    static boolean copyableBannerLabels(Tag rows){return copyableBannerLabels(rows,false);}
    static boolean copyableBannerLabels(Tag rows,boolean cartography){
        return read(rows,null,cartography,false,cartography)!=null;
    }
    /** A physical frame retains the exact existing banner names while
     * packing its map. Require a complete passive client projection;
     * the cartography-only absent-name normalization is not allowed. */
    static boolean writableFrameBannerLabels(Tag banners){
        return read(banners,null,true,false,false)!=null;
    }
    static Projection readLiteralBoundaryRows(Tag rows){
        if(!(rows instanceof ListTag list)||list.elements().size()!=MAX_LITERAL_BANNERS)return null;
        return read(rows,null,true,false,false,MAX_LITERAL_BANNERS);
    }
    private static Projection read(Tag bannerRows,Tag frameRows,boolean clientText,boolean partial,boolean absentName){
        return read(bannerRows,frameRows,clientText,partial,absentName,MAX_ROWS);
    }
    private static Projection read(Tag bannerRows,Tag frameRows,boolean clientText,boolean partial,boolean absentName,int limit){
        var banners=list(bannerRows);var frames=list(frameRows);
        int omittedBanners=0,omittedFrames=0,omittedNames=0;
        // Native optional list fields with the wrong physical kind retain
        // the other valid map fields and log a partial. Never interpret
        // their arbitrary tags as marker entries.
        if(banners==null){if(!partial)return null;banners=List.of();omittedBanners++;}
        if(frames==null){if(!partial)return null;frames=List.of();omittedFrames++;}
        if(banners.size()>limit||frames.size()>limit-banners.size())return null;
        if(banners.isEmpty()&&frames.isEmpty())return omittedBanners==0&&omittedFrames==0?EMPTY:
                new Projection(List.of(),omittedBanners,omittedFrames,0);
        var marks=new ArrayList<Mark>(banners.size()+frames.size());
        int labelUnits=0,labelWire=0;
        for(var raw:banners){
            var row=partial?BlockSavedText.unwrap(raw):raw;
            // This slice recognizes physical wrappers of unreadable
            // non-compound rows only, not a new valid compound shape.
            if(row!=raw&&row instanceof CompoundTag)return null;
            if(!(row instanceof CompoundTag box)){if(!partial)return null;omittedBanners++;continue;}
            var m=box.children();
            if(!Set.of("pos","color","name").containsAll(m.keySet()))return null;
            var position=m.get("pos");int[] p=pos(position);
            if(p==null){
                if(!partial||positionOverBound(position))return null;
                omittedBanners++;continue;
            }
            int color=0;
            // MapBanner's lenient optional dye defaults to white even
            // where the saved tag isn't a known dye name.
            if(m.get("color") instanceof StringTag dye){
                var stock=calcite.wire.ScalarItemStacks.DyeColor.fromSaved(dye.value());
                if(stock!=null)color=stock.ordinal();
            }
            Tag label=m.get("name");
            if(label!=null){
                var display=passiveLabel(label,clientText);
                if(display==null){
                    // MapBanner.lenient_name omits an invalid optional
                    // component without dropping its banner or logging a
                    // row error. Direct display or scoped cartography
                    // normalization admits only a definitely invalid
                    // bounded non-component shape. An unsupported
                    // compound/list might be a valid interactive component
                    // natively, so it must not be treated as absent here.
                    if(!absentName||!absentNativeName(label))return null;
                    label=null;omittedNames++;
                }else{
                    label=display.canonical();
                    labelUnits+=display.units();labelWire+=display.wire();
                    if(labelUnits>MAX_LABEL_UNITS||labelWire>MAX_LABEL_WIRE)return null;
                }
            }
            marks.add(new Mark("banner-"+p[0]+","+p[1]+","+p[2],BANNERS+color,p[0],p[2],180.0,Optional.ofNullable(label)));
        }
        for(var raw:frames){
            var row=partial?BlockSavedText.unwrap(raw):raw;
            // This slice recognizes physical wrappers of unreadable
            // non-compound rows only, not a new valid compound shape.
            if(row!=raw&&row instanceof CompoundTag)return null;
            if(!(row instanceof CompoundTag box)){if(!partial)return null;omittedFrames++;continue;}
            var m=box.children();var position=m.get("pos");int[] p=pos(position);
            Integer rot=numberInt(m.get("rotation")),id=numberInt(m.get("entity_id"));
            if(!Set.of("pos","rotation","entity_id").containsAll(m.keySet()))return null;
            if(p==null||rot==null||id==null){
                if(!partial||positionOverBound(position))return null;
                omittedFrames++;continue;
            }
            marks.add(new Mark("frame-"+id,FRAME,p[0],p[2],rot,Optional.empty()));
        }
        return new Projection(List.copyOf(marks),omittedBanners,omittedFrames,omittedNames);
    }
    static boolean absentNativeName(Tag tag){
        // Native Component.from_nbt supports strings, nonempty
        // component lists and component compounds; other physical
        // tags are not components. Keep a separate conservative
        // bound for any unused array, and reject nonfinite values.
        return switch(tag){
            case ByteTag b->true;
            case ShortTag n->true;
            case IntTag n->true;
            case LongTag n->true;
            case FloatTag n->Float.isFinite(n.value());
            case DoubleTag n->Double.isFinite(n.value());
            case ByteArrayTag a->a.value().length<=MAX_POSITION_VALUES;
            case IntArrayTag a->a.value().length<=MAX_POSITION_VALUES;
            case LongArrayTag a->a.value().length<=MAX_POSITION_VALUES;
            case ListTag a->a.elements().isEmpty();
            case null,default->false;
        };
    }
    private static boolean positionOverBound(Tag t){
        return switch(t){
            case IntArrayTag a->a.value().length>MAX_POSITION_VALUES;
            case ByteArrayTag a->a.value().length>MAX_POSITION_VALUES;
            case LongArrayTag a->a.value().length>MAX_POSITION_VALUES;
            case ListTag l->l.elements().size()>MAX_POSITION_VALUES;
            case null,default->false;
        };
    }
    /** Native Component.read_nbt single-element lists and literal
     * contents all describe the exact same no-style/no-sibling
     * component. The map's raw saved name remains unchanged: only
     * its semantic comparison with the already canonical actual
     * banner name uses this projection. Never unwrap arbitrary
     * compounds, evaluate a component or admit styles/extra fields. */
    static StringTag plainLiteralName(Tag raw){
        Tag current=raw;
        for(int depth=0;depth<16;depth++){
            if(current instanceof StringTag text)return text.value().length()<=MAX_ONE_LABEL?text:null;
            if(current instanceof CompoundTag box){
                var f=box.children();
                if(f.keySet().equals(Set.of("text"))||f.keySet().equals(Set.of("type","text"))&&
                        new StringTag("text").equals(f.get("type"))){
                    if(f.get("text") instanceof StringTag text&&text.value().length()<=MAX_ONE_LABEL)return text;
                }
                return null;
            }
            if(current instanceof ListTag list&&list.elements().size()==1){
                current=list.elements().getFirst(); // ordinary physical singleton, no heterogeneous wrapper
                continue;
            }
            return null;
        }
        return null;
    }
    private record Label(Tag canonical,int units,int wire){}
    /** Native decoration_name parses a saved component and sends its
     * Component.to_nbt, not the original compound. Share the existing
     * source-proved passive literal/style projection; no commands, selectors,
     * guest values or hover/click events can enter via this label. */
    private static Label passiveLabel(Tag raw,boolean clientText){
        if(raw instanceof StringTag text){
            int units=text.value().length();
            // The old literal path needs no encoded scratch buffer; three
            // bytes per UTF-16 code unit is a conservative modified UTF bound.
            return units>MAX_ONE_LABEL?null:new Label(raw,units,3+3*units);
        }
        int[] budget={MAX_NODES,MAX_ONE_LABEL,0};
        if(!bounded(raw,0,budget,clientText))return null;
        try{
            Tag label;
            if(budget[2]!=0)label=clientLabel(raw);
            else try{label=StockTeamText.canonical(raw);}
            catch(IllegalArgumentException unsupported){
                if(!clientText)throw unsupported;
                label=clientLabel(raw);
            }
            return new Label(label,MAX_ONE_LABEL-budget[1],NbtCodec.writeNetwork(label).length);
        }catch(IllegalArgumentException|UnsupportedOperationException|IOException unsupported){return null;}
    }
    private static boolean bounded(Tag tag,int depth,int[] budget,boolean numbers){
        if(depth>32||--budget[0]<0)return false;
        if(tag instanceof StringTag s)return (budget[1]-=s.value().length())>=0;
        // The old literal/style gate allows only byte 0/1. Other
        // numbers must occur in a checked client translation
        // argument or passive shadow color.
        if(tag instanceof ByteTag b&&(b.value()==0||b.value()==1))return true;
        if(numbers&&numericArgument(tag)){budget[2]=1;return true;}
        if(tag instanceof ListTag list){
            for(var child:list.elements())if(!bounded(child,depth+1,budget,numbers))return false;
            return true;
        }
        if(tag instanceof CompoundTag c){
            for(var e:c.children().entrySet()){
                if((budget[1]-=e.getKey().length())<0||!bounded(e.getValue(),depth+1,budget,numbers))return false;
            }
            return true;
        }
        return false;
    }
    private static final Set<String> STYLE=Set.of("color","shadow_color","bold","italic","underlined","strikethrough","obfuscated","font");
    private static final List<String> NATIVE_FIELDS=List.of("text","translate","fallback","with","keybind","extra",
            "color","shadow_color","bold","italic","underlined","strikethrough","obfuscated","font");

    /** Translations and key bindings are resolved only by the client. The
     * map owner sends their canonical passive components; no server-side
     * selector/score/NBT lookup, event, or guest text authority is installed.
     * The older durable LOCK copy keeps its original explicit gate. */
    private static Tag clientLabel(Tag raw){
        clientShape(raw);
        var projection=BlockSavedText.read(raw);
        if(projection.error()!=null||projection.tag()==null)throw new IllegalArgumentException("invalid saved map display text");
        clientShape(projection.tag());
        return clientFieldOrder(projection.tag());
    }
    private static void clientShape(Tag tag){
        if(tag instanceof StringTag)return;
        if(tag instanceof ListTag list){
            if(list.elements().isEmpty())throw new IllegalArgumentException("empty map display list");
            for(var entry:list.elements())clientShape(BlockSavedText.unwrap(entry));
            return;
        }
        if(!(tag instanceof CompoundTag box))throw new IllegalArgumentException("invalid map display component");
        var f=box.children();
        String kind=null,type=null;
        for(var key:List.of("text","translate","keybind"))if(f.containsKey(key)){
            if(kind!=null||!(f.get(key) instanceof StringTag))throw new IllegalArgumentException("ambiguous map display content");
            kind=key;type=key.equals("translate")?"translatable":key;
        }
        if(kind==null||(f.containsKey("type")&&!new StringTag(type).equals(f.get("type"))))
            throw new IllegalArgumentException("unsupported map display content");
        for(var entry:f.entrySet()){
            var key=entry.getKey();var value=entry.getValue();
            if(key.equals(kind)||key.equals("type"))continue;
            if(STYLE.contains(key)){
                boolean valid=switch(key){
                    case "color","font"->value instanceof StringTag;
                    case "shadow_color"->shadowColor(value);
                    default->value instanceof ByteTag b&&(b.value()==0||b.value()==1);
                };
                if(valid)continue;
            }else if(key.equals("extra")||kind.equals("translate")&&key.equals("with")){
                if(value instanceof ListTag list&&(!key.equals("extra")||!list.elements().isEmpty())){
                    for(var item:list.elements()){
                        var child=BlockSavedText.unwrap(item);
                        if(key.equals("with")&&numericArgument(child))continue;
                        clientShape(child);
                    }
                    continue;
                }
            }else if(kind.equals("translate")&&key.equals("fallback")&&value instanceof StringTag)continue;
            throw new IllegalArgumentException("unsupported map display field");
        }
    }
    /** Native nbt_color accepts a packed number or RGBA list. Keep
     * finite channels with scaled values in the supported int floor
     * interval so the shared saved component codec is exact. */
    private static boolean shadowColor(Tag tag){
        if(numericArgument(tag))return true;
        if(!(tag instanceof ListTag list)||list.elements().size()!=4)return false;
        for(var raw:list.elements()){
            float channel=switch(BlockSavedText.unwrap(raw)){
                case ByteTag n->n.value();case ShortTag n->n.value();case IntTag n->n.value();case LongTag n->n.value();
                case FloatTag n->n.value();case DoubleTag n->(float)n.value();
                default->Float.NaN;
            };
            double scaled=channel*255.0F;
            if(!Double.isFinite(scaled)||scaled<Integer.MIN_VALUE||scaled>Integer.MAX_VALUE)return false;
        }
        return true;
    }
    private static boolean numericArgument(Tag tag){
        return tag instanceof ByteTag||tag instanceof ShortTag||tag instanceof IntTag||tag instanceof LongTag||
                tag instanceof FloatTag f&&Float.isFinite(f.value())||tag instanceof DoubleTag d&&Double.isFinite(d.value());
    }
    /** Component.to_nbt: contents, siblings then style, preserving the
     * default Java hash table insertion order for colliding fields. */
    private static Tag clientFieldOrder(Tag tag){
        if(tag instanceof StringTag)return tag;
        var f=((CompoundTag)tag).children();
        var result=new HashMap<String,Tag>();
        for(var key:NATIVE_FIELDS){
            var value=f.get(key);if(value==null)continue;
            if(key.equals("with")||key.equals("extra")){
                var children=new ArrayList<Tag>();
                for(var item:((ListTag)value).elements()){
                    var child=BlockSavedText.unwrap(item);
                    children.add(key.equals("with")&&numericArgument(child)?child:clientFieldOrder(child));
                }
                value=BlockSavedText.list(children);
            }
            result.put(key,value);
        }
        return new CompoundTag(result);
    }
    private static List<Tag> list(Tag t){return t==null?List.of():t instanceof ListTag l?l.elements():null;}
    /** Native Codec.INT is Java Number.intValue, including low bits
     * of a long, truncate/clamp of a float or double. */
    private static Integer numberInt(Tag tag){
        return switch(tag){
            case ByteTag n->(int)n.value();case ShortTag n->(int)n.value();
            case IntTag n->n.value();case LongTag n->(int)n.value();
            case FloatTag n->(int)n.value();case DoubleTag n->(int)n.value();
            case null,default->null;
        };
    }
    private static boolean boundedPosition(int n){return n>=3&&n<=MAX_POSITION_VALUES;}
    /** BlockPos.CODEC's bounded partial: first three of more numeric
     * values, after validating every element of a number list. This
     * projection never rewrites the original physical position tag. */
    static int[] pos(Tag t){
        if(t instanceof IntArrayTag a){
            int[] p=a.value();return !boundedPosition(p.length)?null:p.length==3?p:Arrays.copyOf(p,3);
        }
        if(t instanceof ByteArrayTag a){
            var p=a.value();return boundedPosition(p.length)?new int[]{p[0],p[1],p[2]}:null;
        }
        if(t instanceof LongArrayTag a){
            var p=a.value();return boundedPosition(p.length)?new int[]{(int)p[0],(int)p[1],(int)p[2]}:null;
        }
        if(t instanceof ListTag list&&boundedPosition(list.elements().size())){
            int[] p=new int[3];int i=0;
            for(var value:list.elements()){
                Integer n=numberInt(StockMapScaling.savedNumericListElement(value));if(n==null)return null;
                if(i<3)p[i]=n;
                i++;
            }
            return p;
        }
        return null;
    }
}
