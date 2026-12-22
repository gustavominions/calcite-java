package calcite.runtime;

import calcite.wire.NbtCodec.*;
import java.util.List;

record ResidentRotation(float yaw,float pitch) {
    private static final System.Logger LOG=System.getLogger(ResidentRotation.class.getName());
    private static final double FRAC_BIAS=0x1.0p44;
    static final ResidentRotation ZERO=new ResidentRotation(0,0);

    static ResidentRotation load(Tag rotation) {
        return load(rotation,ZERO);
    }

    static ResidentRotation load(Tag rotation,ResidentRotation prior) {
        if(rotation instanceof ListTag list){
            Float yaw=null;
            for(var element:list.elements()){
                Float value=switch(element){
                    case ByteTag n -> (float)n.value();
                    case ShortTag n -> (float)n.value();
                    case IntTag n -> (float)n.value();
                    case LongTag n -> (float)n.value();
                    case FloatTag n -> n.value();
                    case DoubleTag n -> (float)n.value();
                    default -> null;
                };
                if(value==null)continue;
                if(yaw==null)yaw=value;
                else return angles(yaw,value,prior);
            }
        }else if(rotation instanceof ByteArrayTag tag){
            var a=tag.value();
            if(a.length>=2)return angles(a[0],a[1],prior);
        }else if(rotation instanceof IntArrayTag tag){
            var a=tag.value();
            if(a.length>=2)return angles(a[0],a[1],prior);
        }else if(rotation instanceof LongArrayTag tag){
            var a=tag.value();
            if(a.length>=2)return angles(a[0],a[1],prior);
        }
        return ZERO;
    }

    private static ResidentRotation angles(float yaw,float pitch,ResidentRotation prior){
        if(!Float.isFinite(yaw)){discard(yaw);yaw=prior.yaw;}
        if(!Float.isFinite(pitch)){discard(pitch);pitch=prior.pitch;}
        return new ResidentRotation((yaw==0?0:yaw)%360,Math.clamp((pitch==0?0:pitch)%360,-90,90));
    }

    private static void discard(float angle){
        LOG.log(System.Logger.Level.ERROR,"Invalid entity rotation: "+angle+", discarding.");
    }

    ListTag save() {return new ListTag(5,List.of(new FloatTag(yaw),new FloatTag(pitch)));}

    static float direction(double y,double x){
        double length2=x*x+y*y;
        if(Double.isNaN(length2))return Float.NaN;
        boolean nx=x<0,ny=y<0;
        if(nx)x=-x;
        if(ny)y=-y;
        boolean steep=y>x;
        if(steep){double swap=x;x=y;y=swap;}
        double q=Double.longBitsToDouble(6910469410427058090L-(Double.doubleToRawLongBits(length2)>>1));
        double inverse=q*(1.5-.5*length2*q*q);
        x*=inverse;y*=inverse;
        double yp=FRAC_BIAS+y;
        int step=(int)Double.doubleToRawLongBits(yp);
        if(step<0||step>256)return 0;
        double phi=StrictMath.asin(step/256.0);
        double delta=y*StrictMath.cos(phi)-x*(yp-FRAC_BIAS);
        double angle=phi+(6+delta*delta)*delta*(1.0/6.0);
        if(steep)angle=Math.PI/2-angle;
        if(nx)angle=Math.PI-angle;
        return (float)((ny?-angle:angle)*57.2957763671875);
    }
}
