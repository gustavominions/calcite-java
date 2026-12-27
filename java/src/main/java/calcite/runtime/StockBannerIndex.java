package calcite.runtime;

import calcite.wire.NbtCodec.*;
import java.util.*;

/**
 * Immutable receipt of the native saved banner JavaHashMap. The table's
 * capacity is live state, not an NBT field: native pack enumerates bins,
 * native removal does not shrink them, and native cold read starts fresh.
 * The retained tree receipt stores the actual native links and colors,
 * never reconstructing a live red-black tree from packed order.
 */
record StockBannerIndex(int capacity,List<CompoundTag> rows,List<TreeBin> trees,Map<String,CompoundTag> byKey) {
    StockBannerIndex(int capacity,List<CompoundTag> rows,List<TreeBin> trees){this(capacity,rows,trees,null);}
    record TreeNode(String key,String parent,String left,String right,boolean red){}
    record TreeBin(int bucket,List<TreeNode> nodes){
        TreeBin {nodes=List.copyOf(nodes);}
    }
    private static final int MAX=StockSavedMapDecorations.MAX_LITERAL_BANNERS;
    private static final StockBannerIndex EMPTY=new StockBannerIndex(0,List.of(),List.of());
    StockBannerIndex {
        rows=List.copyOf(rows);trees=List.copyOf(trees);
        if(capacity!=0&&(capacity<16||capacity>512||Integer.bitCount(capacity)!=1)||
                rows.size()>MAX||rows.size()>capacity*3/4)throw new IllegalArgumentException("banner table capacity");
        var values=new HashMap<String,CompoundTag>();int previous=-1;
        for(var row:rows){
            var key=key(row);if(key==null||values.put(key,row)!=null)throw new IllegalArgumentException("banner table key");
            int bin=bin(key,capacity);
            if(bin<previous)throw new IllegalArgumentException("banner table order");
            previous=bin;
        }
        // Derived immutable lookup only. Packing/structural receipt
        // still use the actual native bin chain and tree links.
        byKey=Map.copyOf(values);
    }
    static String key(CompoundTag row){
        if(!(row.children().get("pos") instanceof IntArrayTag at))return null;
        int[] p=at.value();return p.length==3?"banner-"+p[0]+","+p[1]+","+p[2]:null;
    }
    private static int bin(String key,int capacity){int h=key.hashCode();return (h^(h>>>16))&(capacity-1);}
    boolean listOnly(){return trees.isEmpty();}
    /** Native default-table cold read in raw NBT order, last duplicate
     * wins without moving the key. Build the exact source table in
     * this one transaction and freeze the actual tree structure. */
    static StockBannerIndex read(Tag raw){
        if(raw==null)return EMPTY;
        if(!(raw instanceof ListTag list)||list.elements().size()>MAX)return null;
        var table=new StockBannerTreeTable();
        for(var entry:list.elements()){
            if(!(entry instanceof CompoundTag row)||!table.put(row))return null;
        }
        return table.freeze();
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
        return byKey.equals(values);
    }
    Tag pack(){return rows.isEmpty()?null:new ListTag(10,List.copyOf(rows));}
    CompoundTag get(String key){return byKey.get(key);}
    StockBannerIndex put(CompoundTag row){
        var table=new StockBannerTreeTable(this);
        return table.put(row)?table.freeze():null;
    }
    StockBannerIndex remove(Set<String> keys){
        if(keys.isEmpty())return this;
        // An unordered multi-key request cannot prove tree history.
        if(!listOnly()&&keys.size()!=1)return null;
        return removeOrdered(List.copyOf(keys));
    }
    /** Native check_banners collects one physical column's keys in
     * current bin-chain order, then removes them in that exact order. */
    StockBannerIndex removeOrdered(List<String> keys){
        if(keys.isEmpty())return this;
        var table=new StockBannerTreeTable(this);
        for(var key:keys)if(!table.remove(key))return null;
        return table.freeze();
    }
}
