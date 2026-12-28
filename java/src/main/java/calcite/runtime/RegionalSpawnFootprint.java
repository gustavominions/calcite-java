package calcite.runtime;

import calcite.world.ChunkPos;
import java.util.*;
import java.util.concurrent.*;

/** Detached near-player part of Level.spawning_chunks. Players in separated regions
 * project their 128-block strict horizontal disks independently; at the join overlapping
 * disks are unioned, not assigned exclusively by column owner. No RNG or mutable terrain. */
final class RegionalSpawnFootprint {
    record Near(int player,double x,double z){}
    private RegionLayout.Snapshot layout, checked;
    private final int dim;
    private List<Near> previous=List.of();
    private Mask saved;
    private record Cached(List<Near> players,Mask mask){}
    private Map<Long,Cached> regions=Map.of();
    RegionalSpawnFootprint(RegionLayout.Snapshot layout,int dim){this.layout=layout;this.dim=dim;}

    void relayout(RegionLayout.Snapshot current,int dimension){
        if(dim!=dimension)throw new IllegalArgumentException("regional footprint changed dimension");
        layout=current;
    }

    static final class Mask {
        // Each entry is one 16x16 chunk tile (four 64-bit words).
        private final HashMap<Long,long[]> tiles=new HashMap<>();
        private static long tile(int x,int z){return ((x>>4)&0xffffffffL)|((long)(z>>4)<<32);}
        boolean contains(int x,int z){
            var bits=tiles.get(tile(x,z));
            int n=((z&15)<<4)|(x&15);
            return bits!=null&&(bits[n>>6]&(1L<<(n&63)))!=0;
        }
        private void add(Near p){
            var center=ChunkPos.containing(p.x,p.z);
            // A center outside this 17x17 square is at least 136 blocks away on one axis.
            for(int x=center.x()-8;x<=center.x()+8;x++){
                double dx=x*16.0+8.0-p.x,xx=dx*dx;
                if(xx>=16384.0)continue;
                for(int z=center.z()-8;z<=center.z()+8;z++){
                    double dz=z*16.0+8.0-p.z;
                    if(xx+dz*dz>=16384.0)continue;
                    int n=((z&15)<<4)|(x&15);
                    tiles.computeIfAbsent(tile(x,z),k->new long[4])[n>>6]|=1L<<(n&63);
                }
            }
        }
        private void merge(Mask other){
            other.tiles.forEach((k,b)->{
                var a=tiles.get(k);
                if(a==null){tiles.put(k,b.clone());return;}
                for(int i=0;i<4;i++)a[i]|=b[i];
            });
        }
    }
    private void clear(){
        checked=null;saved=null;previous=List.of();regions=Map.of();
    }

    private static Cached build(List<Near> cut){
        var mask=new Mask();
        for(var p:cut)mask.add(p);
        return new Cached(cut,mask);
    }

    /** Sole caller owns the live level. A new barrier invalidates the owner check,
     * not the distance geometry. Retain each unchanged regional disk and never
     * dispatch work for a single changed region. No holder readiness is cached. */
    Mask snapshot(List<Near> near,Executor executor){
        if(saved!=null&&checked==layout&&previous.equals(near))return saved;
        var grouped=new TreeMap<Long,List<Near>>();
        if(!layout.playersApart(dim)){clear();return null;}
        for(var p:near){
            // Wider synthetic coordinates may not admit the signed block-to-chunk conversion.
            if(!(Math.abs(p.x)<=30_000_000&&Math.abs(p.z)<=30_000_000)){clear();return null;}
            var center=ChunkPos.containing(p.x,p.z);
            long region=layout.regionOfPlayer(p.player);
            if(region==RegionLayout.GLOBAL||layout.owner(dim,center.x(),center.z())!=region){clear();return null;}
            grouped.computeIfAbsent(region,k->new ArrayList<>()).add(p);
        }
        if(grouped.size()<2){clear();return null;}
        var next=new TreeMap<Long,Cached>();
        var changed=new TreeMap<Long,List<Near>>();
        grouped.forEach((id,players)->{
            players.sort(Comparator.comparingInt(Near::player));
            var cut=List.copyOf(players);var held=regions.get(id);
            if(held!=null&&held.players.equals(cut))next.put(id,held);
            else changed.put(id,cut);
        });
        if(changed.isEmpty()&&next.size()==regions.size()&&saved!=null){
            previous=List.copyOf(near);checked=layout;return saved;
        }
        if(changed.size()==1){
            // One dirty owner is cheaper to execute inline than to enqueue and wait.
            var entry=changed.firstEntry();
            next.put(entry.getKey(),build(entry.getValue()));
        }else if(changed.size()>1){
            int count=Math.min(changed.size(),Math.min(8,Math.max(2,Runtime.getRuntime().availableProcessors())));
            var lanes=new ArrayList<ArrayList<Map.Entry<Long,List<Near>>>>(count);
            for(int i=0;i<count;i++)lanes.add(new ArrayList<>());
            int n=0;for(var entry:changed.entrySet())lanes.get(n++%count).add(Map.entry(entry.getKey(),entry.getValue()));
            var jobs=new ArrayList<CompletableFuture<Map<Long,Cached>>>(count);
            for(var group:lanes){
                var lane=List.copyOf(group);
                jobs.add(CompletableFuture.supplyAsync(()->{
                    var result=new LinkedHashMap<Long,Cached>();
                    for(var entry:lane)result.put(entry.getKey(),build(entry.getValue()));
                    return result;
                },executor));
            }
            // Every task owns its private mask. Nothing is published before the join.
            CompletableFuture.allOf(jobs.toArray(CompletableFuture[]::new)).join();
            for(var job:jobs)next.putAll(job.join());
        }
        var result=new Mask();
        // Stable region-ID reduction; copying the first tile preserves all retained masks.
        for(var held:next.values())result.merge(held.mask);
        regions=next;previous=List.copyOf(near);checked=layout;saved=result;return result;
    }
}
