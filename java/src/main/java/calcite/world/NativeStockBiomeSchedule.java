package calcite.world;

// Calcite worldgen/scheduler.calx::need, expand, complete, needs_into and next
// (MIT). Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The native single-worker cold Generator.full order with bounded existing ring waits.
 * PEEK readiness here is purely mathematical: the caller has admitted a
 * detached fresh cut or supplied the exact canonical retained seed set. No extra
 * storage read, holder, demand or ticket is acquired.
 * STARTS are empty markers only for the structure-free owner; the
 * structured owner executes each actual admitted block. BIOMES are
 * complete aligned tables, including the pure
 * halo beyond the existing TERRAIN set. No new terrain/decor jobs are admitted.
 */
final class NativeStockBiomeSchedule {
    enum Kind { FINISH, DECORATE, TERRAIN, BIOMES, STARTS, PEEK, RING, READ }
    record Job(Kind kind,ChunkPos pos,int ringIndex){
        Job(Kind kind,ChunkPos pos){this(kind,pos,-1);}
    }
    private static final int LIMIT=30_000_000>>4;
    private static final int MAX_NODES=16384;
    private static final class Node {
        final Job job;
        final ArrayList<Node> dependents=new ArrayList<>();
        int missing;
        boolean done;
        Node(Job job){this.job=job;}
    }
    private final Map<Job,Node> nodes=new HashMap<>();
    private final Set<ChunkPos> peeked=new HashSet<>();
    private final List<ArrayDeque<Node>> queues=new ArrayList<>();

    private final StructurePlacements.RingStages rings;
    private final Set<ChunkPos> retained;
    private NativeStockBiomeSchedule(StructurePlacements.RingStages rings,Set<ChunkPos> retained){
        this.retained=Set.copyOf(retained);
        this.rings=rings;
        for(var ignored:Kind.values())queues.add(new ArrayDeque<>());
    }

    static List<Job> plan(ChunkPos center,List<ChunkPos> terrain,List<ChunkPos> decorate){
        return plan(center,terrain,decorate,null);
    }
    static List<Job> plan(ChunkPos center,List<ChunkPos> terrain,List<ChunkPos> decorate,StructurePlacements.RingStages rings){
        return plan(center,terrain,decorate,rings,Set.of());
    }
    static List<Job> plan(ChunkPos center,List<ChunkPos> terrain,List<ChunkPos> decorate,StructurePlacements.RingStages rings,Set<ChunkPos> retained){
        return build(center,terrain,decorate,rings,retained,false).jobs();
    }

    /** A saved FULL can prune an earlier decoration dependency entirely.
     * Distinguish physical seed/peek, quart READ, and actual imposter
     * TERRAIN; none of those is a second decoration or new authority. */
    record RetainedPlan(List<Job> jobs,Set<ChunkPos> terrain,Set<ChunkPos> decorate,
                        Map<ChunkPos,StockWorldGeneration.RetainedUse> uses){}
    static RetainedPlan retainedPlan(ChunkPos center,List<ChunkPos> terrain,List<ChunkPos> decorate,Set<ChunkPos> retained){
        if(retained.isEmpty()||!Set.copyOf(terrain).containsAll(retained))
            throw new UnsupportedOperationException("retained seed outside admitted terrain baseline");
        return build(center,terrain,decorate,null,retained,true);
    }

