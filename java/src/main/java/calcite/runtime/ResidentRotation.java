package calcite.runtime;

import calcite.wire.NbtCodec.*;
import java.util.List;

record ResidentRotation(float yaw,float pitch) {
    private static final System.Logger LOG=System.getLogger(ResidentRotation.class.getName());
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
}
