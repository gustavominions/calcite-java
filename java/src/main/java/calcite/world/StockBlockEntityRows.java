package calcite.world;

import calcite.game.BlockPos;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.IntTag;
import calcite.wire.NbtCodec.ListTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.NbtCodec.Tag;
import java.util.Arrays;
import java.util.List;

/** The immutable document's ordinary saved block-entity position witness.
 * Native RestStore retains both a no-BE fact and an index of its own rest.
 * This document already has decoded tags: retain only compact position/row
 * words, never duplicate the row bodies or retain an earlier document. */
final class StockBlockEntityRows {
    private static final int ROW_BITS=12, ROW_MASK=(1<<ROW_BITS)-1;
    static final StockBlockEntityRows UNPROVEN=new StockBlockEntityRows(0,0,null,null);
    private static final StockBlockEntityRows EMPTY=new StockBlockEntityRows(0,0,List.of(),new long[0]);
    private final int chunkX,chunkZ;
    private final List<Tag> rows;
    private final long[] words;

    private StockBlockEntityRows(int chunkX,int chunkZ,List<Tag> rows,long[] words) {
        this.chunkX=chunkX;this.chunkZ=chunkZ;this.rows=rows;this.words=words;
    }

    static StockBlockEntityRows read(ChunkNbtDocument body) {
        var root=body.tag().children();
        if(body.sourceDataVersion()!=ChunkNbtDocument.DATA_VERSION_26_4_1
                ||!(root.get("status") instanceof StringTag status)||!status.value().equals("minecraft:full")
                ||!(root.get("DataVersion") instanceof IntTag version)||version.value()!=ChunkNbtDocument.DATA_VERSION_26_4_1
                ||!(root.get("xPos") instanceof IntTag cx)||!(root.get("zPos") instanceof IntTag cz)
                ||!(root.get("block_entities") instanceof ListTag list))return UNPROVEN;
        var rows=list.elements();
        if(rows.isEmpty())return EMPTY;
        // An unusually large or noncanonical list keeps the preexisting
        // exact scalar owner, including its first-row/unique-row semantics.
        if(list.elementType()!=10||rows.size()>ROW_MASK+1)return UNPROVEN;
        var registry=VanillaWorldRegistries.v26_4_1();
        var words=new long[rows.size()];
        for(int i=0;i<rows.size();i++){
            if(!(rows.get(i) instanceof CompoundTag row))return UNPROVEN;
            var data=row.children();
            if(!(data.get("x") instanceof IntTag x)||!(data.get("y") instanceof IntTag y)
                    ||!(data.get("z") instanceof IntTag z)||x.value()>>4!=cx.value()||z.value()>>4!=cz.value()
                    ||!(data.get("id") instanceof StringTag id)||!id.value().startsWith("minecraft:")
                    ||registry.blockEntityType(id.value())<0)return UNPROVEN;
            words[i]=key(x.value(),y.value(),z.value())<<ROW_BITS|i;
        }
        Arrays.sort(words);
        for(int i=1;i<words.length;i++)if(words[i-1]>>ROW_BITS==words[i]>>ROW_BITS)return UNPROVEN;
        return new StockBlockEntityRows(cx.value(),cz.value(),rows,words);
    }

    // All signed int y values fit; the low eight bits are exactly the
    // x/z nibble within the proved owning column, not global block-pos wrap.
    private static long key(int x,int y,int z){return (long)y<<8|(x&15)<<4|(z&15);}
    boolean owns(BlockPos position) {
        return this!=UNPROVEN&&(this==EMPTY||position.x()>>4==chunkX&&position.z()>>4==chunkZ);
    }
    CompoundTag at(BlockPos position) {
        if(this==EMPTY)return null;
        long key=key(position.x(),position.y(),position.z());
        int first=0,last=words.length;
        while(first<last){
            int mid=(first+last)>>>1;
            if(words[mid]>>ROW_BITS<key)first=mid+1;else last=mid;
        }
        return first<words.length&&words[first]>>ROW_BITS==key?(CompoundTag)rows.get((int)(words[first]&ROW_MASK)):null;
    }
}
