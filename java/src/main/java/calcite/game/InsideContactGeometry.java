package calcite.game;

import calcite.world.VanillaWorldRegistries;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Objects;

/** Pure stock inside-shape and swept contact math from world/inside.calx.
 * No movement owner, world access, state mutation or block effects. */
public final class InsideContactGeometry {
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final double EPS=1.0e-7;
    private static final List<Aabb> SNOW=List.of(new Aabb(0,0,0,1,(double).9F,1)),
            PORTAL=List.of(pixels(0,6,0,16,12,16)),
            TRIP_ATTACHED=List.of(pixels(0,1,0,16,2.5,16)),
            TRIP_LOOSE=List.of(pixels(0,0,0,16,8,16));
    private static final List<List<Aabb>> LAYERED=List.of(filledCauldron(9),filledCauldron(12),filledCauldron(15));
    private InsideContactGeometry(){}

    /** Native inside_shape: empty means the usual full inside, not an
     * empty collision. Only the immutable stock registry is supported. */
    public static Optional<List<Aabb>> insideShape(int state,double fall){
        String block=REG.blockName(REG.blockType(state));
        return switch(block){
            case "minecraft:powder_snow" -> fall>2.5?Optional.of(SNOW):Optional.empty();
            case "minecraft:end_portal" -> Optional.of(PORTAL);
            case "minecraft:tripwire" -> Optional.of("true".equals(property(state,"attached","false"))?TRIP_ATTACHED:TRIP_LOOSE);
            case "minecraft:water_cauldron","minecraft:powder_snow_cauldron" -> {
                int level=Integer.parseInt(property(state,"level","1"));
                if(level<1||level>3)throw new IllegalArgumentException("outside stock cauldron level");
                yield Optional.of(LAYERED.get(level-1));
            }
            case "minecraft:lava_cauldron" -> Optional.of(LAYERED.get(2));
            default -> Optional.empty();
        };
    }
    private static String property(int state,String name,String fallback){
        String text=REG.commandText(state);
        int at=text.indexOf('[');
        if(at<0)return fallback;
        String key=name+"=";
        for(String token:text.substring(at+1,text.length()-1).split(","))
            if(token.startsWith(key))return token.substring(key.length());
        return fallback;
    }
    private static Aabb pixels(double x0,double y0,double z0,double x1,double y1,double z1){
        return new Aabb(x0/16.0,y0/16.0,z0/16.0,x1/16.0,y1/16.0,z1/16.0);
    }

    /** Native ordered six wall/fill boxes followed by two parts per foot. */
    private static List<Aabb> filledCauldron(double top){
        var boxes=new ArrayList<>(List.of(
                pixels(0,3,0,16,4,16),pixels(0,4,0,2,16,16),pixels(14,4,0,16,16,16),
                pixels(2,4,0,14,16,2),pixels(2,4,14,14,16,16),pixels(2,4,2,14,top,14)));
        for(int z:new int[]{0,12})for(int x:new int[]{0,12}){
            double ix=x==0?2:12,ox=x==0?0:14,oz=z==0?0:14;
            boxes.add(pixels(ox,0,z,ox+2,3,z+4));
            boxes.add(pixels(ix,0,oz,ix+2,3,oz+2));
        }
        return List.copyOf(boxes);
    }

    /** Native AABB.collidedAlongVector against the supplied local boxes.
     * Translate each geometric face first, then expand by half the mover
     * less epsilon, in precisely the native arithmetic order. */
    public static boolean sweptInto(Aabb start,Vec3 motion,List<Aabb> local,BlockPos at){
        Objects.requireNonNull(start);Objects.requireNonNull(motion);Objects.requireNonNull(local);Objects.requireNonNull(at);
        Vec3 from=start.center(),to=new Vec3(from.x()+motion.x(),from.y()+motion.y(),from.z()+motion.z());
        double ix=(start.maxX()-start.minX())*.5-EPS,iy=(start.maxY()-start.minY())*.5-EPS,
                iz=(start.maxZ()-start.minZ())*.5-EPS;
        for(var b:local){
            double x0=b.minX()+at.x()-ix,y0=b.minY()+at.y()-iy,z0=b.minZ()+at.z()-iz,
                    x1=b.maxX()+at.x()+ix,y1=b.maxY()+at.y()+iy,z1=b.maxZ()+at.z()+iz;
            if(contains(x0,y0,z0,x1,y1,z1,to)||contains(x0,y0,z0,x1,y1,z1,from))return true;
            // Do not create and sort another Aabb from these raw bounds:
            // a very thin mover shrinks an already degenerate local box.
            if(InsideTraversal.boxClip(x0,y0,z0,x1,y1,z1,from,to)!=null)return true;
        }
        return false;
    }

    /** Native center_hits_box: origin includes all six faces; otherwise
     * the strict native segment-face clip determines the intersection. */
    public static boolean centerHits(Aabb local,BlockPos at,Vec3 from,Vec3 to){
        double x0=local.minX()+at.x(),y0=local.minY()+at.y(),z0=local.minZ()+at.z(),
                x1=local.maxX()+at.x(),y1=local.maxY()+at.y(),z1=local.maxZ()+at.z();
        if(from.x()>=x0&&from.x()<=x1&&from.y()>=y0&&from.y()<=y1&&from.z()>=z0&&from.z()<=z1)return true;
        return InsideTraversal.boxClip(x0,y0,z0,x1,y1,z1,from,to)!=null;
    }
    private static boolean contains(double x0,double y0,double z0,double x1,double y1,double z1,Vec3 p){
        return p.x()>=x0&&p.x()<x1&&p.y()>=y0&&p.y()<y1&&p.z()>=z0&&p.z()<z1;
    }
}
