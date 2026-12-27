package calcite.runtime;

import calcite.wire.NbtCodec.*;
import java.util.*;

/** Immutable independent native frame position index receipt. The
 * same pinned marker table engine operates on the actual ASCII
 * frame-x,y,z keys, with the existing separate 256-row bound.
 * No receipt field is serialized; cold read rebuilds from raw order. */
record StockFrameIndex(int capacity,List<CompoundTag> rows,List<StockBannerIndex.TreeBin> trees,Map<String,CompoundTag> byKey) {
    StockFrameIndex(int capacity,List<CompoundTag> rows,List<StockBannerIndex.TreeBin> trees){this(capacity,rows,trees,null);}
    private static final int MAX=StockSavedMapDecorations.MAX_ROWS;
    private static final StockFrameIndex EMPTY=new StockFrameIndex(0,List.of(),List.of());
    StockFrameIndex {
        rows=List.copyOf(rows);trees=List.copyOf(trees);
        if(capacity!=0&&(capacity<16||capacity>512||Integer.bitCount(capacity)!=1)||
                rows.size()>MAX||rows.size()>capacity*3/4)throw new IllegalArgumentException("frame table capacity");
        var values=new HashMap<String,CompoundTag>();int previous=-1;
        for(var row:rows){
            String key=key(row);if(key==null||values.put(key,row)!=null)throw new IllegalArgumentException("frame table key");
            int h=key.hashCode(),bin=(h^(h>>>16))&(capacity-1);
            if(bin<previous)throw new IllegalArgumentException("frame table order");
            previous=bin;
        }
        // Derived immutable lookup only. Packing/structural receipt
        // still use the actual native bin chain and tree links.
        byKey=Map.copyOf(values);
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
        return byKey.equals(values);
    }
    Tag pack(){return rows.isEmpty()?null:new ListTag(10,List.copyOf(rows));}
    CompoundTag get(String key){return byKey.get(key);}
    StockFrameIndex put(CompoundTag row){
        var table=new StockBannerTreeTable(this);
        return table.put(row)?table.freezeFrames():null;
    }
}
