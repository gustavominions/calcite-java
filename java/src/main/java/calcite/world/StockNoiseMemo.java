package calcite.world;

import java.util.LinkedHashMap;

/** Per-generator memo for pure pre-surface blocks, heights and aquifer marks.
 * Callers still run rules, biome searches, carving and decoration in their original order. */
final class StockNoiseMemo {
    private record Key(int x,int z,NoiseTerrain.Level level) {}
    private record Entry(NoiseTerrain.Chunk.Compact chunk,long bytes) {}
    record Snapshot(long hits,long misses,long bypassed,int entries,long bytes,long limit) {}

    private final String settings;
    private final long seed,limit;
    private final LinkedHashMap<Key,Entry> entries=new LinkedHashMap<>(64,.75f,true);
    private long hits,misses,bypassed,bytes;

    StockNoiseMemo(String settings,long seed,long limit) {
        if(limit<0) throw new IllegalArgumentException("negative stock noise memo budget");
        String name=ClimateRouter.qualified(settings);
        this.settings=name.startsWith("minecraft:")?name.substring(10):name;
        this.seed=seed; this.limit=limit;
    }

    static StockNoiseMemo bounded(String settings,long seed) {
        return new StockNoiseMemo(settings,seed,Math.min(64L<<20,Runtime.getRuntime().maxMemory()/16));
    }

    NoiseTerrain.Chunk chunk(NoiseTerrain terrain,int x,int z,NoiseTerrain.Level level,
            NoiseTerrain.DensityAdjustment adjustment,ClimateRouter.BlendAccess blend) {
        if(!terrain.matchesStock(settings,seed))
            throw new IllegalArgumentException("stock noise memo belongs to another generator");
        // Never memoize an input supplied by a structure, legacy snapshot, or retrogen.
        if(limit==0||adjustment!=null||blend!=null) {
            bypass();
            return terrain.chunk(x,z,level,adjustment,blend);
        }

        var key=new Key(x,z,level);
        var found=get(key);
        if(found!=null) return found.chunk().expand();

        // Keep no lock over terrain work. Concurrent misses may build independently;
        // either completed pure snapshot is safe to keep.
        var made=terrain.chunk(x,z,level,null,null);
        if(level.height()*512L<=limit) {
            var packed=made.compactStock();
            if(packed!=null) {
                long weight=packed.retainedBytes()+128;
                if(weight<=limit) keep(key,new Entry(packed,weight));
            }
        }
        return made;
    }

    private synchronized void bypass() { bypassed++; }

    private synchronized Entry get(Key key) {
        var entry=entries.get(key);
        if(entry==null) misses++; else hits++;
        return entry;
    }

    private synchronized void keep(Key key,Entry entry) {
        var old=entries.put(key,entry);
        bytes+=entry.bytes()-(old==null?0:old.bytes());
        var iterator=entries.values().iterator();
        while(bytes>limit) {
            bytes-=iterator.next().bytes();
            iterator.remove();
        }
    }

    synchronized Snapshot snapshot() {
        return new Snapshot(hits,misses,bypassed,entries.size(),bytes,limit);
    }
}
