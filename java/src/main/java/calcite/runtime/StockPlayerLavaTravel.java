package calcite.runtime;

import calcite.game.*;
import calcite.world.ChunkPos;
import calcite.world.VanillaWorldRegistries;
import calcite.world.WorldChunk;
import java.util.List;

/** Existing ordinary player in a currently held neutral airborne lava
 * sweep. Native base/current and inside ignition, with a certified
 * existing nonlethal damage owner when the rule is active. No step,
 * new collider/contact, or movement-admission path. */
final class StockPlayerLavaTravel {
    private StockPlayerLavaTravel(){}
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final int LAVA=REG.blockTypeId("minecraft:lava");
    private static final int STONE=REG.blockStates().decode(new calcite.wire.NbtCodec.StringTag("minecraft:stone"));
    private static int floor(double d){return (int)Math.floor(d);}
    private static boolean lava(int state){return state>0&&state<REG.blockStates().size()&&REG.blockType(state)==LAVA;}
    private static boolean allowed(int state){return state==0||state==STONE||lava(state);}
    /** Real pristine damage registry: lava must take the fire-rule
     * branch, not either of the preceding native rule tags. */
    static boolean verifiedFireTag(calcite.wire.PinnedVanillaRegistrySnapshot registry){
        if(registry==null||!registry.pristineVerifiedExport())return false;
        int id=registry.networkId("minecraft:damage_type","minecraft:lava").orElse(-1);
        if(id<0)return false;
        for(var group:registry.tagGroups())if(group.registry().equals("minecraft:damage_type")){
            boolean fire=false;
            for(var tag:group.tags())if(tag.ids().contains(id)){
                if(tag.name().equals("minecraft:is_drowning")||tag.name().equals("minecraft:is_fall"))return false;
                if(tag.name().equals("minecraft:is_fire"))fire=true;
            }
            return fire;
        }
        return false;
    }
    static boolean lavaAtFeet(TicketedStockLevel level,AuthoritativeMovement.Snapshot motion){
        var p=motion.position();return level!=null&&lava(level.block(new BlockPos(floor(p.x()),floor(p.y()),floor(p.z()))).orElse(-1));
    }

    /** The rule owner's exact no-damage/entry-listener cut is the caller.
     * Prepare every geometry/current/actual inside read before base state
     * or body is changed. Lava's only later collector effects are the
     * already certified clear-freeze and ignite, never an invented hurt. */
    static StockPlayerTravel.Turn begin(StockPlayerTravel.Source source,int entity,AuthoritativeMovement.Snapshot snapshot,
            TicketedStockLevel level,StockPlayerFireDamage damage,Runnable afterBase)throws java.io.IOException{
        var motion=source.motion();var fluids=source.fluids();var random=source.random();
        if(source.level()!=level||!motion.snapshot().equals(snapshot)||!level.stockDryPlayerTravelReady(entity,snapshot)
                ||fluids==null||!fluids.ownedBy(level)||random==null||!random.precise()
                ||motion.heldLavaServerVector(snapshot.physics().velocity())==null)return null;
        var feet=snapshot.position();var box=snapshot.box();var column=ChunkPos.containing(feet.x(),feet.z());
        var held=level.editable(column).orElse(null);long publication=level.fullResidencyOrder(column);
        if(held==null||publication==0)return null;
        var world=held.world();var plan=new NativeResidentChunkReads.Plan(k->level.fullResidencyOrder(ChunkPos.unpack(k)));
        var reads=new Reads(level,fluids,plan,column);
        double eye=feet.y()+snapshot.profile().body().pose().eyeHeight(1F);
        var fluid=FluidCurrents.at(reads,box,false,new FluidCurrents.Eyes(floor(feet.x()),eye,floor(feet.z())));
        if(!reads.valid||fluid.lavaDepth()<=0||fluid.waterDepth()>0||fluid.waterEyes()||fluid.swimmable()||fluid.swimmableEyes())return null;
        var pushed=fluid.lavaCurrent().push(fluids.fastLava()?.007:.0023333333333333335,true,snapshot.physics().velocity());
        var wanted=motion.heldLavaServerVector(pushed);if(wanted==null)return null;
        var shell=LiveItemEntities.dryCarryShell(box.sweep(wanted.x(),wanted.y(),wanted.z()));
        if(!column.equals(ChunkPos.containing(shell.minX(),shell.minZ()))
                ||!column.equals(ChunkPos.containing(shell.maxX(),shell.maxZ()))||!source.border().contains(shell)
                ||!source.items().stockPlayerAirTravelEmpty(box,wanted))return null;
        int x0=floor(shell.minX()),x1=floor(shell.maxX()),y0=floor(shell.minY()),y1=floor(shell.maxY()),
                z0=floor(shell.minZ()),z1=floor(shell.maxZ());
        if(y0<world.minY()||y1>=world.maxYExclusive())return null;
        double bottom=Math.min(feet.y(),feet.y()+wanted.y());
        for(int z=z0;z<=z1;z++)for(int y=y0;y<=y1;y++)for(int x=x0;x<=x1;x++){
            int state=world.block(x&15,y,z&15);
            if(!allowed(state)||state==STONE&&y+1>bottom)return null;
        }
        var body=motion.prepareHeldLavaServerTravel(pushed,fluid.lavaDepth());
        if(body==null)return null;
        var walk=new NativeResidentChunkReads.Plan(k->level.fullResidencyOrder(ChunkPos.unpack(k)));
        // Native in_wall/actual eye, body collision, standing and inside
        // visits all read this certified same held column. The first
        // fluid source peek above must precede the FULL load receipt.
        plan.load(new BlockPos(floor(feet.x()),floor(eye),floor(feet.z())));
        if(!inside(level,fluids,feet,body.end(),wanted,world,column,walk)||level.fullResidencyOrder(column)!=publication){
            body.close();return null;
        }
        plan.append(walk);
        if(damage!=null){
            if(!damage.ready(body.end())){body.close();return null;}
            damage.appendReads(plan,body.end());
            plan.load(new BlockPos(floor(body.end().x()),floor(body.end().y()),floor(body.end().z())));
        }
        if(!level.acceptResidentReads(plan)){body.close();return null;}
        StockPlayerTravel.Turn turn=null;
        try{
            afterBase.run();
            try(var loan=random.lendBody()){
                body.bodyBack();loan.bodyBack();
            }
            turn=new StockPlayerTravel.Turn(source,body,entity);
            if(!feet.equals(motion.snapshot().position()))turn.publishView();
            return turn;
        }catch(RuntimeException failure){
            if(turn!=null)turn.close();else body.close();
            random.unproved();throw failure;
        }
    }

