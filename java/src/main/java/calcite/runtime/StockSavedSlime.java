package calcite.runtime;

import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlaySoundPackets;
import calcite.world.WorldgenRandom;
import java.util.Map;
import java.util.Set;

/** Saved stock slime on a certified dry body cut. Does not grant natural spawning. */
final class StockSavedSlime {
    static final String ID="minecraft:slime";
    private static final Set<String> FIELDS=Set.of("id","UUID","Size","wasOnGround","Pos","Motion","Rotation",
            "Health","OnGround","Invulnerable","Silent","NoAI","NoGravity","PersistenceRequired","LeftHanded",
            "DeathTime","HurtTime","fall_distance","current_impulse_context_reset_grace_time",
            "last_hurt_by_mob","ticks_since_last_hurt_by_mob","last_hurt_by_player","last_hurt_by_player_memory_time","attributes");
    final int size;
    final boolean active,damageable;
    final boolean stillSpeed;
    StockSlimeAi ai;
    boolean wasGround;
    private int quiet;
    private StockSavedSlime(int size,boolean wasGround,boolean active,boolean damageable,boolean stillSpeed){this.size=size;this.wasGround=wasGround;this.active=active;this.damageable=damageable;this.stillSpeed=stillSpeed;}
    static StockSavedSlime read(Map<String,Tag> f){
        boolean durable=flag(f,"Invulnerable"),idle=flag(f,"NoAI");
        if(!FIELDS.containsAll(f.keySet())||!idle&&flag(f,"NoGravity")
                ||!(f.get("Health") instanceof FloatTag h)||!Float.isFinite(h.value())||h.value()<0||durable&&h.value()==0)return null;
        if(!durable&&idle&&flag(f,"wasOnGround")!=flag(f,"OnGround"))return null;
        for(String key:new String[]{"last_hurt_by_mob","last_hurt_by_player"}){
            if(f.containsKey(key)&&(durable||calcite.game.EntityUuids.read(f.get(key))==null))return null;
        }
        for(String key:new String[]{"ticks_since_last_hurt_by_mob","last_hurt_by_player_memory_time"}){
            if(f.containsKey(key)&&(durable||!(f.get(key) instanceof IntTag n)||n.value()<0))return null;
        }
        if(f.containsKey("last_hurt_by_mob")!=f.containsKey("ticks_since_last_hurt_by_mob")
                ||f.containsKey("last_hurt_by_player")!=f.containsKey("last_hurt_by_player_memory_time"))return null;
        if(LiveItemEntities.strictSavedVector(f.get("Pos"))==null||LiveItemEntities.strictSavedVector(f.get("Motion"))==null
                ||!(f.get("Rotation") instanceof ListTag rot&&rot.elementType()==5&&rot.elements().size()==2
                &&rot.elements().get(0) instanceof FloatTag yaw&&Float.isFinite(yaw.value())
                &&rot.elements().get(1) instanceof FloatTag pitch&&Float.isFinite(pitch.value())))return null;
        for(String key:new String[]{"NoAI","Invulnerable","Silent","NoGravity","PersistenceRequired","LeftHanded","OnGround","wasOnGround"})
            if(f.containsKey(key)&&!(f.get(key) instanceof ByteTag b&&(b.value()==0||b.value()==1)))return null;
        if(f.containsKey("DeathTime")&&!(f.get("DeathTime") instanceof ShortTag n&&n.value()>=0
                &&n.value()<20&&(!durable&&h.value()==0||n.value()==0)))return null;
        if(f.containsKey("HurtTime")&&!(f.get("HurtTime") instanceof ShortTag n&&n.value()>=0&&n.value()<=10&&(!durable||n.value()==0)))return null;
        if(f.containsKey("fall_distance")&&!(f.get("fall_distance") instanceof DoubleTag n&&Double.isFinite(n.value())&&n.value()>=0&&n.value()<=(!flag(f,"NoAI")?2.75:0))
                ||f.containsKey("current_impulse_context_reset_grace_time")&&!(f.get("current_impulse_context_reset_grace_time") instanceof IntTag g&&g.value()==0))return null;
        if(f.containsKey("Size")&&!(f.get("Size") instanceof IntTag))return null;
        int stored=f.get("Size") instanceof IntTag n?n.value():0;
        // Outside this stock range keep the original sidecar. Never scan a large AABB at admission.
        if(stored<0||stored>3||h.value()>(stored+1)*(stored+1))return null;
        boolean stillSpeed=f.containsKey("attributes");
        // Native CAL-3242 stationary stock case: only one exact zero base.
        // No modifiers, arbitrary values or other attribute authority.
        if(stillSpeed&&(idle||!(f.get("attributes") instanceof ListTag attrs)||attrs.elementType()!=10||attrs.elements().size()!=1
                ||!(attrs.elements().getFirst() instanceof CompoundTag attr)||!attr.children().keySet().equals(Set.of("id","base"))
                ||!new StringTag("minecraft:movement_speed").equals(attr.children().get("id"))
                ||!(attr.children().get("base") instanceof DoubleTag b)||Double.doubleToRawLongBits(b.value())!=0))return null;
        return new StockSavedSlime(stored+1,flag(f,"wasOnGround"),!flag(f,"NoAI"),!durable,stillSpeed);
    }
    static boolean flag(Map<String,Tag> f,String key){return f.get(key) instanceof ByteTag b&&b.value()!=0;}
    float width(){return .52F*size;}
    float movementSpeed(){return stillSpeed?0F:.2F+.1F*size;}
    float eyes(){return .325F*size;}
    boolean held(LiveItemEntities.World world,Vec3 pos,boolean grounded){
        return (grounded?world.simpleDryFloor(pos,width(),width(),SavedBodyMotion.REST,true):
                world.simpleDryAir(pos,width(),width(),SavedBodyMotion.REST))!=null||
                (active||damageable)&&!grounded&&world.simpleDryFloor(pos,width(),width(),SavedBodyMotion.REST,false)!=null
                ||active&&world.simpleDrySlimeCeiling(pos,width(),SavedBodyMotion.REST,grounded)!=null;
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
    ResidentIdleAmbient.Sound struck(boolean dead,boolean silent,Vec3 at,WorldgenRandom.Legacy random){
        // Mob.hurt uses voice_pitch (ordinary adult), not cube_pitch.
        if(!dead)quiet=-80;
        float pitch=(random.nextFloat()-random.nextFloat())*.2F+1F;
        String name="minecraft:entity.slime."+(dead?"death":"hurt")+(size==1?"_small":"");
        return silent?null:new ResidentIdleAmbient.Sound(new ResidentIdleAmbient.Kind(name,PlaySoundPackets.Source.HOSTILE,.4F*size,0),at,pitch);
    }
    record Child(Vec3 position,float yaw){}
    record Split(int size,java.util.List<Child> children,WorldgenRandom.Legacy.State after){}
    Split split(Vec3 at,WorldgenRandom.Legacy.State before){
        if(size<=1)return new Split(0,java.util.List.of(),before);
        var random=WorldgenRandom.Legacy.fromState(before);
        float spacing=width()/2F;
        int count=2+random.nextInt(3);
        var children=new java.util.ArrayList<Child>(count);
        for(int i=0;i<count;i++){
            float xd=(i%2-.5F)*spacing,zd=(i/2-.5F)*spacing;
            children.add(new Child(new Vec3(at.x()+xd,at.y()+.5,at.z()+zd),random.nextFloat()*360F));
        }
        return new Split(size/2,java.util.List.copyOf(children),random.snapshot());
    }
    void save(Map<String,Tag> f){
        f.put("Size",new IntTag(size-1));
        f.put("wasOnGround",new ByteTag((byte)(wasGround?1:0)));
    }
}
