package calcite.runtime;

import calcite.game.*;
import calcite.wire.NbtCodec.*;
import calcite.world.ChunkPos;
import calcite.world.WorldChunk;
import calcite.world.VanillaWorldRegistries;
import java.util.*;

/** Actual ordered BubbleColumnBlock.entityInside cut for the already
 * held ordinary stock player water body. A surface contact is admitted
 * only with the actual current level random and immediate centered
 * particle owner, including the native per-turn heard sound flush. */
final class StockPlayerBubbleColumn {
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final int UP=state(false),DOWN=state(true);
    private static int state(boolean drag){
        return REG.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:bubble_column"),
                "properties",new CompoundTag(Map.of("drag",new StringTag(Boolean.toString(drag)))))));
    }
    static boolean bubble(int state){return state==UP||state==DOWN;}
    static boolean bubble(LiveFluidCurrents fluids,int state){
        if(!bubble(state))return false;
        var liquid=fluids.fluid(state);
        return fluids.water(liquid.id())&&fluids.swimmable(liquid.id())&&liquid.source()&&liquid.amount()==8;
    }
    private static int floor(double d){return (int)Math.floor(d);}
    record Contact(BlockPos at,boolean drag,boolean above){}
    record Cut(List<Contact> contacts,boolean water,Surface surface){
        Cut{contacts=List.copyOf(contacts);}
        boolean hasSurface(){return contacts.stream().anyMatch(Contact::above);}
    }
    record Surface(TicketedStockSimulation simulation,StockLevelRandom random,LiveBlockPublications publications,String dimension,
                   java.util.function.LongSupplier soundSeeds){
        Surface(TicketedStockSimulation simulation,StockLevelRandom random,LiveBlockPublications publications,String dimension){
            this(simulation,random,publications,dimension,publications.soundSeeds(dimension));
        }
        Surface{Objects.requireNonNull(simulation);Objects.requireNonNull(random);Objects.requireNonNull(publications);Objects.requireNonNull(dimension);Objects.requireNonNull(soundSeeds);}
        boolean ready(TicketedStockLevel level){
            return simulation.ownsStockPlayerLevelRandom(level,random)&&publications.stockSurfaceBubbleReady(dimension);
        }
        Presentation begin(TicketedStockLevel level,boolean hasSound){
            return ready(level)&&(!hasSound||publications.stockSurfaceSoundReady(dimension))?new Presentation(this,level):null;
        }
    }
    /** The native level's quiet heard prefix, restricted to this actual
     * surface player's SPLASH and SWIM. The base own_sound queues its
     * packet/seed, effect notices can run, then moved_from/play_steps
     * flushes it. A stayed body instead flushes at the first surface
     * Level.bubbles, after that level's eight draws. */
    static final class Presentation{
        private final Surface surface;private final TicketedStockLevel level;
        private final List<LiveBlockPublications.Packet> sounds=new ArrayList<>(2);
        private boolean flushed;
        Presentation(Surface surface,TicketedStockLevel level){this.surface=surface;this.level=level;}
        void stage(StockPlayerTravel.Step step){
            if(flushed||!surface.ready(level)||!surface.publications.stockSurfaceSoundReady(surface.dimension))
                throw new IllegalStateException("stale surface heard prefix");
            sounds.add(surface.publications.prepareStockSurfaceSound(surface.dimension,step,surface.soundSeeds.getAsLong()));
        }
        void flush(){
            if(flushed)return;
            if(!surface.ready(level))throw new IllegalStateException("stale surface presentation");
            for(var sound:sounds)surface.publications.publishStockSurfaceSound(sound);
            sounds.clear();flushed=true;
        }
        void emit(BlockPos block){
            if(!surface.ready(level))throw new IllegalStateException("stale actual surface bubble owner");
            // Native Level.bubbles takes all eight doubles before it
            // appends the four particles and sends the level's heard.
            var drawn=new double[8];for(int i=0;i<drawn.length;i++)drawn[i]=surface.random.nextDouble();
            flush();
            for(int i=0;i<4;i++)surface.publications.stockSurfaceBubbleParticle(surface.dimension,block,drawn[2*i],drawn[2*i+1],(i&1)==0);
        }
    }
    static Cut prepare(TicketedStockLevel level,LiveFluidCurrents fluids,WorldChunk world,ChunkPos column,
            Vec3 from,Vec3 to,Vec3 asked,PlayerPose pose,NativeResidentChunkReads.Plan plan,Surface surface){
        if(pose!=PlayerPose.STANDING&&pose!=PlayerPose.SWIMMING)return null;
        var walk=new NativeResidentChunkReads.Plan(k->level.fullResidencyOrder(ChunkPos.unpack(k)));
        var visit=new Visits(level,fluids,world,column,pose,walk);
        double dx=to.x()-from.x(),dy=to.y()-from.y(),dz=to.z()-from.z();
        int left=16;
        if(dx==0&&dy==0&&dz==0)left=visit.leg(from,to,left);
        else{
            Vec3 p=from;
            boolean zFirst=Math.abs(asked.x())<Math.abs(asked.z());
            for(int i=0;i<3;i++){
                int axis=i==0?1:(i==1)==zFirst?2:0;
                double along=axis==0?dx:axis==1?dy:dz;if(along==0)continue;
                var q=new Vec3(p.x()+(axis==0?along:0),p.y()+(axis==1?along:0),p.z()+(axis==2?along:0));
                left=visit.leg(p,q,left);if(left<=0)return null;p=q;
            }
        }
        if(left<=0||!visit.water||visit.directions.isEmpty())return null;
        plan.append(walk);
        // Native all touches gathered before player_bubble's above
        // query. Certified plain air is the actual open surface; plain
        // water or bubble above is submerged.
        var contacts=new ArrayList<Contact>(visit.contacts.size());
        for(int i=0;i<visit.contacts.size();i++){
            var at=visit.contacts.get(i);
            int above=visit.state(at.offset(0,1,0),plan);
            if(above==0){
                if(surface==null||!surface.ready(level))return null;
            }else if(!StockPlayerWaterTravel.water(above)&&!bubble(fluids,above))return null;
            contacts.add(new Contact(at,visit.directions.get(i),above==0));
        }
        level.appendPlayerRain(new BlockPos(floor(to.x()),floor(to.y()),floor(to.z())),floor(to.y()+pose.height(1F)),plan);
        return new Cut(contacts,true,surface);
    }
    private static final class Visits{
        final TicketedStockLevel level;final LiveFluidCurrents fluids;final WorldChunk world;final ChunkPos column;
        final PlayerPose pose;final NativeResidentChunkReads.Plan walk;
        final Set<BlockPos> seen=new HashSet<>();
        final List<Boolean> directions=new ArrayList<>();final List<BlockPos> contacts=new ArrayList<>();
        boolean water;
        Visits(TicketedStockLevel l,LiveFluidCurrents f,WorldChunk w,ChunkPos c,PlayerPose p,NativeResidentChunkReads.Plan r){
            level=l;fluids=f;world=w;column=c;pose=p;walk=r;
        }
        int state(BlockPos at,NativeResidentChunkReads.Plan p){
            if(at.chunk().pack()!=column.pack()||at.y()<world.minY()||at.y()>=world.maxYExclusive())return -1;
            int s=level.block(at).orElse(-1);
            if(s!=0&&!StockPlayerWaterTravel.water(s)&&!bubble(fluids,s))return -1;
            p.load(at);return s;
        }
        int leg(Vec3 from,Vec3 to,int left){
            var target=pose.box(to,1F).deflate((double)1e-5F);
            var met=InsideTraversal.intersected(from,to,target);
            if(met.ends().size()>=left)return -1;
            var start=pose.box(from,1F);var d=new Vec3(to.x()-from.x(),to.y()-from.y(),to.z()-from.z());
            boolean far=d.x()*d.x()+d.y()*d.y()+d.z()*d.z()>0.9999900000002526*0.9999900000002526;
            for(var hit:met.met()){
                var at=hit.position();int s=state(at,walk);if(s<0)return -1;if(s==0)continue;
                // Native bubble has full inside shape (none explicitly)
                // and liquid shape separately. Even duplicate cells read
                // their upper water height before the native visit dedup.
                int upper=state(at.offset(0,1,0),walk);if(upper<0)return -1;
                var liquid=fluids.fluid(s);
                float height=fluids.fluid(upper).id()==liquid.id()?1F:liquid.amount()/9F;
                if(!seen.add(at))continue;
                // Touched.Bubble exists only for native i.precise, not
                // every traversed block. Deduplicate the first visit
                // before the final box test, just as inside_walk does.
                if(bubble(fluids,s)&&(far||target.intersects(new Aabb(at.x(),at.y(),at.z(),at.x()+1,at.y()+1,at.z()+1)))){
                    contacts.add(at);directions.add(s==DOWN);
                }
                if(InsideContactGeometry.sweptInto(start,d,List.of(new Aabb(0,0,0,1,height,1)),at))water=true;
            }
            return left-met.ends().size();
        }
    }
}
