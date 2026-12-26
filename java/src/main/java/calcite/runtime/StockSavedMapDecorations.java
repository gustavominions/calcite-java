package calcite.runtime;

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
        return read(contents.banners(),contents.frames());
    }
    /** The locked saved-copy gate shares the same bounded passive label
     * projection, not a separate wider component parser. */
    static boolean copyableBannerLabels(Tag rows){return read(rows,null)!=null;}
    private static List<Mark> read(Tag bannerRows,Tag frameRows){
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
                var display=passiveLabel(label);if(display==null)return null;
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
    private static Label passiveLabel(Tag raw){
        if(raw instanceof StringTag text){
            int units=text.value().length();
            // The old literal path needs no encoded scratch buffer; three
            // bytes per UTF-16 code unit is a conservative modified UTF bound.
            return units>MAX_ONE_LABEL?null:new Label(raw,units,3+3*units);
        }
        int[] budget={MAX_NODES,MAX_ONE_LABEL};
        if(!bounded(raw,0,budget))return null;
        try{
            Tag label=StockTeamText.canonical(raw);
            return new Label(label,MAX_ONE_LABEL-budget[1],NbtCodec.writeNetwork(label).length);
        }catch(IllegalArgumentException|UnsupportedOperationException|IOException unsupported){return null;}
    }
    private static boolean bounded(Tag tag,int depth,int[] budget){
        if(depth>32||--budget[0]<0)return false;
        if(tag instanceof StringTag s)return (budget[1]-=s.value().length())>=0;
        // Only exact ordinary NBT boolean style flags on this visual path.
        if(tag instanceof ByteTag b)return b.value()==0||b.value()==1;
        if(tag instanceof ListTag list){
            for(var child:list.elements())if(!bounded(child,depth+1,budget))return false;
            return true;
        }
        if(tag instanceof CompoundTag c){
            for(var e:c.children().entrySet()){
                if((budget[1]-=e.getKey().length())<0||!bounded(e.getValue(),depth+1,budget))return false;
            }
            return true;
        }
        return false;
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
                Integer n=numberInt(value);if(n==null)return null;
                if(i<3)p[i]=n;
                i++;
            }
            return p;
        }
        return null;
    }
}
