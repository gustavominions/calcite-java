package calcite.runtime;

import calcite.wire.NbtCodec.*;
import java.util.*;

/**
 * Immutable receipt of the native saved banner JavaHashMap. The table's
 * capacity is live state, not an NBT field: native pack enumerates bins,
 * native removal does not shrink them, and native cold read starts fresh.
 * The admitted list-only operations match the pinned native resize/split
 * runtime and reject a ninth collision before native treeification.
 */
record StockBannerIndex(int capacity,List<CompoundTag> rows) {
    private static final int MAX=StockSavedMapDecorations.MAX_ROWS;
    private static final StockBannerIndex EMPTY=new StockBannerIndex(0,List.of());
    StockBannerIndex {
        rows=List.copyOf(rows);
        if(capacity!=0&&(capacity<16||capacity>512||Integer.bitCount(capacity)!=1)||
                rows.size()>MAX||rows.size()>capacity*3/4)throw new IllegalArgumentException("banner table capacity");
    }
    static String key(CompoundTag row){
        if(!(row.children().get("pos") instanceof IntArrayTag at))return null;
        int[] p=at.value();return p.length==3?"banner-"+p[0]+","+p[1]+","+p[2]:null;
    }
    private static int bin(String key,int capacity){int h=key.hashCode();return (h^(h>>>16))&(capacity-1);}
    private static int[] counts(Set<String> keys,int capacity){
        int[] bins=new int[capacity];for(var key:keys)bins[bin(key,capacity)]++;return bins;
    }
    /** Native default-table cold read in raw NBT order, last duplicate
     * wins without moving the key. Prove the actual incoming bin before
     * each insert, including every pre-resize table. */
    static StockBannerIndex read(Tag raw){
        if(raw==null)return EMPTY;
        if(!(raw instanceof ListTag list)||list.elements().size()>MAX)return null;
        var table=new HashMap<String,CompoundTag>();int capacity=0;
        int[] bins=null;
        for(var entry:list.elements()){
            if(!(entry instanceof CompoundTag row))return null;
            String key=key(row);if(key==null)return null;
            if(!table.containsKey(key)){
                if(capacity==0){capacity=16;bins=new int[16];}
                if(++bins[bin(key,capacity)]>8)return null;
            }
            table.put(key,row);
            if(table.size()>capacity*3/4){capacity*=2;bins=counts(table.keySet(),capacity);}
        }
        return new StockBannerIndex(capacity,List.copyOf(table.values()));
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
    /** Rehydrate the retained table, never the fresh size-derived default.
     * Existing packed bin order reconstructs each exact chain. All
     * admitted bins are lists; no tree shape or early resize is invented. */
    StockBannerIndex put(CompoundTag row){
        String key=key(row);if(key==null)return null;
        int cap=capacity==0?16:capacity;
        var table=new HashMap<String,CompoundTag>(cap);
        for(var old:rows)table.put(key(old),old);
        if(!List.copyOf(table.values()).equals(rows))throw new IllegalStateException("lost live banner table order");
        if(!table.containsKey(key)){
            if(table.size()>=MAX)return null;
            int depth=counts(table.keySet(),cap)[bin(key,cap)];
            if(depth>=8)return null;
        }
        table.put(key,row);
        if(table.size()>cap*3/4)cap*=2;
        return new StockBannerIndex(cap,List.copyOf(table.values()));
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
