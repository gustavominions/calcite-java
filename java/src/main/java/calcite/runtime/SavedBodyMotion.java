package calcite.runtime;

import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;

/** Entity.load's Motion, before the first tick or a player join teleport. */
final class SavedBodyMotion {
    static final Vec3 REST=new Vec3(0,0,0);
    private SavedBodyMotion(){}

    static Vec3 load(Tag tag,Vec3 prior) {
        var v=vector(tag);
        return v==null?REST:motion(v.x(),v.y(),v.z(),prior);
    }
    static Vec3 vector(Tag tag){
        if(tag instanceof ListTag list){
            var axes=new double[3];
            int count=0;
            for(var element:list.elements()){
                var number=SavedPlayerPosition.number(element);
                if(number!=null)axes[count++]=number.doubleValue();
                if(count==3)return new Vec3(axes[0],axes[1],axes[2]);
            }
        }else if(tag instanceof ByteArrayTag array){
            var a=array.value();
            if(a.length>=3)return new Vec3(a[0],a[1],a[2]);
        }else if(tag instanceof IntArrayTag array){
            var a=array.value();
            if(a.length>=3)return new Vec3(a[0],a[1],a[2]);
        }else if(tag instanceof LongArrayTag array){
            var a=array.value();
            if(a.length>=3)return new Vec3(a[0],a[1],a[2]);
        }
        return null;
    }
    private static Vec3 motion(double x,double y,double z,Vec3 prior){
        if(Double.isNaN(x)||Double.isNaN(y)||Double.isNaN(z))return prior;
        return new Vec3(axis(x),axis(y),axis(z));
    }
    private static double axis(double v){return v==0||Math.abs(v)>10?0:v;}
}
