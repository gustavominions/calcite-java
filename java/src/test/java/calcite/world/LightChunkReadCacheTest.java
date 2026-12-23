package calcite.world;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
public final class LightChunkReadCacheTest {
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static Map<ChunkPos,WorldChunk> columns(){
        var m=new LinkedHashMap<ChunkPos,WorldChunk>();
        for(int z=-1;z<=1;z++)for(int x=-1;x<=1;x++){
            var c=new WorldChunk(-16,2,ChunkProperties.vanilla26_4_1());
            c.setBlock(1,-15,1,1);
            if(x==0&&z==0){c.setBlock(15,-2,8,9099);c.setBlock(1,1,1,4926);}
            m.put(new ChunkPos(x,z),c);
        }
        return m;
    }
    static WorldLighting light(Map<ChunkPos,WorldChunk> m,AtomicInteger reads,boolean fast){
        var l=new WorldLighting(-16,2,false,LightStates.vanilla26_4_1(),p->{reads.incrementAndGet();return m.get(p);},p->null,fast);
        for(var pos:m.keySet())l.initializeChunkSections(pos);
        l.runLightUpdates();
        return l;
    }
    static void equal(WorldLighting a,WorldLighting b,int n,int m){
        if(n!=m)throw new AssertionError("different drain count");
        for(int y=-2;y<2;y++)for(int z=-1;z<=1;z++)for(int x=-1;x<=1;x++){
            var at=new LightSectionTopology.Section(x,y,z);
            var first=a.dataForPacket(false,at);var second=b.dataForPacket(false,at);
            if(first.isPresent()!=second.isPresent()||first.isPresent()&&!Arrays.equals(first.orElseThrow().toBytes(),second.orElseThrow().toBytes()))
                throw new AssertionError("different light bytes "+at);
        }
    }
    public static void main(String[] args){
        var a=columns();var b=columns();var nr=new AtomicInteger();var cr=new AtomicInteger();
        var slow=light(a,nr,false);var fast=light(b,cr,true);
        nr.set(0);cr.set(0);slow.propagateChunk(CENTER);fast.propagateChunk(CENTER);
        equal(slow,fast,slow.runLightUpdates().drainedEntries(),fast.runLightUpdates().drainedEntries());
        int plain=nr.get(),cached=cr.get();
        if(cached>=plain)throw new AssertionError("no actual reduction of source lookups");
        // Swap the owning body between drains. The new block state must be observed,
        // not the prior reference, even when the exact same packed key is reused.
        for(var map:List.of(a,b)){
            var replacement=new WorldChunk(-16,2,ChunkProperties.vanilla26_4_1());
            replacement.setBlock(1,-15,1,1);replacement.setBlock(1,1,1,4926);
            map.put(CENTER,replacement);
        }
        var edited=new BlockPos(15,-2,8);
        slow.checkBlock(edited);fast.checkBlock(edited);
        equal(slow,fast,slow.runLightUpdates().drainedEntries(),fast.runLightUpdates().drainedEntries());
        System.out.println("actual source lookups "+plain+" -> "+cached+"; exact drain and replacement bytes");
    }
}