    /** Native ordered final_moves, fluid_met with actual upper fluid
     * height and a swept shape. Refuse empty or foreign/dynamic contacts;
     * the only admitted positive inside collector is plain stock lava. */
    private static boolean inside(TicketedStockLevel level,LiveFluidCurrents fluids,Vec3 from,Vec3 to,Vec3 asked,
            WorldChunk world,ChunkPos column,NativeResidentChunkReads.Plan walk){
        var visits=new Visits(level,fluids,world,column,walk);
        double dx=to.x()-from.x(),dy=to.y()-from.y(),dz=to.z()-from.z();
        Vec3 p=from;int left=16;
        if(dx==0&&dy==0&&dz==0)left=visits.leg(from,to,left);
        else{
            boolean zFirst=Math.abs(asked.x())<Math.abs(asked.z());
            for(int i=0;i<3;i++){
                int axis=i==0?1:(i==1)==zFirst?2:0;
                double along=axis==0?dx:axis==1?dy:dz;if(along==0)continue;
                var q=new Vec3(p.x()+(axis==0?along:0),p.y()+(axis==1?along:0),p.z()+(axis==2?along:0));
                left=visits.leg(p,q,left);if(left<=0)return false;p=q;
            }
        }
        return left>0&&visits.touched;
    }
    private static final class Visits {
        final TicketedStockLevel level;final LiveFluidCurrents fluids;final WorldChunk world;final ChunkPos column;
        final NativeResidentChunkReads.Plan walk;boolean touched;
        Visits(TicketedStockLevel l,LiveFluidCurrents f,WorldChunk w,ChunkPos c,NativeResidentChunkReads.Plan p){
            level=l;fluids=f;world=w;column=c;walk=p;
        }
        int read(BlockPos at){
            if(at.chunk().pack()!=column.pack()||at.y()<world.minY()||at.y()>=world.maxYExclusive())return -1;
            int state=level.block(at).orElse(-1);if(state!=0&&!lava(state))return -1;
            walk.load(at);return state;
        }
        int leg(Vec3 from,Vec3 to,int left){
            var box=PlayerPose.STANDING.box(to,1F).deflate((double)1e-5F);
            var met=InsideTraversal.intersected(from,to,box);
            if(met.ends().size()>=left)return -1;
            var start=PlayerPose.STANDING.box(from,1F);var d=new Vec3(to.x()-from.x(),to.y()-from.y(),to.z()-from.z());
            for(var item:met.met()){
                var at=item.position();int state=read(at);if(state<0)return -1;if(state==0)continue;
                int up=read(at.offset(0,1,0));if(up<0)return -1;
                var liquid=fluids.fluid(state);float height=fluids.fluid(up).id()==liquid.id()?1F:liquid.amount()/9F;
                if(InsideContactGeometry.sweptInto(start,d,List.of(new Aabb(0,0,0,1,height,1)),at))touched=true;
            }
            return left-met.ends().size();
        }
    }
    private static final class Reads implements FluidCurrents.Blocks{
        final TicketedStockLevel level;final LiveFluidCurrents source;final NativeResidentChunkReads.Plan plan;final ChunkPos column;
        boolean valid=true;
        Reads(TicketedStockLevel l,LiveFluidCurrents s,NativeResidentChunkReads.Plan p,ChunkPos c){level=l;source=s;plan=p;column=c;}
        @Override public int state(BlockPos p){
            var state=level.block(p);
            if(state.isEmpty()||p.chunk().pack()!=column.pack()||!allowed(state.getAsInt())){valid=false;return 0;}
            plan.load(p);return state.getAsInt();
        }
        @Override public boolean loaded(int x,int z,int y){
            boolean ok=column.equals(new ChunkPos(x,z))&&level.fullResidencyOrder(column)!=0&&source.loaded(x,z,y);
            if(ok)plan.peek(new BlockPos(x<<4,y,z<<4));else valid=false;return ok;
        }
        @Override public boolean hasFluidSections(int x,int z,int y0,int y1){return source.hasFluidSections(x,z,y0,y1);}
        @Override public int emptyFluid(){return source.emptyFluid();}
        @Override public FlowingFluid.Liquid fluid(int s){return source.fluid(s);}
        @Override public boolean water(int f){return source.water(f);}
        @Override public boolean lava(int f){return source.lava(f);}
        @Override public boolean swimmable(int f){return source.swimmable(f);}
        @Override public boolean fluidFlowBlocker(int s){return source.fluidFlowBlocker(s);}
        @Override public boolean ice(int s){return source.ice(s);}
        @Override public boolean sturdy(int s,BlockPos p,FlowingFluid.Direction d){return source.sturdy(s,p,d);}
    }
}
