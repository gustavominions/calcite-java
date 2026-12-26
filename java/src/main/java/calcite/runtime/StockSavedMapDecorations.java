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
    private static final int FRAME=1,BANNERS=10,MAX_ROWS=256,MAX_LABEL_UNITS=256*1024;
    private static final int MAX_LABEL_WIRE=3*MAX_LABEL_UNITS+8*MAX_ROWS,MAX_ONE_LABEL=16384,MAX_NODES=512,MAX_POSITION_VALUES=64;
    record Mark(String key,int kind,int x,int z,double yaw,Optional<Tag> name){}

    /** Null is an unsupported row or bound, not an empty map. */
    static List<Mark> read(StockMapScaling.SavedContents contents){
        return read(contents.banners(),contents.frames(),true);
    }
    /** The durable locked copy retains its existing bounded literal/style
     * admission; the expanded client-display types do not change it. */
    static boolean copyableBannerLabels(Tag rows){return read(rows,null,false)!=null;}
    private static List<Mark> read(Tag bannerRows,Tag frameRows,boolean clientText){
        var banners=list(bannerRows);var frames=list(frameRows);
        if(banners==null||frames==null||banners.size()>MAX_ROWS||frames.size()>MAX_ROWS-banners.size())return null;
        if(banners.isEmpty()&&frames.isEmpty())return List.of();
        var marks=new ArrayList<Mark>(banners.size()+frames.size());
        int labelUnits=0,labelWire=0;
        for(var row:banners){
            if(!(row instanceof CompoundTag box))return null;
            var m=box.children();
            if(!Set.of("pos","color","name").containsAll(m.keySet()))return null;
            int[] p=pos(m.get("pos"));if(p==null)return null;
            int color=0;
            // MapBanner's lenient optional dye defaults to white even
            // where the saved tag isn't a known dye name.
            if(m.get("color") instanceof StringTag dye){
                var stock=calcite.wire.ScalarItemStacks.DyeColor.fromSaved(dye.value());
                if(stock!=null)color=stock.ordinal();
            }
            Tag label=m.get("name");
            if(label!=null){
                var display=passiveLabel(label,clientText);if(display==null)return null;
                label=display.canonical();
                labelUnits+=display.units();labelWire+=display.wire();
                if(labelUnits>MAX_LABEL_UNITS||labelWire>MAX_LABEL_WIRE)return null;
            }
            marks.add(new Mark("banner-"+p[0]+","+p[1]+","+p[2],BANNERS+color,p[0],p[2],180.0,Optional.ofNullable(label)));
        }
        for(var row:frames){
            if(!(row instanceof CompoundTag box))return null;
            var m=box.children();int[] p=pos(m.get("pos"));
            Integer rot=numberInt(m.get("rotation")),id=numberInt(m.get("entity_id"));
            if(p==null||!m.keySet().equals(Set.of("pos","rotation","entity_id"))||rot==null||id==null)return null;
            marks.add(new Mark("frame-"+id,FRAME,p[0],p[2],rot,Optional.empty()));
        }
        return List.copyOf(marks);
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
        // numbers must occur in a checked client translation argument.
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
    private static final Set<String> STYLE=Set.of("color","bold","italic","underlined","strikethrough","obfuscated");
    private static final List<String> NATIVE_FIELDS=List.of("text","translate","fallback","with","keybind","extra",
            "color","bold","italic","underlined","strikethrough","obfuscated");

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
                if(key.equals("color")?value instanceof StringTag:value instanceof ByteTag b&&(b.value()==0||b.value()==1))continue;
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
    private static int[] pos(Tag t){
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
