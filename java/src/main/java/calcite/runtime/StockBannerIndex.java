package calcite.runtime;

import calcite.wire.NbtCodec.*;
import java.util.*;

/**
 * Immutable receipt of the native saved banner JavaHashMap. The table's
 * capacity is live state, not an NBT field: native pack enumerates bins,
 * native removal does not shrink them, and native cold read starts fresh.
 * The admitted list-only operations match the pinned native resize/split
 * runtime, including collision-driven 16/32-bin growth, and refuse
 * an insertion which would actually enter a tree bin.
 */
record StockBannerIndex(int capacity,List<CompoundTag> rows) {
    private static final int MAX=StockSavedMapDecorations.MAX_LITERAL_BANNERS;
    private static final StockBannerIndex EMPTY=new StockBannerIndex(0,List.of());
    StockBannerIndex {
        rows=List.copyOf(rows);
        if(capacity!=0&&(capacity<16||capacity>512||Integer.bitCount(capacity)!=1)||
                rows.size()>MAX||rows.size()>capacity*3/4)throw new IllegalArgumentException("banner table capacity");
        var seen=new HashSet<String>();int previous=-1;
        for(var row:rows){
            var key=key(row);if(key==null||!seen.add(key))throw new IllegalArgumentException("banner table key");
            int bin=bin(key,capacity);
            if(bin<previous)throw new IllegalArgumentException("banner table order");
            previous=bin;
        }
    }
    static String key(CompoundTag row){
        if(!(row.children().get("pos") instanceof IntArrayTag at))return null;
        int[] p=at.value();return p.length==3?"banner-"+p[0]+","+p[1]+","+p[2]:null;
    }
    private static int bin(String key,int capacity){int h=key.hashCode();return (h^(h>>>16))&(capacity-1);}
    /** Native default-table cold read in raw NBT order, last duplicate
     * wins without moving the key. Both threshold and collision-driven
     * list splits retain the precise native previous chain order. */
    static StockBannerIndex read(Tag raw){
        if(raw==null)return EMPTY;
        if(!(raw instanceof ListTag list)||list.elements().size()>MAX)return null;
        var table=EMPTY;
        for(var entry:list.elements()){
            if(!(entry instanceof CompoundTag row))return null;
            table=table.put(row);
            if(table==null)return null;
        }
        return table;
    }
    /** The encoded raw rows and the live table enumerate the same
     * last-wins values. The raw order itself may be distinct. */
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
    /** The retained packed list contains each native bin chain,
     * in actual bin order. Append a new key to its actual bin's tail.
     * A ninth collision below 64 bins calls native treeify_bin, which
     * instead doubles the table. This may leave a chain longer than
     * eight after the split; rebuilding via ordinary HashMap.put on
     * that retained capacity would prematurely treeify it. Keep its
     * explicit list order and reject only a genuine tree transition. */
    StockBannerIndex put(CompoundTag row){
        String key=key(row);if(key==null)return null;
        int cap=capacity==0?16:capacity;
        int target=bin(key,cap),at=0,depth=0;
        for(int i=0;i<rows.size();i++){
            var old=rows.get(i);String oldKey=key(old);
            if(oldKey.equals(key)){
                var next=new ArrayList<>(rows);next.set(i,row);
                return new StockBannerIndex(cap,next);
            }
            int bucket=bin(oldKey,cap);
            if(bucket<=target)at=i+1;
            if(bucket==target)depth++;
        }
        if(rows.size()>=MAX||depth>=8&&cap>=64)return null;
        var next=new ArrayList<>(rows);next.add(at,row);
        if(depth>=8){
            cap*=2;split(next,cap);
        }
        // Native put invokes collision growth before it increments
        // len and checks the ordinary three-quarter load threshold.
        if(next.size()>cap*3/4){
            cap*=2;split(next,cap);
        }
        return new StockBannerIndex(cap,next);
    }
    private static void split(List<CompoundTag> rows,int cap){
        // Doubling never merges two old bins. A stable ordering by
        // the new bin retains the old chain order within both halves,
        // exactly as the native list split.
        rows.sort(Comparator.comparingInt(row->bin(key(row),cap)));
    }
    StockBannerIndex remove(Set<String> keys){
        if(keys.isEmpty())return this;
        var kept=new ArrayList<CompoundTag>();int found=0;
        for(var row:rows){if(keys.contains(key(row)))found++;else kept.add(row);}
        if(found!=keys.size())return null;
        // Deletion does not resize or reorder the native list bins.
        return new StockBannerIndex(capacity,kept);
    }
}
