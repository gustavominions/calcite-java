package calcite.world;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

/** Worker-local history joins for the pure fresh, structure-free Overworld batch engine. */
final class OverworldBatchHistories {
    record Stats(int terrainVariants,int quartVariants,int terrainRefusals,int quartRefusals,int fallbacks,int anchorTerrainHits) {}
    private static final class Lane {
        final Set<ChunkPos> terrain,passes;
        final Map<ChunkPos,List<RuntimePalette>> retained=new HashMap<>();
        StockTerrainMemo.Leaves leaves;
        ClimateBiomeSource.History last;
        boolean refused;
        Lane(ChunkPos center, StockTerrainMemo.Leaves leaves, ClimateBiomeSource.History last) {
            var plan=FeatureDependencyPlan.passes(center,1);
            terrain=FeatureDependencyPlan.terrainFor(plan);
            passes=Set.copyOf(plan);
            this.leaves=leaves;
            this.last=last;
        }
    }
    private record TerrainTransition(StockTerrainMemo.Leaves after,boolean same) {}
    private record QuartKey(ChunkPos pos,ClimateBiomeSource.History before) {}
    private record QuartTransition(ClimateBiomeSource.History after,List<RuntimePalette> value) {}

    private final NoiseTerrain.Level level;
    private final Supplier<CarverTerrain> makeTerrain;
    private final List<CarverTerrain> workers=new ArrayList<>();
    private final ClimateBiomeSource.Resolver resolver;
    private StockTerrainMemo primedMemo;
    private final Map<ChunkPos,Lane> lanes=new LinkedHashMap<>();
    private final Map<QuartKey,QuartTransition> transitions=new HashMap<>();
    private final List<Lane> pass=new ArrayList<>();
    private final Map<ChunkPos,List<RuntimePalette>> passQuarts=new HashMap<>();
    private int terrainVariants,quartVariants,terrainRefusals,quartRefusals,anchorTerrainHits;

    OverworldBatchHistories(List<ChunkPos> centers,NoiseTerrain.Level level,CarverTerrain terrain,
                            Supplier<CarverTerrain> factory,ClimateBiomeSource.Resolver resolver) {
        this.level=level; this.makeTerrain=factory; workers.add(terrain); this.resolver=resolver;
        for(var c:centers) lanes.put(c,new Lane(c,terrain.history(),resolver.history()));
    }

    /** An independently delivered center already populated this exact source's transition memo. */
    void omitDeliveredAnchor(ChunkPos pos,StockTerrainMemo memo) {
        lanes.get(pos).refused=true; // no refusal counter: this center was deliberately computed first
        primedMemo=Objects.requireNonNull(memo);
    }

    void omitReusedAnchor(ChunkPos pos) {
        lanes.get(pos).refused=true; // independently completed lane, not a refusal
    }

    List<RuntimePalette> primeQuart(ChunkPos pos,ClimateBiomeSource.Resolver anchor) {
        var key=new QuartKey(pos,anchor.history());
        var q=anchor.quartPalettes(pos,level.minY(),level.height());
        if(transitions.putIfAbsent(key,new QuartTransition(anchor.history(),q))!=null)
            throw new IllegalStateException("anchor quart planned more than once");
        quartVariants++;
        return q;
    }

    // Restrict the global x/z traversal to each lane's own plan. Both original
    // leaves (surface and carver) are mandatory in the key. Each worker sees
    // a position at most once, so its carver-mask cache cannot replay a mask
    // from another history. Keep only one writable chunk per union position.
    FeatureRegion.Chunk terrain(ChunkPos pos) { return terrain(pos,null); }

    FeatureRegion.Chunk terrain(ChunkPos pos,AnchorTerrainWitness anchor) { return terrain(pos,anchor,null); }

