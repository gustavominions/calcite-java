package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.world.ChunkPos;
import calcite.world.WorldChunk;
import java.util.HashSet;

/** Existing ordinary wet player source, limited to the pinned neutral
 * stone collider twins and actual current source-water fluid facts. */
final class StockPlayerWetGeometry {
    private StockPlayerWetGeometry(){}
    private static int floor(double d){return (int)Math.floor(d);}
    static boolean wetStone(LiveFluidCurrents fluids,int state){
        if(!StockPlayerStaticTravel.wetStone(state))return false;
        var liquid=fluids.fluid(state);
        return fluids.water(liquid.id())&&fluids.swimmable(liquid.id())&&liquid.source()&&liquid.amount()==8;
    }
    private static boolean wet(LiveFluidCurrents fluids,int state){
        return StockPlayerWaterTravel.water(state)||wetStone(fluids,state);
    }
    private static boolean allowed(LiveFluidCurrents fluids,int state){
        return state==0||StockPlayerStaticTravel.drawnStone(state)||wet(fluids,state);
    }
    private static AuthoritativeMovement.WaterStanding material(LiveFluidCurrents fluids,int state){
        if(state==0)return AuthoritativeMovement.WaterStanding.AIR;
        if(StockPlayerStaticTravel.drawnStone(state)||wetStone(fluids,state))return AuthoritativeMovement.WaterStanding.STONE;
        if(StockPlayerWaterTravel.water(state))return AuthoritativeMovement.WaterStanding.WATER;
        return AuthoritativeMovement.WaterStanding.UNPROVED;
    }
    private static boolean enclosed(Aabb shell,Aabb box){
        return shell.contains(new Vec3(box.minX(),box.minY(),box.minZ()))&&shell.contains(new Vec3(box.maxX(),box.maxY(),box.maxZ()));
    }
    static AuthoritativeMovement.StaticWaterTravel prepare(AuthoritativeMovement motion,LiveFluidCurrents fluids,
            WorldChunk world,ChunkPos column,Aabb shell,Aabb box,Vec3 wanted,Vec3 pushed,
            boolean swimming,boolean fluidAbove,float waterEfficiency,boolean dolphinGrace){
        int x0=floor(shell.minX()),x1=floor(shell.maxX()),y0=floor(shell.minY()),y1=floor(shell.maxY()),z0=floor(shell.minZ()),z1=floor(shell.maxZ());
        if(y0<world.minY()||y1>=world.maxYExclusive())return null;
        var inner=box.deflate(ShapeCollision.EPSILON);boolean partial=false;
        for(int z=z0;z<=z1;z++)for(int y=y0;y<=y1;y++)for(int x=x0;x<=x1;x++){
            int state=world.block(x&15,y,z&15);
            if(!allowed(fluids,state)||state!=0&&!StockPlayerWaterTravel.water(state)&&StockPlayerStaticTravel.colliderOverlap(inner,state,x,y,z))return null;
            partial|=wetStone(fluids,state);
        }
        if(!partial)return null; // no replacement of the established free-water owner
        var result=motion.prepareHeldStaticWaterTravel(pushed,swimming,fluidAbove,waterEfficiency,dolphinGrace,p->{
            if(p.chunk().pack()!=column.pack()||p.x()<x0||p.x()>x1||p.y()<y0||p.y()>y1||p.z()<z0||p.z()>z1)
                return AuthoritativeMovement.WaterStanding.UNPROVED;
            return material(fluids,world.block(p.x()&15,p.y(),p.z()&15));
        },new AuthoritativeMovement.HeldFluidExit(){
            @Override public boolean owns(Aabb target){
                // The actual native has_collider adds a complete outer
                // row in every dimension, plus its voxel epsilon. Prove
                // even those reads inside the same already captured shell.
                double eps=ShapeCollision.EPSILON;
                return enclosed(shell,target)&&floor(target.minX()-eps)-1>=x0&&floor(target.maxX()+eps)+1<=x1
                        &&floor(target.minY()-eps)-1>=y0&&floor(target.maxY()+eps)+1<=y1
                        &&floor(target.minZ()-eps)-1>=z0&&floor(target.maxZ()+eps)+1<=z1;
            }
            @Override public boolean anyLiquid(Aabb target){
                // Native any_liquid tests state presence over an inclusive
                // cell range, not a depth or overlap with the fluid shape.
                // This entire range was just certified by owns().
                for(int x=floor(target.minX());x<=floor(target.maxX());x++)for(int y=floor(target.minY());y<=floor(target.maxY());y++)
                    for(int z=floor(target.minZ());z<=floor(target.maxZ());z++)if(wet(fluids,world.block(x&15,y,z&15)))return true;
                return false;
            }
        });
        if(result==null)return null;
        var body=result.body();if(!result.asked().equals(wanted)){body.close();return null;}
        var end=body.end();
        // The old body sizes the actual move and inside leg. Require the
        // whole normal standing envelope at its temporary endpoint, which
        // proves both native fits and avoids low-ceiling pose fallback.
        var endBox=PlayerPose.STANDING.box(end,1F).deflate(ShapeCollision.EPSILON);
        if(!enclosed(shell,endBox)){body.close();return null;}
        for(int z=floor(endBox.minZ());z<=floor(endBox.maxZ());z++)for(int y=floor(endBox.minY());y<=floor(endBox.maxY());y++)
            for(int x=floor(endBox.minX());x<=floor(endBox.maxX());x++){
                int state=world.block(x&15,y,z&15);
                if(state!=0&&!StockPlayerWaterTravel.water(state)&&StockPlayerStaticTravel.colliderOverlap(endBox,state,x,y,z)){body.close();return null;}
            }
        return result;
    }