    private static RetainedPlan build(ChunkPos center,List<ChunkPos> terrain,List<ChunkPos> decorate,
                                      StructurePlacements.RingStages rings,Set<ChunkPos> retained,boolean mayPrune){
        var builder=new NativeStockBiomeSchedule(rings,retained);
        var end=new Job(Kind.FINISH,center);
        builder.need(end);
        var out=new ArrayList<Job>();
        var actualTerrain=new HashSet<ChunkPos>();
        var actualDecorate=new HashSet<ChunkPos>();
        Set<ChunkPos> reads=retained.isEmpty()?Set.of():new HashSet<>();
        var blocks=new HashSet<ChunkPos>();
        while(!builder.nodes.get(end).done){
            var peek=builder.queues.get(Kind.PEEK.ordinal()).pollFirst();
            if(peek!=null){
                builder.peeked.add(peek.job.pos);
                builder.complete(peek);
                continue;
            }
            Node next=builder.queues.get(Kind.READ.ordinal()).pollFirst();
            if(next==null)next=builder.queues.get(Kind.RING.ordinal()).pollFirst();
            for(int k=0;k<Kind.PEEK.ordinal()&&next==null;k++)next=builder.queues.get(k).pollFirst();
            if(next==null)throw new IllegalStateException("cold stock dependency deadlock");
            var job=next.job;
            if(job.kind==Kind.TERRAIN&&!actualTerrain.add(job.pos)
                    ||job.kind==Kind.DECORATE&&!actualDecorate.add(job.pos))
                throw new IllegalStateException("duplicate mutable stock job");
            if(job.kind==Kind.READ&&(!retained.contains(job.pos)||!reads.add(job.pos)))
                throw new IllegalStateException("unowned or duplicate saved READ");
            if(job.kind==Kind.BIOMES){
                var p=job.pos;
                if((long)p.x()*4< -LIMIT||(long)p.z()*4< -LIMIT
                        ||(long)p.x()*4+3>=LIMIT||(long)p.z()*4+3>=LIMIT||!blocks.add(p))
                    throw new UnsupportedOperationException("native biome block crosses stock boundary");
            }
            out.add(job);
            builder.complete(next);
        }
        var expected=new HashSet<>(decorate);expected.removeAll(retained);
        if(mayPrune){
            // A retained seed can only remove dependencies; never materialize
            // an extra terrain/decoration, and keep all nine output bodies.
            if(!Set.copyOf(terrain).containsAll(actualTerrain)||!expected.containsAll(actualDecorate)
                    ||!actualTerrain.containsAll(FeatureDependencyPlan.window(center,1))
                    ||!actualDecorate.containsAll(FeatureDependencyPlan.window(center,1))
                    ||!builder.peeked.containsAll(retained))
                throw new UnsupportedOperationException("retained cold order escaped admitted closure");
            for(var at:actualDecorate)if(!actualTerrain.containsAll(FeatureDependencyPlan.window(at,1)))
                throw new IllegalStateException("native decoration without its whole local terrain");
        }else{
            if(!actualTerrain.equals(Set.copyOf(terrain))||!actualDecorate.equals(expected))
                throw new UnsupportedOperationException("native cold order would change admitted mutable closure");
            // Ordinary fresh workers have no retained role tables to copy.
            return new RetainedPlan(List.copyOf(out),Set.of(),Set.of(),Map.of());
        }
        var uses=new HashMap<ChunkPos,StockWorldGeneration.RetainedUse>();
        for(var at:retained){
            boolean imposter=actualTerrain.contains(at),read=reads.contains(at);
            if(imposter&&!read)throw new IllegalStateException("retained terrain without its READ");
            uses.put(at,imposter?StockWorldGeneration.RetainedUse.TERRAIN:read?StockWorldGeneration.RetainedUse.READ:StockWorldGeneration.RetainedUse.NONE);
        }
        return new RetainedPlan(List.copyOf(out),Set.copyOf(actualTerrain),Set.copyOf(actualDecorate),Map.copyOf(uses));
    }

    private boolean need(Job j){
        Node n=nodes.get(j);
        if(n!=null)return n.done;
        if(nodes.size()>=MAX_NODES)throw new UnsupportedOperationException("cold stock closure too large");
        n=new Node(j);
        nodes.put(j,n);
        if(j.kind==Kind.PEEK){
            if(peeked.contains(j.pos)){n.done=true;return true;}
            queues.get(j.kind.ordinal()).addLast(n);
            return false;
        }
        if(j.kind==Kind.RING||j.kind==Kind.READ){
            queues.get(j.kind.ordinal()).addLast(n);
            return false;
        }
        // Native need(STARTS) waits for every unresolved overlapping ring
        // before expanding PEEK. The first waiting block orders its urgent jobs.
        if(j.kind==Kind.STARTS&&rings!=null){
            for(int i=0;i<rings.count();i++)if(rings.overlaps(j.pos,i)){
                var r=new Job(Kind.RING,rings.origin(i),i);
                if(!need(r)){
                    n.missing++;
                    nodes.get(r).dependents.add(n);
                }
            }
            if(n.missing>0)return false;
        }
        expand(n);
        return n.done;
    }

