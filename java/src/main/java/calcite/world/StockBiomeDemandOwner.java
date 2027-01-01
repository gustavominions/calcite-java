package calcite.world;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;

/** Detached, owner-confined native-shaped biome jobs. Only the existing
 * explicit stock comparison lane constructs this owner. The aligned
 * jobs are selected from its existing closure, never from a read or
 * publication authority outside it. */
final class StockBiomeDemandOwner {
    record Job(ChunkPos requested,ChunkPos block) {
        Job { Objects.requireNonNull(requested); }
    }

    private final Set<ChunkPos> completeBlocks;
    private final Map<ChunkPos,List<RuntimePalette>> ready;
    private final ClimateBiomeSource.Resolver resolver;
    private final NoiseTerrain.Level level;
    private final ArrayList<Job> history=new ArrayList<>();
    private int blocksDone;

    StockBiomeDemandOwner(List<ChunkPos> closure,Map<ChunkPos,List<RuntimePalette>> ready,
            ClimateBiomeSource.Resolver resolver,NoiseTerrain.Level level){
        if(!resolver.stockBlockEligible()||!ready.isEmpty())
            throw new IllegalArgumentException("fresh stock biome owner required");
        this.ready=ready;this.resolver=resolver;this.level=level;
        var allowed=Set.copyOf(closure);var blocks=new HashSet<ChunkPos>();
        for(var at:allowed){
            if((at.x()&3)!=0||(at.z()&3)!=0)continue;
            boolean complete=true;
            for(int dz=0;dz<4&&complete;dz++)for(int dx=0;dx<4;dx++)
                if(!allowed.contains(new ChunkPos(at.x()+dx,at.z()+dz))){complete=false;break;}
            if(complete)blocks.add(new ChunkPos(at.x()>>2,at.z()>>2));
        }
        completeBlocks=Set.copyOf(blocks);
    }

    boolean hasBlocks(){return !completeBlocks.isEmpty();}
    int blocksDone(){return blocksDone;}
    List<Job> history(){return List.copyOf(history);}

    ChunkPos nextMissing(List<ChunkPos> requests){
        for(var p:requests)if(!ready.containsKey(p))return p;
        return null;
    }

    /** This is the original first-touch lookup, even for dynamic reads
     * that cannot be detached from a running DECORATE. On a block miss,
     * validate every member before handing any palette to the owner.
     * Native Z-major chunk order and resolver/last-leaf state are unchanged. */
    List<RuntimePalette> request(ChunkPos pos,Function<ChunkPos,List<RuntimePalette>> scalar){
        var kept=ready.get(pos);
        if(kept!=null)return kept;
        var block=new ChunkPos(pos.x()>>2,pos.z()>>2);
        if(completeBlocks.contains(block)){
            var made=resolver.quartBlock4x4(block,level.minY(),level.height());
            if(made.isPresent()){
                var rows=made.orElseThrow();
                if(rows.size()!=16)throw new IllegalStateException("incomplete stock biome block");
                for(int dz=0;dz<4;dz++)for(int dx=0;dx<4;dx++){
                    var at=at(block,dx,dz);var sections=rows.get(dz*4+dx);
                    if(ready.containsKey(at)||sections.size()!=level.height()/16)
                        throw new IllegalStateException("stock biome block overlaps or differs from existing quart owner");
                }
                for(int dz=0;dz<4;dz++)for(int dx=0;dx<4;dx++)
                    ready.put(at(block,dx,dz),rows.get(dz*4+dx));
                blocksDone++;
                history.add(new Job(pos,block));
                return ready.get(pos);
            }
        }
        var row=scalar.apply(pos);
        history.add(new Job(pos,null));
        return row;
    }

    private static ChunkPos at(ChunkPos block,int dx,int dz){
        return new ChunkPos((block.x()<<2)+dx,(block.z()<<2)+dz);
    }
}