    /** The actual native per-axis inside walk sees fluid independently
     * of solid collision: a waterlogged slab/stair's liquid occupies its
     * native water-height box. Only ordinary stock water's extinguish and
     * a neutral block visit are possible on this certified source. */
    static Boolean inside(TicketedStockLevel level,LiveFluidCurrents fluids,Vec3 from,Vec3 to,Vec3 asked,WorldChunk world,
            NativeResidentChunkReads.Plan plan,NativeResidentChunkReads.Plan walk,PlayerPose pose){
        if(!fluids.ownedBy(level)||(pose!=PlayerPose.STANDING&&pose!=PlayerPose.SWIMMING))return null;
        var visit=new Visits(level,fluids,world,ChunkPos.containing(to.x(),to.z()),walk,pose);
        double dx=to.x()-from.x(),dy=to.y()-from.y(),dz=to.z()-from.z();
        Vec3 p=from;int left=16;
        if(dx==0&&dy==0&&dz==0)left=visit.leg(from,to,left);
        else{
            boolean zFirst=Math.abs(asked.x())<Math.abs(asked.z());
            for(int i=0;i<3;i++){
                int axis=i==0?1:(i==1)==zFirst?2:0;
                double along=axis==0?dx:axis==1?dy:dz;if(along==0)continue;
                var q=new Vec3(p.x()+(axis==0?along:0),p.y()+(axis==1?along:0),p.z()+(axis==2?along:0));
                left=visit.leg(p,q,left);if(left<=0)return null;p=q;
            }
        }
        if(left<=0)return null;
        NativeInsideReads.append(level,plan,walk,from,to,pose.width(1F),pose.height(1F),world.minY(),world.maxYExclusive());
        return visit.touched;
    }
    private static final class Visits {
        final TicketedStockLevel level;final LiveFluidCurrents fluids;final WorldChunk world;final ChunkPos column;
        final NativeResidentChunkReads.Plan walk;final PlayerPose pose;
        final HashSet<BlockPos> seen=new HashSet<>();boolean touched;
        Visits(TicketedStockLevel l,LiveFluidCurrents f,WorldChunk w,ChunkPos c,NativeResidentChunkReads.Plan r,PlayerPose p){level=l;fluids=f;world=w;column=c;walk=r;pose=p;}
        int state(BlockPos at){
            if(at.chunk().pack()!=column.pack()||at.y()<world.minY()||at.y()>=world.maxYExclusive())return -1;
            int s=level.block(at).orElse(-1);if(!allowed(fluids,s))return -1;walk.load(at);return s;
        }
        int leg(Vec3 from,Vec3 to,int left){
            var met=InsideTraversal.intersected(from,to,pose.box(to,1F).deflate((double)1e-5F));
            if(met.ends().size()>=left)return -1;
            var start=pose.box(from,1F);var d=new Vec3(to.x()-from.x(),to.y()-from.y(),to.z()-from.z());
            for(var hit:met.met()){
                var at=hit.position();int s=state(at);if(s<0)return -1;if(s==0)continue;
                boolean fluid=wet(fluids,s),fresh=seen.add(at);
                if(!fluid)continue;
                // Native fluid_met reads the actual upper cell even when
                // an earlier axis visit has already added this block.
                int up=state(at.offset(0,1,0));if(up<0)return -1;
                var l=fluids.fluid(s);float height=fluids.fluid(up).id()==l.id()?1F:l.amount()/9F;
                if(fresh&&InsideContactGeometry.sweptInto(start,d,java.util.List.of(new Aabb(0,0,0,1,height,1)),at))touched=true;
            }
            return left-met.ends().size();
        }
    }
}
