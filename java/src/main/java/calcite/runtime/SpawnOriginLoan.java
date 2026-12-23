package calcite.runtime;

import calcite.game.BlockPos;
import calcite.world.ChunkPos;
import calcite.world.WorldgenRandom;
import java.io.IOException;
import java.util.*;

/** Native CAL-2993 origin read loan for an eligible region, distinct from full entity admission.
 * Workers get only View, not this owner lease, and never see a mutable chunk or RNG. */
final class SpawnOriginLoan implements AutoCloseable {
    private static final int MAX_COLUMNS=512;
    private final Thread owner=Thread.currentThread();
    private final TicketedStockLevel level;
    private final RegionLayout.Snapshot layout;
    private final long actor;
    private final int dimension;
    private final View view;
    private boolean closed;

    private SpawnOriginLoan(TicketedStockLevel level,RegionLayout.Snapshot layout,int dimension,long actor,Map<ChunkPos,TicketedStockLevel.SpawnTerrain> terrain){
        this.level=level;this.layout=layout;this.dimension=dimension;this.actor=actor;this.view=new View(Map.copyOf(terrain));
    }
    /** All requested columns must be FULL/entity-ticking and inside this region's ownership.
     * Missing terrain never starts generation or admits a partial loan. */
    static Optional<SpawnOriginLoan> capture(TicketedStockLevel level,RegionLayout.Snapshot layout,int dimension,long actor,
                                               Collection<ChunkPos> columns)throws IOException{
        if(columns.isEmpty()||columns.size()>MAX_COLUMNS||!layout.splitWorkRegions(dimension).contains(actor))return Optional.empty();
        var terrain=new LinkedHashMap<ChunkPos,TicketedStockLevel.SpawnTerrain>();
        for(var at:columns){
            if(layout.owner(dimension,at.x(),at.z())!=actor)return Optional.empty();
            if(terrain.containsKey(at))continue;
            var held=level.spawnTerrain(at);if(held.isEmpty())return Optional.empty();
            terrain.put(at,held.get());
        }
        return Optional.of(new SpawnOriginLoan(level,layout,dimension,actor,terrain));
    }
    View view(){check();return view;}
    long actor(){check();return actor;}
    int dimension(){check();return dimension;}

    /** Immutable data and a private identity, safe to lend independently of the owner. */
    static final class View {
        private final Map<ChunkPos,TicketedStockLevel.SpawnTerrain> terrain;
        private View(Map<ChunkPos,TicketedStockLevel.SpawnTerrain> terrain){this.terrain=terrain;}
        Optional<Plan> plan(ChunkPos at,long rawSeed){
            var held=terrain.get(at);if(held==null)return Optional.empty();
            var read=held.read();var random=WorldgenRandom.Legacy.fromRaw(rawSeed);
            int x=at.x()*16+random.nextInt(16),z=at.z()*16+random.nextInt(16);
            int surface=read.surface(x&15,z&15),y=read.minY()+random.nextInt(surface-read.minY()+1);
            return Optional.of(new Plan(this,at,rawSeed,random.rawSeed(),held.stamp(),read.minY(),read.maxYExclusive(),surface,
                    read.knownConductor(x&15,y,z&15),new BlockPos(x,y,z)));
        }
    }
    static final class Plan {
        private final View issuer;
        private final ChunkPos column;
        private final long before,after;
        private final TicketedStockLevel.SpawnStamp stamp;
        private final int minY,maxY,surface,conductor;
        private final BlockPos position;
        private Plan(View issuer,ChunkPos column,long before,long after,TicketedStockLevel.SpawnStamp stamp,
                     int minY,int maxY,int surface,int conductor,BlockPos position){
            this.issuer=issuer;this.column=column;this.before=before;this.after=after;this.stamp=stamp;
            this.minY=minY;this.maxY=maxY;this.surface=surface;this.conductor=conductor;this.position=position;
        }
        ChunkPos column(){return column;}
        int minY(){return minY;}
        int surface(){return surface;}
        int conductor(){return conductor;}
        BlockPos position(){return position;}
        long nextSeed(){return after;}
    }

    /** Revalidate just the facts actually used by the plan, including withdrawn/relisted body guards.
     * On rejection consume no random values. On acceptance consume exactly the source draws on the
     * existing RNG (including any rejection sampling); do not replace or clear its Gaussian cache. */
    Optional<BlockPos> accept(RegionLayout.Snapshot current,Plan plan,WorldgenRandom.Legacy random)throws IOException{
        check();
        if(current!=layout||plan.issuer!=view||random.rawSeed()!=plan.before)return Optional.empty();
        var p=plan.position;var witnessed=level.spawnWitness(plan.column,p.x(),p.y(),p.z());
        if(witnessed.isEmpty())return Optional.empty();var w=witnessed.get();
        if(!w.stamp().equals(plan.stamp)||w.minY()!=plan.minY||w.maxY()!=plan.maxY||w.surface()!=plan.surface||w.conductor()!=plan.conductor)
            return Optional.empty();
        int x=plan.column.x()*16+random.nextInt(16),z=plan.column.z()*16+random.nextInt(16);
        int y=w.minY()+random.nextInt(w.surface()-w.minY()+1);
        if(x!=p.x()||y!=p.y()||z!=p.z()||random.rawSeed()!=plan.after)throw new IllegalStateException("spawn origin RNG mismatch");
        return Optional.of(p);
    }
    private void check(){if(closed||Thread.currentThread()!=owner)throw new IllegalStateException("spawn terrain owner scope");}
    @Override public void close(){check();closed=true;}
}
