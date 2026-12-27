package calcite.runtime;

import calcite.wire.NbtCodec.*;
import java.util.*;

/** Immutable independent native frame position index receipt. The
 * same pinned marker table engine operates on the actual ASCII
 * frame-x,y,z keys, with the existing separate 256-row bound.
 * No receipt field is serialized; cold read rebuilds from raw order. */
record StockFrameIndex(int capacity,List<CompoundTag> rows,List<StockBannerIndex.TreeBin> trees) {
    private static final int MAX=StockSavedMapDecorations.MAX_ROWS;
    private static final StockFrameIndex EMPTY=new StockFrameIndex(0,List.of(),List.of());
    StockFrameIndex {
        rows=List.copyOf(rows);trees=List.copyOf(trees);
        if(capacity!=0&&(capacity<16||capacity>512||Integer.bitCount(capacity)!=1)||
                rows.size()>MAX||rows.size()>capacity*3/4)throw new IllegalArgumentException("frame table capacity");
        var seen=new HashSet<String>();int previous=-1;
        for(var row:rows){
            String key=key(row);if(key==null||!seen.add(key))throw new IllegalArgumentException("frame table key");
            int h=key.hashCode(),bin=(h^(h>>>16))&(capacity-1);
            if(bin<previous)throw new IllegalArgumentException("frame table order");
            previous=bin;
        }
    }
    static String key(CompoundTag row){
        if(!(row.children().get("pos") instanceof IntArrayTag at))return null;
        int[] p=at.value();return p.length==3?"frame-"+p[0]+","+p[1]+","+p[2]:null;
    }
    boolean listOnly(){return trees.isEmpty();}
    static StockFrameIndex read(Tag raw){
        if(raw==null)return EMPTY;
        if(!(raw instanceof ListTag list)||list.elements().size()>MAX)return null;
        var table=StockBannerTreeTable.frames();
        for(var entry:list.elements()){
            if(!(entry instanceof CompoundTag row)||!table.put(row))return null;
        }
        return table.freezeFrames();
    }
    boolean matches(Tag raw){
        if(raw==null)return rows.isEmpty();
        if(!(raw instanceof ListTag list)||list.elements().size()>MAX)return false;
        var values=new HashMap<String,CompoundTag>();
        for(var entry:list.elements()){
            if(!(entry instanceof CompoundTag row))return false;
            String key=key(row);if(key==null)return false;values.put(key,row);
        }
        if(values.size()!=rows.size())return false;
        for(var row:rows)if(!row.equals(values.get(key(row))))return false;
        return true;
    }
    Tag pack(){return rows.isEmpty()?null:new ListTag(10,List.copyOf(rows));}
    CompoundTag get(String key){
        for(var row:rows)if(key.equals(key(row)))return row;return null;
    }
    /** Reservation order and actual due-callback order may differ.
     * At capacity >=64 the only future resize is the native load
     * threshold. A current tree with >6 *existing* members in one
     * eventual split bin survives every intermediate split, regardless
     * of pending insertion order. Otherwise a reservation could leave
     * the map in an unproved list-only source after a native untreeify. */
    boolean canGrowTree(int prospectiveRows){
        if(listOnly()||prospectiveRows>MAX||prospectiveRows<=rows.size())return false;
        int bins=capacity;
        while(prospectiveRows>bins*3/4)bins*=2;
        if(bins==capacity)return true;
        for(var tree:trees){
            var counts=new int[bins];
            for(var n:tree.nodes()){
                int h=n.key().hashCode();int b=(h^(h>>>16))&(bins-1);
                if(++counts[b]>6)return true; // native split's UNTREEIFY_THRESHOLD
            }
        }
        return false;
    }
    StockFrameIndex put(CompoundTag row){
        var table=new StockBannerTreeTable(this);
        return table.put(row)?table.freezeFrames():null;
    }
}