    private void expand(Node n){
        var deps=needs(n.job);
        n.missing=0;
        for(var d:deps)if(!need(d)){
            n.missing++;
            nodes.get(d).dependents.add(n);
        }
        if(n.missing==0){
            // Native nothing_to_do: an already final terrain column is never decorated again.
            if(n.job.kind==Kind.DECORATE&&retained.contains(n.job.pos)&&peeked.contains(n.job.pos))complete(n);
            else queues.get(n.job.kind.ordinal()).addLast(n);
        }
    }

    private void complete(Node n){
        if(n.done)throw new IllegalStateException("duplicate completion");
        n.done=true;
        // Native complete() restores the popped dependents to FIFO order.
        for(var waiting:n.dependents)if(--waiting.missing==0)expand(waiting);
        n.dependents.clear();
    }

    private List<Job> needs(Job j){
        var p=j.pos;
        var out=new ArrayList<Job>();
        switch(j.kind){
            case FINISH -> {
                // Native requests the final 3x3 X-major here, not Z-major.
                for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++)
                    out.add(new Job(Kind.DECORATE,at(p,dx,dz)));
                out.add(new Job(Kind.TERRAIN,p));
            }
            case STARTS -> {
                int x=p.x()<<2,z=p.z()<<2;
                for(int dz=0;dz<4;dz++)for(int dx=0;dx<4;dx++)
                    peek(out,new ChunkPos(x+dx,z+dz));
            }
            case BIOMES -> {
                // HEIGHT_CHUNKS + 1 == 8. No real peek is performed.
                int x=p.x()<<2,z=p.z()<<2;
                for(int dz=-8;dz<12;dz++)for(int dx=-8;dx<12;dx++)
                    peek(out,new ChunkPos(x+dx,z+dz));
            }
            case TERRAIN -> {
                if(!peeked.contains(p)){peek(out,p);break;}
                if(retained.contains(p))out.add(new Job(Kind.READ,p));
                else{
                    for(var q:FeatureDependencyPlan.window(p,1))peek(out,q);
                    if(out.isEmpty())for(var q:FeatureDependencyPlan.window(p,1))
                        if(retained.contains(q))out.add(new Job(Kind.READ,q));
                }
                // Native still enqueues STARTS/BIOMES even when the surrounding
                // fresh-check PEEK nodes were not all known.
                blocks(out,Kind.STARTS,p,8);
                blocks(out,Kind.BIOMES,p,1);
            }
            case DECORATE -> {
                if(!peeked.contains(p)){peek(out,p);break;}
                if(retained.contains(p))break;
                for(var q:FeatureDependencyPlan.window(p,2))peek(out,q);
                if(!out.isEmpty())break;
                int order=FeatureDependencyPlan.rank(p);
                for(var q:FeatureDependencyPlan.window(p,2))
                    if(FeatureDependencyPlan.rank(q)<order)out.add(new Job(Kind.DECORATE,q));
                for(var q:FeatureDependencyPlan.window(p,1))out.add(new Job(Kind.TERRAIN,q));
            }
            case PEEK,RING,READ -> throw new IllegalStateException("leaf has no dependencies");
        }
        return out;
    }

    private void peek(List<Job> out,ChunkPos p){if(!peeked.contains(p))out.add(new Job(Kind.PEEK,p));}
    private static void blocks(List<Job> out,Kind k,ChunkPos p,int radius){
        for(int bz=(p.z()-radius)>>2;bz<=((p.z()+radius)>>2);bz++)
            for(int bx=(p.x()-radius)>>2;bx<=((p.x()+radius)>>2);bx++)
                out.add(new Job(k,new ChunkPos(bx,bz)));
    }
    private static ChunkPos at(ChunkPos p,int x,int z){return new ChunkPos(p.x()+x,p.z()+z);}

    /** Decline before scheduling if any of the aligned mathematical biome
     * tables needed by an admitted terrain would cross the stock border. */
    static boolean blockBounds(List<ChunkPos> terrain){
        for(var p:terrain)for(var q:FeatureDependencyPlan.window(p,1)){
            long x=(long)(q.x()>>2)*4,z=(long)(q.z()>>2)*4;
            if(x< -LIMIT||z< -LIMIT||x+3>=LIMIT||z+3>=LIMIT)return false;
        }
        return true;
    }

    static List<ChunkPos> startBlocks(List<Job> schedule){
        return schedule.stream().filter(j->j.kind==Kind.STARTS).map(Job::pos).toList();
    }
    static boolean startBlockBounds(List<ChunkPos> blocks){
        for(var p:blocks){
            long x=(long)p.x()*4,z=(long)p.z()*4;
            if(x< -LIMIT||z< -LIMIT||x+3>=LIMIT||z+3>=LIMIT)return false;
        }
        return !blocks.isEmpty();
    }

    /** Table owner lifetime of the pure halo only: Native terrain reads
     * nine source tables, and Java's existing detached DECORATE zoom
     * may still read their exterior quart corners. Retain that whole
     * 5x5 table cut through each such pass. The mutable terrain's own
     * tables remain until the exact existing final handoff. */
    static Map<Integer,List<ChunkPos>> pureHaloRelease(List<Job> schedule,List<ChunkPos> terrain){
        var retained=Set.copyOf(terrain);
        var last=new HashMap<ChunkPos,Integer>();
        for(int i=0;i<schedule.size();i++){
            var job=schedule.get(i);
            if(job.kind==Kind.BIOMES){
                for(int z=0;z<4;z++)for(int x=0;x<4;x++){
                    var q=new ChunkPos((job.pos.x()<<2)+x,(job.pos.z()<<2)+z);
                    if(last.putIfAbsent(q,i)!=null)throw new IllegalStateException("duplicate biome owner");
                }
            }else if(job.kind==Kind.TERRAIN||job.kind==Kind.DECORATE){
                for(var q:FeatureDependencyPlan.window(job.pos,job.kind==Kind.TERRAIN?1:2)){
                    if(!last.containsKey(q))throw new IllegalStateException("native job precedes its required biome owner");
                    last.put(q,i);
                }
            }
        }
        var byStep=new HashMap<Integer,ArrayList<ChunkPos>>();
        for(var entry:last.entrySet())if(!retained.contains(entry.getKey()))
            byStep.computeIfAbsent(entry.getValue(),ignored->new ArrayList<>()).add(entry.getKey());
        var result=new HashMap<Integer,List<ChunkPos>>();
        for(var entry:byStep.entrySet())result.put(entry.getKey(),List.copyOf(entry.getValue()));
        return Map.copyOf(result);
    }

    static void fillBlock(ClimateBiomeSource.Resolver resolver,NoiseTerrain.Level level,
                          Map<ChunkPos,List<RuntimePalette>> ready,ChunkPos block){
        installBlock(level,ready,block,makeBlock(resolver,level,block));
    }
    static List<List<RuntimePalette>> makeBlock(ClimateBiomeSource.Resolver resolver,NoiseTerrain.Level level,ChunkPos block){
        return resolver.quartBlock4x4(block,level.minY(),level.height()).orElseThrow(
                ()->new IllegalStateException("verified complete native biome block declined"));
    }
    static void installBlock(NoiseTerrain.Level level,Map<ChunkPos,List<RuntimePalette>> ready,ChunkPos block,List<List<RuntimePalette>> rows){
        if(rows.size()!=16)throw new IllegalStateException("incomplete native biome block");
        // No partially published aligned job and no writable terrain outside it.
        for(int i=0;i<16;i++){
            var p=new ChunkPos((block.x()<<2)+(i&3),(block.z()<<2)+(i>>2));
            if(ready.containsKey(p)||rows.get(i).size()!=level.height()/16)
                throw new IllegalStateException("overlapping or incomplete retained biome table");
        }
        for(int i=0;i<16;i++)ready.put(new ChunkPos((block.x()<<2)+(i&3),(block.z()<<2)+(i>>2)),rows.get(i));
    }
}
