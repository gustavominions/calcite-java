package calcite.runtime;

import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlaySoundPackets;
import calcite.world.WorldgenRandom;
import java.util.Map;
import java.util.Set;

/** Saved invulnerable stock slime on a certified dry body cut. Does not grant natural spawning. */
final class StockSavedSlime {
    static final String ID="minecraft:slime";
    private static final Set<String> FIELDS=Set.of("id","UUID","Size","wasOnGround","Pos","Motion","Rotation",
            "Health","OnGround","Invulnerable","Silent","NoAI","NoGravity","PersistenceRequired","LeftHanded",
            "DeathTime","HurtTime","fall_distance","current_impulse_context_reset_grace_time");
    final int size;
    final boolean active;
    StockSlimeAi ai;
    boolean wasGround;
    private int quiet;
    private StockSavedSlime(int size,boolean wasGround,boolean active){this.size=size;this.wasGround=wasGround;this.active=active;}
    static StockSavedSlime read(Map<String,Tag> f){
        if(!FIELDS.containsAll(f.keySet())||!flag(f,"Invulnerable")||!flag(f,"NoAI")&&flag(f,"NoGravity")
                ||!(f.get("Health") instanceof FloatTag h)||!Float.isFinite(h.value())||h.value()<=0)return null;
        if(LiveItemEntities.strictSavedVector(f.get("Pos"))==null||LiveItemEntities.strictSavedVector(f.get("Motion"))==null
                ||!(f.get("Rotation") instanceof ListTag rot&&rot.elementType()==5&&rot.elements().size()==2
                &&rot.elements().get(0) instanceof FloatTag yaw&&Float.isFinite(yaw.value())
                &&rot.elements().get(1) instanceof FloatTag pitch&&Float.isFinite(pitch.value())))return null;
        for(String key:new String[]{"NoAI","Invulnerable","Silent","NoGravity","PersistenceRequired","LeftHanded","OnGround","wasOnGround"})
            if(f.containsKey(key)&&!(f.get(key) instanceof ByteTag b&&(b.value()==0||b.value()==1)))return null;
        for(String key:new String[]{"DeathTime","HurtTime"})
            if(f.containsKey(key)&&!(f.get(key) instanceof ShortTag n&&n.value()==0))return null;
        if(f.containsKey("fall_distance")&&!(f.get("fall_distance") instanceof DoubleTag n&&Double.isFinite(n.value())&&n.value()>=0&&n.value()<=(!flag(f,"NoAI")?2.75:0))
                ||f.containsKey("current_impulse_context_reset_grace_time")&&!(f.get("current_impulse_context_reset_grace_time") instanceof IntTag g&&g.value()==0))return null;
        if(f.containsKey("Size")&&!(f.get("Size") instanceof IntTag))return null;
        int stored=f.get("Size") instanceof IntTag n?n.value():0;
        // Outside this stock range keep the original sidecar. Never scan a large AABB at admission.
        if(stored<0||stored>3)return null;
        return new StockSavedSlime(stored+1,flag(f,"wasOnGround"),!flag(f,"NoAI"));
    }
    static boolean flag(Map<String,Tag> f,String key){return f.get(key) instanceof ByteTag b&&b.value()!=0;}
    float width(){return .52F*size;}
    float eyes(){return .325F*size;}
    boolean held(LiveItemEntities.World world,Vec3 pos,boolean grounded){
        return (grounded?world.simpleDryFloor(pos,width(),width(),SavedBodyMotion.REST,true):
                world.simpleDryAir(pos,width(),width(),SavedBodyMotion.REST))!=null||
                active&&!grounded&&world.simpleDryFloor(pos,width(),width(),SavedBodyMotion.REST,false)!=null;
    }
    LiveResidentMobs.Type type(){return new LiveResidentMobs.Type(width(),width(),size*size,false,10);}
    /** Mob.base_tick_end: a slime has no ambient sound, even when its interval expires. */
    void ambient(WorldgenRandom.Legacy random){
        boolean due=random.nextInt(1000)<quiet;
        quiet=due?-80:quiet+1;
    }
    /** Mob.cube_landing: particle draws precede the two sound-pitch draws even when silent. */
    ResidentIdleAmbient.Sound finish(boolean on,boolean silent,Vec3 at,WorldgenRandom.Legacy random){
        boolean landed=on&&!wasGround;
        wasGround=on;
        if(!landed)return null;
        for(int i=0;i<width()*2F*16F;i++){random.nextFloat();random.nextFloat();}
        float pitch=((random.nextFloat()-random.nextFloat())*.2F+1F)/.8F;
        return silent?null:new ResidentIdleAmbient.Sound(new ResidentIdleAmbient.Kind(
                size==1?"minecraft:entity.slime.squish_small":"minecraft:entity.slime.squish",
                PlaySoundPackets.Source.HOSTILE,.4F*size,0),at,pitch);
    }
    void save(Map<String,Tag> f){
        f.put("Size",new IntTag(size-1));
        f.put("wasOnGround",new ByteTag((byte)(wasGround?1:0)));
    }
}
