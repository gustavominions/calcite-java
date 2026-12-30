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
        var raw=read(rotation);
        if(raw==null)return ZERO;
        var turn=raw.finiteOr(prior);
        return new ResidentRotation((turn.yaw==0?0:turn.yaw)%360,Math.clamp((turn.pitch==0?0:turn.pitch)%360,-90,90));
    }

    // The saved pair before load applies its yaw remainder or snapTo clamps pitch.
    static ResidentRotation read(Tag rotation) {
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
                else return new ResidentRotation(yaw,value);
            }
        }else if(rotation instanceof ByteArrayTag tag){
            var a=tag.value();
            if(a.length>=2)return new ResidentRotation(a[0],a[1]);
        }else if(rotation instanceof IntArrayTag tag){
            var a=tag.value();
            if(a.length>=2)return new ResidentRotation(a[0],a[1]);
        }else if(rotation instanceof LongArrayTag tag){
            var a=tag.value();
            if(a.length>=2)return new ResidentRotation(a[0],a[1]);
        }
        return null;
    }

    private ResidentRotation finiteOr(ResidentRotation prior){
        float y=yaw,p=pitch;
        if(!Float.isFinite(y)){discard(y);y=prior.yaw;}
        if(!Float.isFinite(p)){discard(p);p=prior.pitch;}
        return new ResidentRotation(y,p);
    }

    ResidentRotation setOn(ResidentRotation prior){
        var turn=finiteOr(prior);
        return new ResidentRotation(turn.yaw,Float.isFinite(pitch)?Math.clamp(pitch%360f,-90f,90f):prior.pitch);
    }

    private static void discard(float angle){
        LOG.log(System.Logger.Level.ERROR,"Invalid entity rotation: "+angle+", discarding.");
    }

    ListTag save() {return new ListTag(5,List.of(new FloatTag(yaw),new FloatTag(pitch)));}

    static float direction(double y,double x){return (float)(radians(y,x)*57.2957763671875);}
    /** Native table_atan2 result before the caller rounds degrees to float. */
    static double radians(double y,double x){
        double length2=x*x+y*y;
        if(Double.isNaN(length2))return Double.NaN;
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
        return ny?-angle:angle;
    }
}
