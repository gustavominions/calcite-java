package calcite.world;

import java.util.*;

/** Native level_spikes and spike_tops, owned by one feature/world seed.
 * A stock chunk lookup never allocates or redraws the ten-pillar shuffle. */
final class EndSpikeLayout {
    record Spike(int x,int z,int radius,int height,boolean guarded) {
        Top top(){return new Top(x,z,radius);}
        long chunkKey(){return key(x>>4,z>>4);}
    }
    record Top(int x,int z,int radius) {}
    private final List<Spike> ordered;
    private final Map<Long,List<Spike>> byChunk;
    private EndSpikeLayout(List<Spike> spikes){
        this.ordered=List.copyOf(spikes);
        var groups=new HashMap<Long,ArrayList<Spike>>();
        for(var spike:ordered)groups.computeIfAbsent(spike.chunkKey(),ignored->new ArrayList<>()).add(spike);
        var frozen=new HashMap<Long,List<Spike>>();
        groups.forEach((chunk,members)->frozen.put(chunk,List.copyOf(members)));
        this.byChunk=Map.copyOf(frozen);
    }
    static EndSpikeLayout explicit(List<Spike> spikes){return new EndSpikeLayout(spikes);}
    static EndSpikeLayout of(long seed){
        long key=new WorldgenRandom.Legacy(seed).nextLong()&65535L;
        var r=new WorldgenRandom.Legacy(key);
        int[] order={0,1,2,3,4,5,6,7,8,9};
        for(int i=order.length;i>1;i--){
            int j=r.nextInt(i),v=order[j];order[j]=order[i-1];order[i-1]=v;
        }
        var spikes=new ArrayList<Spike>(10);
        for(int i=0;i<10;i++){
            int size=order[i];double angle=2.0*(-Math.PI+Math.PI/10.0*i);
            spikes.add(new Spike((int)Math.floor(42.0*Math.cos(angle)),(int)Math.floor(42.0*Math.sin(angle)),
                    2+size/3,76+size*3,size==1||size==2));
        }
        return new EndSpikeLayout(spikes);
    }
    List<Spike> ordered(){return ordered;}
    List<Top> tops(){return ordered.stream().map(Spike::top).toList();}
    List<Spike> atChunk(int x,int z){return byChunk.getOrDefault(key(x,z),List.of());}
    private static long key(int x,int z){return ((long)x<<32)|(z&0xffffffffL);}
}
