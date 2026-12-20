package calcite.world;

import calcite.game.Aabb;
import calcite.game.MovementShapeCatalog;
import calcite.game.Vec3;
import java.io.IOException;
import java.util.*;

/** Port of the regular dry, static-bed subset of Calcite's world/dismount.calx (MIT). */
public final class SavedBedDismount {
    private SavedBedDismount(){}
    private static final double HALF=(double)(.6F/2F),HEIGHT=(double)1.8F,BORDER_EPS=(double)1e-5F;
    private static final double SINE_SCALE=10430.378350470453,FRAC_BIAS=0x1.0p44;
    private static final Set<String> DYES=Set.of("white","orange","magenta","light_blue","yellow","lime","pink","gray","light_gray",
            "cyan","purple","blue","brown","green","red","black");
    private static final int MAGMA=SurfaceAssets.state("minecraft:magma_block");
    private static final Set<String> STATIC=Set.of("minecraft:air","minecraft:cave_air","minecraft:void_air","minecraft:stone",
            "minecraft:cobblestone","minecraft:dirt","minecraft:grass_block","minecraft:oak_planks","minecraft:glass",
            "minecraft:smooth_stone_slab","minecraft:stone_slab","minecraft:oak_slab","minecraft:magma_block");

    @FunctionalInterface public interface States {int at(int x,int y,int z);}
    public record Border(double west,double north,double east,double south) {
        boolean inside(double x,double z){return x>=west&&x<east&&z>=north&&z<south;}
    }
    public record Stand(Vec3 point,float yaw) {}
    private record Direction(int x,int z){
        Direction right(){return new Direction(-z,x);}
        Direction opposite(){return new Direction(-x,-z);}
    }

