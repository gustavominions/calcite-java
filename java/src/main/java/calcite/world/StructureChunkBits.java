package calcite.world;

import java.util.HashMap;
import java.util.Map;

/** Native references.calx ChunkBitset (CAL-593), owned by one stock starts view.
 * Two 32-bit x rows are stored in each word of a 32x32 chunk region. */
final class StructureChunkBits {
    private final Map<Long,long[]> regions=new HashMap<>();
    private long cachedKey;
    private long[] cached;
    private boolean cachedKnown;
    private static long key(int x,int z){return (x&0xffffffffL)|((long)z<<32);}
    private long[] region(int x,int z){
        long key=key(x,z);
        if(!cachedKnown||cachedKey!=key){
            cachedKnown=true;cachedKey=key;cached=regions.get(key);
        }
        return cached;
    }
    void insert(int x,int z){
        var words=region(x>>5,z>>5);
        if(words==null){
            words=new long[16];regions.put(cachedKey,words);cached=words;
        }
        int bit=(x&31)+((z&31)<<5);
        words[bit>>>6]|=1L<<(bit&63);
    }
    boolean contains(int x,int z){
        var words=region(x>>5,z>>5);
        if(words==null)return false;
        int bit=(x&31)+((z&31)<<5);
        return (words[bit>>>6]&(1L<<(bit&63)))!=0;
    }
    void remove(int x,int z){
        var words=region(x>>5,z>>5);
        if(words!=null){
            int bit=(x&31)+((z&31)<<5);
            words[bit>>>6]&=~(1L<<(bit&63));
        }
    }
    boolean anyInBox(int minX,int maxX,int minZ,int maxZ){
        if(maxX<minX||maxZ<minZ||regions.isEmpty())return false;
        for(int rz=minZ>>5;rz<=maxZ>>5;rz++)for(int rx=minX>>5;rx<=maxX>>5;rx++){
            var words=region(rx,rz);
            if(words==null)continue;
            int x0=Math.max(0,minX-(rx<<5)),x1=Math.min(31,maxX-(rx<<5));
            int z0=Math.max(0,minZ-(rz<<5)),z1=Math.min(31,maxZ-(rz<<5));
            long mask=((1L<<(x1-x0+1))-1L)<<x0;
            for(int z=z0;z<=z1;z++)if((words[z>>>1]&(mask<<((z&1)<<5)))!=0)return true;
        }
        return false;
    }
    int regionCount(){return regions.size();}
}
