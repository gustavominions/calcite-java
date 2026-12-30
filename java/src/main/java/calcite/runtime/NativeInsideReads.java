package calcite.runtime;

import calcite.game.Aabb;
import calcite.game.Vec3;
import calcite.game.InsideTraversal;
import calcite.world.ChunkPos;
import java.io.IOException;

/** Level.read_air (CAL-3242): only an actual FULL air box can elide the
 * source walk. A multi-column cache hit reads nothing and never establishes
 * an order; otherwise retain the actual signed inside_blocks sequence. */
final class NativeInsideReads {
    private NativeInsideReads(){}
    static void direct(NativeResidentChunkReads.Plan plan,Vec3 from,Vec3 to,float width,float height,int minY,int maxY){
        double half=width/2F;
        var end=new Aabb(to.x()-half,to.y(),to.z()-half,to.x()+half,to.y()+height,to.z()+half);
        // The caller has bounded this direct leg below the native 16-step
        // budget. Use the same audited DDA owner as direct projectiles.
        for(var met:InsideTraversal.intersected(from,to,end.deflate((double)1.0e-5F)).met()){
            var at=met.position();if(at.y()>=minY&&at.y()<maxY)plan.load(at);
        }
    }
    static void append(TicketedStockLevel level,NativeResidentChunkReads.Plan plan,NativeResidentChunkReads.Plan fallback,
            Vec3 from,Vec3 to,float width,float height,int minY,int maxY){
        double half=width/2F,loX=Math.min(from.x(),to.x())-half,hiX=Math.max(from.x(),to.x())+half,
                loY=Math.min(from.y(),to.y()),hiY=Math.max(from.y(),to.y())+height,
                loZ=Math.min(from.z(),to.z())-half,hiZ=Math.max(from.z(),to.z())+half;
        double twice=2.0*(double)1.0e-5F;
        boolean exact=loX> -16_000_000.0&&hiX<16_000_000.0&&loY> -16_000_000.0&&hiY<16_000_000.0
                &&loZ> -16_000_000.0&&hiZ<16_000_000.0&&2*half>=twice&&height>=twice;
        double eps=exact?0:.001;
        int x0=floor(loX-eps),x1=floor(hiX+eps),y0=floor(loY-eps),y1=floor(hiY+eps),z0=floor(loZ-eps),z1=floor(hiZ+eps);
        int cx0=x0>>4,cx1=x1>>4,cz0=z0>>4,cz1=z1>>4;
        var center=ChunkPos.containing(to.x(),to.z());
        boolean air=y0>=minY&&y1<maxY;
        if(air&&(cx0!=cx1||cz0!=cz1)){
            // Native box_air across several columns requires the primed
            // exact flat template, not simply a coincidental local air row.
            air=cx0>=center.x()-1&&cx1<=center.x()+1&&cz0>=center.z()-1&&cz1<=center.z()+1&&level.dryFlatAround(center);
        }
        try{
            for(int z=cz0;z<=cz1&&air;z++)for(int x=cx0;x<=cx1&&air;x++){
                var at=new ChunkPos(x,z);var held=level.editable(at);
                air=level.fullResidencyOrder(at)!=0&&held.isPresent()&&held.orElseThrow().world().stockAirRows(y0,y1);
            }
        }catch(IOException ex){air=false;}
        if(air)plan.insideAir(x0,z0,x1,z1,fallback);
        else plan.append(fallback);
    }
    private static int floor(double d){return (int)Math.floor(d);}
}