    public static Optional<Stand> select(States states,MovementShapeCatalog shapes,Border border,BlockPos head,float yaw)throws IOException{
        var registry=VanillaWorldRegistries.v26_4_1();
        var id=states.at(head.x(),head.y(),head.z());
        var primary=registry.blockAt(id);
        if(!regularBed(primary.name())){
            if(!STATIC.contains(primary.name()))throw new IOException("unsupported saved respawn block at recorded bed");
            return Optional.empty(); // ordinary missing/replaced bed node; the owner may use the default spawn
        }
        String facing=property(primary,id,"facing");
        if(!property(primary,id,"part").equals("head")||!property(primary,id,"occupied").equals("false"))
            throw new IOException("saved bed must be a regular unoccupied head");
        var forward=switch(facing){
            case "north"->new Direction(0,-1);case "south"->new Direction(0,1);
            case "east"-> new Direction(1,0);case "west"->new Direction(-1,0);
            default->throw new IOException("saved bed has invalid facing");
        };
        int mate=states.at(head.x()-forward.x(),head.y(),head.z()-forward.z());var foot=registry.blockAt(mate);
        if(!primary.name().equals(foot.name())||!property(foot,mate,"part").equals("foot")||
                !property(foot,mate,"facing").equals(facing)||!property(foot,mate,"occupied").equals("false"))
            throw new IOException("saved bed lacks its matching unoccupied foot");
        boolean bunk=regularBed(registry.blockAt(states.at(head.x(),head.y()-1,head.z())).name());

        // Whitelist the whole small inspected neighborhood: no unknown collision, fluid, hazard,
        // climbing, portal, or context-dependent behavior may silently become safe or fallback.
        for(int x=head.x()-3;x<=head.x()+3;x++)for(int z=head.z()-3;z<=head.z()+3;z++)
            for(int y=head.y()-2;y<=head.y()+4;y++){
                int cell=states.at(x,y,z);var block=registry.blockAt(cell);
                if(ChunkProperties.vanilla26_4_1().fluid(cell)||!(STATIC.contains(block.name())||regularBed(block.name())))
                    throw new IOException("unsupported saved bed collision state: "+block.name());
            }
        var side=forward.right();
        float radians=yaw*((float)(Math.PI/180.0));
        if(side.x()*-sine(radians)+side.z()*cosine(radians)>0F)side=side.opposite();
        int sx=side.x(),sz=side.z(),fx=forward.x(),fz=forward.z();
        int[][] around={{sx,sz},{sx-fx,sz-fz},{sx-2*fx,sz-2*fz},{-2*fx,-2*fz},{-sx-2*fx,-sz-2*fz},
                {-sx-fx,-sz-fz},{-sx,-sz},{-sx+fx,-sz+fz},{fx,fz},{sx+fx,sz+fz}};
        int[][] above={{0,0},{-fx,-fz}};
        for(boolean avoidDanger:new boolean[]{true,false}){
            var stand=atOffsets(states,shapes,border,head,head.y(),around,avoidDanger);
            if(stand.isPresent())return stand;
            if(bunk){
                stand=atOffsets(states,shapes,border,head,head.y()-1,around,avoidDanger);
                if(stand.isPresent())return stand;
            }
            stand=atOffsets(states,shapes,border,head,head.y(),above,avoidDanger);
            if(stand.isPresent())return stand;
        }
        return Optional.empty();
    }
    private static Optional<Stand> atOffsets(States states,MovementShapeCatalog shapes,Border border,
                                            BlockPos origin,int y,int[][] offsets,boolean avoidDanger){
        for(var offset:offsets){
            var stand=safe(states,shapes,border,origin,origin.x()+offset[0],y,origin.z()+offset[1],avoidDanger);
            if(stand.isPresent())return stand;
        }
        return Optional.empty();
    }
    static Optional<Stand> safe(States states,MovementShapeCatalog shapes,Border border,BlockPos origin,
                                int x,int y,int z,boolean avoidDanger){
        int at=states.at(x,y,z);
        if(avoidDanger&&at==MAGMA)return Optional.empty();
        double floor=top(shapes,at);
        if(floor==Double.NEGATIVE_INFINITY){
            double below=top(shapes,states.at(x,y-1,z));
            if(below<1)return Optional.empty();
            floor=below-1;
        }
        if(floor>=1||avoidDanger&&floor<=0.0&&states.at(x,y-1,z)==MAGMA)return Optional.empty();
        double px=x+.5,py=y+floor,pz=z+.5;
        var volume=new Aabb(px-HALF,py,pz-HALF,px+HALF,py+HEIGHT,pz+HALF);
        if(!border.inside(volume.minX(),volume.minZ())||!border.inside(volume.maxX()-BORDER_EPS,volume.maxZ()-BORDER_EPS)||
                collision(shapes,states,volume))return Optional.empty();
        var point=new Vec3(px,py,pz);
        return Optional.of(new Stand(point,bedYaw(origin,point)));
    }
    static boolean dryStatic(String id){return STATIC.contains(id);}
    private static boolean regularBed(String id){
        return id.startsWith("minecraft:")&&id.endsWith("_bed")&&DYES.contains(id.substring(10,id.length()-4));
    }
    static String property(VanillaWorldRegistries.Block block,int id,String key)throws IOException{
        int[] indexes=block.indices(id-block.first());
        for(int i=0;i<indexes.length;i++){
            var p=block.props()[i];
            if(p.name().equals(key))return p.options()[indexes[i]];
        }
        throw new IOException("missing regular bed property "+key);
    }
    private static double top(MovementShapeCatalog s,int id){
        double top=Double.NEGATIVE_INFINITY;
        for(var b:s.byState(id).boxes())top=Math.max(top,b.maxY());
        return top;
    }
    private static boolean collision(MovementShapeCatalog s,States states,Aabb box){
        // Bounded regular static shapes never extend beyond their block's own unit cube.
        for(int x=(int)Math.floor(box.minX());x<=(int)Math.floor(box.maxX());x++)
            for(int y=(int)Math.floor(box.minY());y<=(int)Math.floor(box.maxY());y++)
                for(int z=(int)Math.floor(box.minZ());z<=(int)Math.floor(box.maxZ());z++)
                    for(var part:s.byState(states.at(x,y,z)).boxes())
                        if(box.intersects(part.move(x,y,z)))return true;
        return false;
    }
    private static float sine(double a){long i=(long)(Math.abs(a)*SINE_SCALE+.5)&65535;return a>=0?sinAt(i):-sinAt(i);}
    private static float cosine(double a){return sinAt((long)(Math.abs(a)*SINE_SCALE+16384+.5)&65535);}
    private static float sinAt(long i){
        return switch((int)i){case 0,32768->0F;case 16384->1F;case 49152->-1F;default->(float)StrictMath.sin(i/SINE_SCALE);};
    }
    private static float bedYaw(BlockPos head,Vec3 at){
        double x=head.x()+.5-at.x(),y=head.y()-at.y(),z=head.z()+.5-at.z();
        double length=StrictMath.sqrt(x*x+y*y+z*z);
        if(length>=(double)1e-5F){x/=length;z/=length;}else{x=0;z=0;}
        double theta=(atan(z,x)*57.2957763671875-90.0)%360.0;
        if(theta>=180)theta-=360;if(theta< -180)theta+=360;
        return (float)theta;
    }
    // Original Mth.table_atan2 uses the same fast inverse sqrt and 1/256 table entry.
    private static double atan(double y,double x){
        double d2=x*x+y*y;
        boolean ny=y<0,nx=x<0;
        if(ny)y=-y;if(nx)x=-x;
        boolean steep=y>x;if(steep){double t=x;x=y;y=t;}
        double q=Double.longBitsToDouble(6910469410427058090L-(Double.doubleToRawLongBits(d2)>>1));
        double inverse=q*(1.5-.5*d2*q*q);
        x*=inverse;y*=inverse;
        double yp=FRAC_BIAS+y,entry=StrictMath.asin(((int)Double.doubleToRawLongBits(yp))/256.0);
        double d=y*StrictMath.cos(entry)-x*(yp-FRAC_BIAS);
        double theta=entry+(6+d*d)*d*(1.0/6.0);
        if(steep)theta=StrictMath.PI/2-theta;if(nx)theta=StrictMath.PI-theta;
        return ny?-theta:theta;
    }
}
