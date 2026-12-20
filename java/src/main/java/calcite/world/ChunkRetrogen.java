package calcite.world;

import calcite.wire.NbtCodec.ByteTag;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.LongArrayTag;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;
import java.util.Map;

/** A detached legacy protochunk, preserving saved blocks above the below-zero upgrade range. */
public final class ChunkRetrogen {
    private static final int AIR=SurfaceAssets.state("minecraft:air"), BEDROCK=SurfaceAssets.state("minecraft:bedrock"),
            DEEPSLATE=SurfaceAssets.state("minecraft:deepslate");
    private static final ChunkProperties PROPERTIES=ChunkProperties.vanilla26_4_1();
    private static final int SURFACE=WorldChunk.Heightmap.WORLD_SURFACE.mask(), FLOOR=WorldChunk.Heightmap.OCEAN_FLOOR.mask();
    private final NoiseTerrain.Level level;
    private final int[] original;
    private final BitSet holes;

    private ChunkRetrogen(NoiseTerrain.Level level,int[] original,BitSet holes) {
        this.level=level; this.original=original; this.holes=holes;
    }

    /** Read a saved below-zero retrogen chunk without discarding its existing block states. */
    public static ChunkRetrogen read(ChunkNbtDocument document,NoiseTerrain.Level level) {
        if(!(document.tag().children().get("retrogen") instanceof CompoundTag retro)
                ||!(retro.children().get("has_below_zero_retrogen") instanceof ByteTag flag)||flag.value()==0)
            throw new IllegalArgumentException("chunk does not contain below-zero retrogen");
        int[] blocks=SavedTerrainColumns.blocks(document,level);
        var missing=retro.children().get("missing_bedrock");
        if(missing!=null&&!(missing instanceof LongArrayTag))
            throw new IllegalArgumentException("missing_bedrock must be a long array");
        var holes=missing instanceof LongArrayTag words?BitSet.valueOf(words.value()):new BitSet();
        if(holes.length()>256) throw new IllegalArgumentException("missing_bedrock exceeds chunk columns");
        return new ChunkRetrogen(level,blocks,holes);
    }

    static ChunkRetrogen read(Object value,NoiseTerrain.Level level) {
        if(!(value instanceof Map<?,?> map)) throw new IllegalArgumentException("`retrogen` must be an object");
        int[] data=new int[256*level.height()];
        Arrays.fill(data,AIR);
        var layers=array(map.get("layers"),"`retrogen.layers`");
        for(int i=0;i<layers.size();i++) {
            String key="`retrogen.layers`["+i+"]";
            var row=fields(layers.get(i),key,3,"[from_y, to_y, block]");
            int from=number(row,0,key),to=number(row,1,key),id=state(row.get(2),key);
            if(from>to) continue;
            if(from<level.minY()||to>=level.topExclusive()) throw new IllegalArgumentException(key+": y must be inside the level");
            Arrays.fill(data,(from-level.minY())*256,(to+1-level.minY())*256,id);
        }
        var blocks=array(map.get("blocks"),"`retrogen.blocks`");
        for(int i=0;i<blocks.size();i++) {
            String key="`retrogen.blocks`["+i+"]";
            var row=fields(blocks.get(i),key,4,"[x, y, z, block]");
            int x=number(row,0,key)&15,y=number(row,1,key),z=number(row,2,key)&15;
            if(y<level.minY()||y>=level.topExclusive()) throw new IllegalArgumentException(key+": y must be inside the level");
            data[((y-level.minY())<<8)|(z<<4)|x]=state(row.get(3),key);
        }
        var holes=new BitSet(256);
        var cols=array(map.get("missing_bedrock"),"`retrogen.missing_bedrock`");
        for(int i=0;i<cols.size();i++) {
            String key="`retrogen.missing_bedrock`["+i+"]";
            var xy=fields(cols.get(i),key,2,"[x, z]");
            holes.set(((number(xy,1,key)&15)<<4)|(number(xy,0,key)&15));
        }
        return new ChunkRetrogen(level,data,holes);
    }

    NoiseTerrain.Chunk apply(NoiseTerrain.Level requested,NoiseTerrain.Chunk generated) {
        if(!level.equals(requested)) throw new IllegalArgumentException("saved chunk and destination height differ");
        int[] blocks=original.clone(),floor=new int[256],surface=new int[256];
        Arrays.fill(floor,level.minY()); Arrays.fill(surface,level.minY());
        int low=Math.max(generated.level().minY(),level.minY()),high=Math.min(generated.level().topExclusive(),level.topExclusive());
        for(int y=low;y<high;y++) for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
            int column=(z<<4)|x;
            blocks[((y-level.minY())<<8)|column]=generated.state(x,y,z);
        }
        for(int y=Math.max(0,level.minY());y<Math.min(5,level.topExclusive());y++) {
            int start=(y-level.minY())*256;
            for(int j=start;j<start+256;j++) if(blocks[j]==BEDROCK) blocks[j]=DEEPSLATE;
        }
        // The saved mask applies to the fixed upgrade accessor, even if the generated
        // noise shape covered a smaller range.
        for(int y=Math.max(-64,level.minY());y<Math.min(0,level.topExclusive());y++) {
            int start=(y-level.minY())*256;
            for(int column=holes.nextSetBit(0);column>=0;column=holes.nextSetBit(column+1))
                blocks[start+column]=AIR;
        }
        var marks=new ArrayList<List<Integer>>();
        for(int section=0;section<level.height()/16;section++) {
            int y=level.minY()+section*16;
            if(y>=low&&y<high) {
                // Applying the bedrock mask changes block states without clearing the
                // protochunk's existing post-processing entries.
                marks.add(generated.fluidUpdates(y>>4));
            } else marks.add(List.of());
            int start=section*4096,end=start+4096;
            boolean empty=true;
            for(int j=start;j<end&&empty;j++) empty=PROPERTIES.air(blocks[j]);
            if(empty) Arrays.fill(blocks,start,end,AIR);
        }
        for(int column=0;column<256;column++) for(int y=level.topExclusive()-1;y>=level.minY();y--) {
            int id=blocks[((y-level.minY())<<8)|column];
            if(surface[column]==level.minY()&&PROPERTIES.height(id,SURFACE)) surface[column]=y+1;
            if(floor[column]==level.minY()&&PROPERTIES.height(id,FLOOR)) floor[column]=y+1;
            if(surface[column]!=level.minY()&&floor[column]!=level.minY()) break;
        }
        return new NoiseTerrain.Chunk(level,blocks,floor,surface,List.copyOf(marks));
    }

    private static List<?> array(Object value,String key) {
        if(value instanceof List<?> list) return list;
        throw new IllegalArgumentException(key+" must be an array");
    }

    private static List<?> fields(Object value,String key,int n,String form) {
        if(value instanceof List<?> list&&list.size()==n) return list;
        throw new IllegalArgumentException(key+" must be "+form);
    }

    private static int number(List<?> row,int field,String key) {
        try { return SurfaceAssets.i(row.get(field)); }
        catch(IllegalArgumentException bad) { throw new IllegalArgumentException(key+"["+field+"] must be an int"); }
    }

    private static int state(Object value,String key) {
        if(!(value instanceof String text)) throw new IllegalArgumentException(key+": a block must be a string");
        try { return SurfaceAssets.state(text); }
        catch(IllegalArgumentException bad) { throw new IllegalArgumentException(key+": no block `"+text+"`"); }
    }
}
