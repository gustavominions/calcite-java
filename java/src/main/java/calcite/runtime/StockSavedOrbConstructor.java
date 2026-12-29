package calcite.runtime;

import calcite.wire.NbtCodec.*;
import java.util.Set;

/** Source-backed ordinary saved XP orb load, with no load-time repair
 * or unprojected custom/rider state. Only the private constructor seed
 * is enabled here; actual award/spawn/hazard paths are unchanged. */
final class StockSavedOrbConstructor {
    private static final Set<String> REQUIRED=Set.of("id","UUID","Pos","Motion","Rotation","Health","Age","Value","Count",
            "fall_distance","Fire","Air","OnGround","Invulnerable","PortalCooldown");
    private static final Set<String> OPTIONAL=Set.of("NoGravity","Silent");
    private StockSavedOrbConstructor(){}
    static boolean canonical(CompoundTag row){return canonical(row,false);}
    /** Only the actual source-lava owner admits its native surviving cold
     * Fire300/Health1 image; ordinary dry push/escape gates stay unchanged. */
    static boolean canonicalLava(CompoundTag row){return canonical(row,true);}
    private static boolean canonical(CompoundTag row,boolean lava){
        var f=row.children();
        if(!new StringTag("minecraft:experience_orb").equals(f.get("id"))||!f.keySet().containsAll(REQUIRED))return false;
        for(String name:f.keySet())if(!REQUIRED.contains(name)&&!OPTIONAL.contains(name))return false;
        if(!(f.get("UUID") instanceof IntArrayTag uuid)||uuid.value().length!=4||
                !(f.get("Health") instanceof ShortTag health)||health.value()<=0||health.value()>5||
                !(f.get("Age") instanceof ShortTag age)||age.value()<0||age.value()>=6000||
                !(f.get("Value") instanceof ShortTag value)||value.value()<=0||
                !(f.get("Count") instanceof IntTag count)||count.value()<=0||
                !(f.get("fall_distance") instanceof DoubleTag fall)||!canonicalNumber(fall.value())||fall.value()<0||
                !(f.get("Fire") instanceof ShortTag fire)||(fire.value()!=-1&&fire.value()!=0&&!(lava&&fire.value()==300&&health.value()==1))||
                !new ShortTag((short)300).equals(f.get("Air"))||!new ByteTag((byte)0).equals(f.get("Invulnerable"))||
                !new IntTag(0).equals(f.get("PortalCooldown"))||!flag(f.get("OnGround")))return false;
        for(String name:OPTIONAL)if(f.containsKey(name)&&!flag(f.get(name)))return false;
        if(!triple(f.get("Pos"),3.0e7,2.0e7,3.0e7)||!triple(f.get("Motion"),10,10,10))return false;
        if(!(f.get("Rotation") instanceof ListTag angles)||angles.elementType()!=5||angles.elements().size()!=2||
                !(angles.elements().get(0) instanceof FloatTag yaw)||!(angles.elements().get(1) instanceof FloatTag pitch)||
                !Float.isFinite(yaw.value())||Math.abs(yaw.value())>=360F||!Float.isFinite(pitch.value())||Math.abs(pitch.value())>90F||
                Float.floatToRawIntBits(yaw.value())==Integer.MIN_VALUE||Float.floatToRawIntBits(pitch.value())==Integer.MIN_VALUE)return false;
        return true;
    }
    private static boolean flag(Tag raw){return raw instanceof ByteTag b&&(b.value()==0||b.value()==1);}
    private static boolean canonicalNumber(double x){return Double.isFinite(x)&&Double.doubleToRawLongBits(x)!=Long.MIN_VALUE;}
    private static boolean triple(Tag raw,double xmax,double ymax,double zmax){
        if(!(raw instanceof ListTag l)||l.elementType()!=6||l.elements().size()!=3||
                !(l.elements().get(0) instanceof DoubleTag x)||!(l.elements().get(1) instanceof DoubleTag y)||
                !(l.elements().get(2) instanceof DoubleTag z))return false;
        return canonicalNumber(x.value())&&canonicalNumber(y.value())&&canonicalNumber(z.value())&&
                Math.abs(x.value())<=xmax&&Math.abs(y.value())<=ymax&&Math.abs(z.value())<=zmax;
    }
}
