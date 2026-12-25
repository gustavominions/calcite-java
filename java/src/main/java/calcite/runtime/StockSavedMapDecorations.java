package calcite.runtime;

import calcite.wire.NbtCodec.*;
import java.util.*;

/**
 * The canonically saved stock banner/frame projection consumed by the actual
 * locked map owner. Saved frame IDs are only marker keys, never entity lookups.
 */
final class StockSavedMapDecorations {
    private StockSavedMapDecorations(){}
    private static final int FRAME=1,BANNERS=10,MAX_ROWS=256,MAX_LABEL_UNITS=256*1024;
    record Mark(String key,int kind,int x,int z,double yaw,Optional<Tag> name){}

    /** Null is an unsupported row or bound, not an empty map. */
    static List<Mark> read(StockMapScaling.SavedContents contents){
        var banners=list(contents.banners());var frames=list(contents.frames());
        if(banners==null||frames==null||banners.size()>MAX_ROWS||frames.size()>MAX_ROWS-banners.size())return null;
        if(banners.isEmpty()&&frames.isEmpty())return List.of();
        var marks=new ArrayList<Mark>(banners.size()+frames.size());
        int labelUnits=0;
        for(var row:banners){
            if(!(row instanceof CompoundTag box))return null;
            var m=box.children();
            if(!Set.of("pos","color","name").containsAll(m.keySet()))return null;
            int[] p=pos(m.get("pos"));if(p==null)return null;
            int color=0;
            if(m.containsKey("color")){
                if(!(m.get("color") instanceof StringTag dye))return null;
                var stock=calcite.wire.ScalarItemStacks.DyeColor.fromSaved(dye.value());
                if(stock==null)return null;color=stock.ordinal();
            }
            Tag label=m.get("name");
            // Bound the saved literal and total wire cost before building any packet.
            // Modified UTF uses at most three bytes per UTF-16 code unit.
            if(label!=null){
                if(!(label instanceof StringTag text)||text.value().length()>16384)return null;
                labelUnits+=text.value().length();if(labelUnits>MAX_LABEL_UNITS)return null;
            }
            marks.add(new Mark("banner-"+p[0]+","+p[1]+","+p[2],BANNERS+color,p[0],p[2],180.0,Optional.ofNullable(label)));
        }
        for(var row:frames){
            if(!(row instanceof CompoundTag box))return null;
            var m=box.children();int[] p=pos(m.get("pos"));
            if(p==null||!m.keySet().equals(Set.of("pos","rotation","entity_id"))||
                    !(m.get("rotation") instanceof IntTag rot)||!(m.get("entity_id") instanceof IntTag id))return null;
            marks.add(new Mark("frame-"+id.value(),FRAME,p[0],p[2],rot.value(),Optional.empty()));
        }
        return List.copyOf(marks);
    }
    private static List<Tag> list(Tag t){return t==null?List.of():t instanceof ListTag l?l.elements():null;}
    private static int[] pos(Tag t){
        if(!(t instanceof IntArrayTag a))return null;
        int[] p=a.value();return p.length==3?p:null;
    }
}
