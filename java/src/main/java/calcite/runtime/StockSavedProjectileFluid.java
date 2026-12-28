package calcite.runtime;

import calcite.wire.NbtCodec.*;
import java.util.Set;

/** Same private saved constructor/body history fence for the three
 * stock ordinary projectile fluid owners; no live player seed claim. */
final class StockSavedProjectileFluid {
    private StockSavedProjectileFluid(){}
    private static final Set<String> FIELDS=Set.of("id","UUID","Pos","Motion","Rotation","HasBeenShot","LeftOwner",
            "NoGravity","Silent","fall_distance","Fire","Air","OnGround","Invulnerable","PortalCooldown");
    static boolean common(CompoundTag row,Set<String> extra,boolean quietFire){
        var f=row.children();
        for(String key:f.keySet())if(!FIELDS.contains(key)&&!extra.contains(key))return false;
        if(!new ByteTag((byte)1).equals(f.get("HasBeenShot"))||
                LiveItemEntities.strictSavedVector(f.get("Pos"))==null||LiveItemEntities.strictSavedVector(f.get("Motion"))==null)return false;
        for(String flag:java.util.List.of("LeftOwner","NoGravity","Silent"))
            if(f.containsKey(flag)&&!new ByteTag((byte)1).equals(f.get(flag)))return false;
        return def(row,"fall_distance",new DoubleTag(0))
                &&(def(row,"Fire",new ShortTag((short)0))||quietFire&&new ShortTag((short)20).equals(f.get("Fire")))
                &&def(row,"Air",new ShortTag((short)300))&&def(row,"OnGround",new ByteTag((byte)0))
                &&def(row,"Invulnerable",new ByteTag((byte)0))&&def(row,"PortalCooldown",new IntTag(0));
    }
    static boolean def(CompoundTag row,String key,Tag value){
        return !row.children().containsKey(key)||value.equals(row.children().get(key));
    }
}
