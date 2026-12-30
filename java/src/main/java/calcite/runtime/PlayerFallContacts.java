package calcite.runtime;

import calcite.game.*;
import calcite.world.VanillaWorldRegistries;
import java.util.*;

/** Calx fall_on_way: a player's straight accepted displacement, not a resident's clipped axial pieces. */
final class PlayerFallContacts {
    private static final double INNER=(double)1.0e-5F, FACE=1.0e-7;
    private static final Aabb UNIT=new Aabb(0,0,0,1,1,1);
    private static final List<Aabb> UNIT_SHAPE=List.of(UNIT);
    // The pinned 26.4.1 fall_damage_resetting tag: climbable plus sweet berries and cobweb.
    static final Set<String> RESET=Set.of("minecraft:ladder","minecraft:vine","minecraft:scaffolding",
            "minecraft:weeping_vines","minecraft:weeping_vines_plant","minecraft:twisting_vines",
            "minecraft:twisting_vines_plant","minecraft:cave_vines","minecraft:cave_vines_plant",
            "minecraft:sweet_berry_bush","minecraft:cobweb");
    private static final byte[] FACTS=facts();
    private static final int NETHER_PORTAL=VanillaWorldRegistries.v26_4_1().blockTypeId("minecraft:nether_portal");
    private static byte[] facts(){
        var reg=VanillaWorldRegistries.v26_4_1();
        byte[] out=new byte[reg.blockTypeCount()];
        for(int block=0;block<out.length;block++){
            String name=reg.blockName(block);
            if(RESET.contains(name))out[block]=1;
            else if(name.equals("minecraft:end_portal")||name.equals("minecraft:end_gateway"))out[block]=2;
        }
        return out;
    }
    record Contact(boolean water,boolean reset){}
    /** Native Network.fall_on_way on an already accepted physical player
     * move. The source asks every intersected cell, also after both reset
     * and water were found, with fluid height's above read in place.
     * This receipt never loads a new holder or owns a portal transition. */
    static Contact onWay(TicketedStockLevel level,FluidCurrents.Blocks blocks,Vec3 from,AuthoritativeMovement.Snapshot motion,double fall){
        var to=motion.position();var target=motion.box();
        if(blocks instanceof LiveFluidCurrents){
            // Network uses (x-dx,y-dy,z-dz) as its direct source origin.
            var nativeFrom=new Vec3(to.x()-(to.x()-from.x()),to.y()-(to.y()-from.y()),to.z()-(to.z()-from.z()));
            var nativeStart=motion.profile().body().pose().box(nativeFrom,motion.profile().body().scale());
            var delta=new Vec3(to.x()-nativeFrom.x(),to.y()-nativeFrom.y(),to.z()-nativeFrom.z());
            var plan=new NativeResidentChunkReads.Plan(k->level.fullResidencyOrder(calcite.world.ChunkPos.unpack(k)));
            boolean wet=false,reset=false,valid=true;
            var reg=VanillaWorldRegistries.v26_4_1();
            try{
                for(var met:InsideTraversal.intersected(nativeFrom,to,target).met()){
                    var at=met.position();var state=level.block(at);
                    if(state.isEmpty()){valid=false;break;}
                    plan.load(at);
                    int id=state.getAsInt();if(id==0)continue;
                    int type=reg.blockType(id);
                    if(type==NETHER_PORTAL){valid=false;break;}
                    byte fact=FACTS[type];
                    if(fact==2||fact==1&&BlockRaycast.shape(InsideContactGeometry.insideShape(id,fall).orElse(UNIT_SHAPE),nativeFrom,to,at).isPresent()){
                        reset=true;fall=0;
                    }
                    var liquid=blocks.fluid(id);
                    if(!blocks.water(liquid.id()))continue;
                    // FluidState.getHeight performs its above state query
                    // whether or not a previous water cell already touched.
                    var above=at.offset(0,1,0);var upper=level.block(above);
                    if(upper.isEmpty()){valid=false;break;}
                    plan.load(above);
                    float height=blocks.fluid(upper.getAsInt()).id()==liquid.id()?1F:liquid.amount()/9F;
                    if(InsideContactGeometry.sweptInto(nativeStart,delta,List.of(new Aabb(0,0,0,1,height,1)),at))wet=true;
                }
            }catch(IllegalArgumentException unproved){valid=false;}
            if(valid&&level.acceptResidentReads(plan))return new Contact(wet,reset);
        }
        return onWay(blocks,from,to,target); // prior bounded owner on unsupported / absent terrain
    }
    static Contact onWay(FluidCurrents.Blocks blocks,Vec3 from,Vec3 to,Aabb target){
        var delta=new Vec3(to.x()-from.x(),to.y()-from.y(),to.z()-from.z());
        var size=new Vec3(target.maxX()-target.minX(),target.maxY()-target.minY(),target.maxZ()-target.minZ());
        var back=target.move(-delta.x(),-delta.y(),-delta.z());
        var walk=new Reader(blocks,from,to,back.center(),target.center(),size);
        walk.group(back);
        // Native intersected uses the furthest corner (not the centre line) to enumerate candidates.
        if(delta.x()*delta.x()+delta.y()*delta.y()+delta.z()*delta.z()>=(double)(1.0e-5F*1.0e-5F)){
            Vec3 k=corner(delta);
            var center=target.center();
            var end=new Vec3(center.x()+size.x()*.5*k.x(),center.y()+size.y()*.5*k.y(),center.z()+size.z()*.5*k.z());
            var start=new Vec3(end.x()-delta.x(),end.y()-delta.y(),end.z()-delta.z());
            int[] p={floor(start.x()),floor(start.y()),floor(start.z())};
            int[] sign={sign(delta.x()),sign(delta.y()),sign(delta.z())};
            double[] step=new double[3],next=new double[3];
            for(int i=0;i<3;i++){
                double a=at(start,i);
                step[i]=sign[i]==0?Double.MAX_VALUE:sign[i]/at(delta,i);
                next[i]=step[i]*(sign[i]>0?1-(a-Math.floor(a)):a-Math.floor(a));
            }
            while(!walk.complete()&&(next[0]<=1||next[1]<=1||next[2]<=1)){
                int i=next[0]<next[1]?(next[0]<next[2]?0:2):(next[1]<next[2]?1:2);
                p[i]+=sign[i];next[i]+=step[i];
                var pos=new BlockPos(p[0],p[1],p[2]);
                var hit=BlockRaycast.shape(UNIT_SHAPE,start,end,pos);
                if(hit.isEmpty())continue;
                var where=hit.get().point();
                int x=floor(nudge(where.x(),p[0])-size.x()*k.x()),
                    y=floor(nudge(where.y(),p[1])-size.y()*k.y()),
                    z=floor(nudge(where.z(),p[2])-size.z()*k.z());
                walk.group(new Aabb(p[0],p[1],p[2],x,y,z));
            }
        }
        walk.group(target);
        return new Contact(walk.wet,walk.reset);
    }
    private static final class Reader{
        final FluidCurrents.Blocks blocks;
        final Vec3 from,to,boxFrom,boxTo,size;
        final Set<BlockPos> seen=new HashSet<>();
        boolean wet,reset;
        Reader(FluidCurrents.Blocks blocks,Vec3 from,Vec3 to,Vec3 boxFrom,Vec3 boxTo,Vec3 size){
            this.blocks=blocks;this.from=from;this.to=to;this.boxFrom=boxFrom;this.boxTo=boxTo;this.size=size;
        }
        boolean complete(){return wet&&reset;}
        void group(Aabb group){
            for(int z=floor(group.minZ());z<=floor(group.maxZ())&&!complete();z++)
                for(int y=floor(group.minY());y<=floor(group.maxY())&&!complete();y++)
                    for(int x=floor(group.minX());x<=floor(group.maxX())&&!complete();x++){
                        var p=new BlockPos(x,y,z);
                        if(!seen.add(p)||!blocks.loaded(x>>4,z>>4,y))continue;
                        int s=blocks.state(p);
                        if(s==0)continue;
                        byte fact=FACTS[VanillaWorldRegistries.v26_4_1().blockType(s)];
                        if(!reset&&(fact==2||fact==1&&BlockRaycast.shape(UNIT_SHAPE,from,to,p).isPresent()))reset=true;
                        if(wet)continue;
                        var fluid=blocks.fluid(s);
                        if(!blocks.water(fluid.id()))continue;
                        var expanded=new Aabb(0,0,0,1,FluidCurrents.height(blocks,p,fluid),1)
                                .inflate(size.x()*.5-FACE,size.y()*.5-FACE,size.z()*.5-FACE);
                        var absolute=expanded.move(x,y,z);
                        if(absolute.contains(boxFrom)||absolute.contains(boxTo)
                                ||BlockRaycast.shape(List.of(expanded),boxFrom,boxTo,p).isPresent())wet=true;
                    }
        }
    }
    private static Vec3 corner(Vec3 d){
        double x=Math.abs(d.x()),y=Math.abs(d.y()),z=Math.abs(d.z());
        int sx=d.x()>=0?1:-1,sy=d.y()>=0?1:-1,sz=d.z()>=0?1:-1;
        if(x<=y&&x<=z)return new Vec3(-sx,-sz,sy);
        if(y<=z)return new Vec3(sz,-sy,-sx);
        return new Vec3(-sy,sx,-sz);
    }
    private static int floor(double x){return (int)Math.floor(x);}
    private static int sign(double v){return v>0?1:v<0?-1:0;}
    private static double nudge(double at,int cell){return Math.max((float)cell+1.0e-5F,Math.min(at,cell+1.0-INNER));}
    private static double at(Vec3 v,int axis){return axis==0?v.x():axis==1?v.y():v.z();}
}