    FeatureRegion.Chunk terrain(ChunkPos pos,AnchorTerrainWitness anchor,StockBasePrefetch.Body prefetched) {
        var variants=new HashMap<StockTerrainMemo.Leaves,TerrainTransition>();
        FeatureRegion.Chunk first=null;
        int generated=0;
        for(var lane:lanes.values()) {
            if(lane.refused||!lane.terrain.contains(pos)) continue;
            var variant=variants.get(lane.leaves);
            if(variant==null) {
                if(anchor!=null&&anchor.before.equals(lane.leaves)) {
                    // The same stock generator key (seed, setting, source identity,
                    // position, shape) and BOTH entering leaves. No duplicate
                    // expansion or generation; replay the exact anchor exits.
                    variant=new TerrainTransition(anchor.after,true);
                    anchorTerrainHits++;
                } else {
                    int i=generated++;
                    if(i==workers.size())workers.add(makeTerrain.get());
                    var w=workers.get(i);
                    w.restoreHistory(lane.leaves);
                    NoiseTerrain.Chunk base;
                    if(prefetched!=null) {
                        if(primedMemo!=null||anchor!=null)throw new IllegalStateException("unexpected base prefetch");
                        base=w.chunkWithFreshBase(pos.x(),pos.z(),level,prefetched);
                        prefetched=null; // Later distinct histories retain their exact ordinary fallback.
                    }else base=primedMemo==null?w.chunk(pos.x(),pos.z(),level):primedMemo.terrain(w,pos,level);
                    boolean same;
                    if(anchor!=null) {
                        // Different history must be generated and matched against
                        // the immutable BEFORE, never against mutated anchor blocks.
                        same=anchor.matches(base);
                    } else {
                        var chunk=FeatureRegion.Chunk.owned(base);
                        if(first==null)first=chunk;
                        same=sameBase(first,chunk);
                    }
                    variant=new TerrainTransition(w.history(),same);
                }
                variants.put(lane.leaves,variant);
                terrainVariants++;
            }
            lane.leaves=variant.after();
            if(!variant.same()) { lane.refused=true; terrainRefusals++; }
        }
        return first;
    }

    // Exact state IDs, both generation heights, and ordered fluid marks. The
    // remaining feature-column fields are derived or empty before decoration.
    static boolean sameBase(FeatureRegion.Chunk a,FeatureRegion.Chunk b) {
        return a==b || (Arrays.equals(a.blocks,b.blocks) && Arrays.equals(a.baseFloor,b.baseFloor)
                && Arrays.equals(a.baseSurface,b.baseSurface) && a.post.equals(b.post));
    }

    boolean beginPass(ChunkPos pos) {
        pass.clear(); passQuarts.clear();
        for(var lane:lanes.values()) if(!lane.refused&&lane.passes.contains(pos)) pass.add(lane);
        return !pass.isEmpty();
    }

    // Reproduce the exact first-read order, including zoom lookups outside
    // the nine explicitly scheduled columns. A lane's local cache hit never
    // advances its leaf. A shared transition hit always replays the exit leaf.
    List<RuntimePalette> quart(ChunkPos pos) { return joinedQuart(pos,null); }

    /** Replays a recorded anchor pass's first observations in this lane's canonical order. */
    void expectQuart(ChunkPos pos,List<RuntimePalette> value) {
        joinedQuart(pos,Objects.requireNonNull(value));
    }

    private List<RuntimePalette> joinedQuart(ChunkPos pos,List<RuntimePalette> expected) {
        var known=passQuarts.get(pos);
        if(known!=null) return known;
        List<RuntimePalette> first=expected;
        for(var lane:pass) {
            if(lane.refused) continue;
            var value=lane.retained.get(pos);
            if(value==null) {
                var key=new QuartKey(pos,lane.last);
                var variant=transitions.get(key);
                if(variant==null) {
                    resolver.restoreHistory(lane.last);
                    var q=resolver.quartPalettes(pos,level.minY(),level.height());
                    variant=new QuartTransition(resolver.history(),q);
                    transitions.put(key,variant);
                    quartVariants++;
                }
                lane.last=variant.after();
                value=variant.value();
                lane.retained.put(pos,value);
            }
            if(first==null) first=value;
            else if(!sameQuarts(first,value)) { lane.refused=true; quartRefusals++; }
        }
        passQuarts.put(pos,Objects.requireNonNull(first));
        return first;
    }

    static boolean sameQuarts(List<RuntimePalette> a,List<RuntimePalette> b) {
        if(a==b) return true;
        if(a.size()!=b.size()) return false;
        for(int s=0;s<a.size();s++) {
            var x=a.get(s); var y=b.get(s);
            if(x==y)continue;
            if(x.bits()==0&&y.bits()==0) {
                if(x.get(0)!=y.get(0))return false;
                continue;
            }
            for(int i=0;i<64;i++) if(x.get(i)!=y.get(i)) return false;
        }
        return true;
    }

    boolean refused(ChunkPos center) { return lanes.get(center).refused; }
    List<RuntimePalette> savedQuart(ChunkPos center,ChunkPos pos) {
        // Every output column was itself a required writer; it has already
        // read its nine neighboring quart columns. Never advance history here.
        return Objects.requireNonNull(lanes.get(center).retained.get(pos),"missing retained handoff quart");
    }
    Stats stats() {return new Stats(terrainVariants,quartVariants,terrainRefusals,quartRefusals,terrainRefusals+quartRefusals,anchorTerrainHits);}
    void release() {
        primedMemo=null;
        workers.clear(); transitions.clear(); pass.clear(); passQuarts.clear();
        for(var lane:lanes.values()) lane.retained.clear();
    }
}
