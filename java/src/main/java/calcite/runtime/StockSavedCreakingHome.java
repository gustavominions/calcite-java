package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.world.ChunkPos;
import java.util.*;

/** Selected native Creaking home from an actual saved root, NOT a living AI projection. */
final class StockSavedCreakingHome {
    record Body(UUID uuid,BlockPos home){}
    private StockSavedCreakingHome(){}
    static Body read(CompoundTag saved,ChunkPos owner){return read(saved,owner,false);}
    static Body terminalRoot(CompoundTag saved,ChunkPos owner){
        return terminalDeath(saved)<0?null:read(saved,owner,true);
    }
    private static Body read(CompoundTag saved,ChunkPos owner,boolean terminal){
        var f=saved.children();
        if(!(f.get("id") instanceof StringTag name)||!name.value().equals("minecraft:creaking"))return null;
        // Keep custom/compound/unknown body ownership outside the roster.
        for(String key:List.of("Passengers","RootVehicle","Vehicle","Leash","leash","data","NoPhysics","Scale","scale","Pose"))
            if(f.containsKey(key))return null;
        var uuid=LiveItemEntities.uuid(f.get("UUID"));
        if(uuid==null||!(f.get("home_pos") instanceof IntArrayTag at)||at.value().length!=3)return null;
        var p=triple(f.get("Pos"));var velocity=triple(f.get("Motion"));
        if(p==null||velocity==null||Math.abs(p.x())>3.0000512e7||Math.abs(p.z())>3.0000512e7
                ||Math.abs(p.y())>2.0e7||!ChunkPos.containing(p.x(),p.z()).equals(owner))return null;
        if(!(f.get("Rotation") instanceof ListTag angles)||angles.elements().size()!=2
                ||!(angles.elements().get(0) instanceof FloatTag yaw)||!Float.isFinite(yaw.value())
                ||!(angles.elements().get(1) instanceof FloatTag pitch)||!Float.isFinite(pitch.value()))return null;
        // A saved alive stock root supplies this identity. The separate
        // tearing/death state and home-bound Brain cannot be projected by
        // the ordinary Java resident owner.
        if(!(f.get("Health") instanceof FloatTag health)||!Float.isFinite(health.value())||(!terminal&&health.value()<=0))return null;
        if(!terminal&&f.containsKey("DeathTime")&&(!(f.get("DeathTime") instanceof ShortTag death)||death.value()!=0))return null;
        if(f.containsKey("Brain")&&!(f.get("Brain") instanceof CompoundTag))return null;
        var xyz=at.value();return new Body(uuid,new BlockPos(xyz[0],xyz[1],xyz[2]));
    }
    private static final Set<String> TERMINAL_REQUIRED=Set.of("id","UUID","Pos","Motion","Rotation","home_pos",
            "Health","HurtTime","DeathTime","fall_distance","Fire","Air","OnGround","Invulnerable","PortalCooldown",
            "AbsorptionAmount","current_impulse_context_reset_grace_time","attributes","FallFlying","Brain",
            "CanPickUpLoot","PersistenceRequired","LeftHanded","NoAI");
    private static final Set<String> TERMINAL_OPTIONAL=Set.of("NoGravity","Silent");
    private static final CompoundTag EMPTY_BRAIN=new CompoundTag(Map.of("memories",new CompoundTag(Map.of())));
    /** Only a fully canonical stock NoAI root can run the ordinary cold
     * non-tearing death counter; all other native Brain/body state stays opaque. */
    static int terminalDeath(CompoundTag saved){
        var f=saved.children();
        if(!f.keySet().containsAll(TERMINAL_REQUIRED))return -1;
        for(String key:f.keySet())if(!TERMINAL_REQUIRED.contains(key)&&!TERMINAL_OPTIONAL.contains(key))return -1;
        if(!(f.get("Health") instanceof FloatTag h)||!(f.get("DeathTime") instanceof ShortTag d))return -1;
        int death=d.value();
        if(!(h.value()==1.0F&&death==0||h.value()==0.0F&&death>=1&&death<20))return -1;
        if(!new ByteTag((byte)1).equals(f.get("NoAI"))
                ||!(f.get("OnGround") instanceof ByteTag ground&&(ground.value()==0||ground.value()==1))
                ||!new ByteTag((byte)0).equals(f.get("FallFlying"))||!new DoubleTag(0).equals(f.get("fall_distance"))
                ||!new FloatTag(0).equals(f.get("AbsorptionAmount"))||!new ShortTag((short)0).equals(f.get("HurtTime"))
                ||!new ShortTag((short)0).equals(f.get("Fire"))||!new ShortTag((short)300).equals(f.get("Air"))
                ||!new IntTag(0).equals(f.get("PortalCooldown"))
                ||!new IntTag(0).equals(f.get("current_impulse_context_reset_grace_time")))return -1;
        for(String key:List.of("Invulnerable","CanPickUpLoot","LeftHanded"))
            if(!new ByteTag((byte)0).equals(f.get(key)))return -1;
        if(!new ByteTag((byte)1).equals(f.get("PersistenceRequired")))return -1;
        if(f.containsKey("NoGravity")&&!new ByteTag((byte)1).equals(f.get("NoGravity")))return -1;
        if(f.containsKey("Silent")&&!(f.get("Silent") instanceof ByteTag b&&(b.value()==0||b.value()==1)))return -1;
        if(!(f.get("attributes") instanceof ListTag a)||!a.elements().isEmpty()||!EMPTY_BRAIN.equals(f.get("Brain")))return -1;
        var motion=triple(f.get("Motion"));var position=triple(f.get("Pos"));
        // Saved numeric loads canonicalize signed zero; require canonical
        // body/angle input rather than claiming an unchanged raw negative zero.
        if(motion==null||!canonicalDelta(motion.x())||!canonicalDelta(motion.y())||!canonicalDelta(motion.z())||position==null
                ||negativeZero(position.x())||negativeZero(position.y())||negativeZero(position.z()))return -1;
        if(!(f.get("Rotation") instanceof ListTag a0)||a0.elements().size()!=2
                ||!(a0.elements().get(0) instanceof FloatTag yaw)||Float.floatToRawIntBits(yaw.value())==Integer.MIN_VALUE
                ||!(a0.elements().get(1) instanceof FloatTag pitch)||Float.floatToRawIntBits(pitch.value())==Integer.MIN_VALUE)return -1;
        return death;
    }
    private static boolean negativeZero(double v){return Double.doubleToRawLongBits(v)==Long.MIN_VALUE;}
    // Under the source's load cap (abs>10 => zero); only bounded
    // retained motion is admitted here, not that separate load rewrite.
    private static boolean canonicalDelta(double value){return Math.abs(value)<=1.0&&!negativeZero(value);}
    static boolean grounded(CompoundTag row){return new ByteTag((byte)1).equals(row.children().get("OnGround"));}
    static Vec3 position(CompoundTag row){return triple(row.children().get("Pos"));}
    static boolean silent(CompoundTag row){return new ByteTag((byte)1).equals(row.children().get("Silent"));}
    /** Living.ai_start_as(..., true) clamps each absolute delta below
     * the f64 .003 threshold even though Mob.tick_rest skips travel.
     * This is not the client-controlled (0.98 decay) path. */
    static CompoundTag snappedMotion(CompoundTag row){
        var prior=triple(row.children().get("Motion"));
        var next=new Vec3(snap(prior.x()),snap(prior.y()),snap(prior.z()));
        if(prior.equals(next))return row;
        var f=new LinkedHashMap<>(row.children());
        f.put("Motion",new ListTag(6,List.of(new DoubleTag(next.x()),new DoubleTag(next.y()),new DoubleTag(next.z()))));
        return new CompoundTag(f);
    }
    private static double snap(double v){return Math.abs(v)<.003?0.0:v;}
    static CompoundTag deathTurn(CompoundTag row,int death){
        var f=new LinkedHashMap<>(snappedMotion(row).children());f.put("Health",new FloatTag(0));f.put("DeathTime",new ShortTag((short)death));
        return new CompoundTag(f);
    }
    private static Vec3 triple(Tag raw){
        if(!(raw instanceof ListTag list)||list.elements().size()!=3
                ||!(list.elements().get(0) instanceof DoubleTag x)||!Double.isFinite(x.value())
                ||!(list.elements().get(1) instanceof DoubleTag y)||!Double.isFinite(y.value())
                ||!(list.elements().get(2) instanceof DoubleTag z)||!Double.isFinite(z.value()))return null;
        return new Vec3(x.value(),y.value(),z.value());
    }
}
