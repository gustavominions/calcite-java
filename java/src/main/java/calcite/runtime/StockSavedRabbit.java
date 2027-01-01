package calcite.runtime;

import calcite.game.AnimalGrowth;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.world.WorldgenRandom;
import java.util.Map;
import java.util.Set;

/** Explicit ordinary non-evil saved rabbit in quiet dry air. No AI,
 * construction, attack, interaction, target or cross-holder authority. */
final class StockSavedRabbit {
    static final String ID="minecraft:rabbit";
    static final LiveResidentMobs.Type TYPE=new LiveResidentMobs.Type(.49F,.6F,3F,false,.24F,.4F,8);
    private static final Set<String> FIELDS=Set.of("id","UUID","Pos","Motion","Rotation","RabbitType","MoreCarrotTicks",
            "Age","ForcedAge","InLove","AgeLocked","Health","Air","Fire","OnGround","Invulnerable","Silent",
            "NoAI","NoGravity","PersistenceRequired","LeftHanded","CanPickUpLoot","DeathTime","HurtTime",
            "AbsorptionAmount","PortalCooldown","fall_distance","current_impulse_context_reset_grace_time","invulnerable_time");
    final int variant,carrots;
    private int quiet;
    private StockSavedRabbit(int variant,int carrots){this.variant=variant;this.carrots=carrots;}
    private static boolean same(Map<String,Tag> f,String key,Tag expected){return expected.equals(f.get(key));}
    private static boolean optional(Map<String,Tag> f,String key,Tag expected){return !f.containsKey(key)||same(f,key,expected);}
    static StockSavedRabbit read(Map<String,Tag> f){
        if(!FIELDS.containsAll(f.keySet())||!(f.get("RabbitType") instanceof IntTag type&&type.value()>=0&&type.value()<=5)
                ||!(f.get("MoreCarrotTicks") instanceof IntTag carrot&&carrot.value()>=0&&carrot.value()<=40)
                ||!(f.get("Age") instanceof IntTag age&&age.value()>=-24000&&age.value()<=6000))return null;
        for(String key:requiredFlags())if(!same(f,key,new ByteTag((byte)1)))return null;
        for(String key:new String[]{"OnGround","AgeLocked","LeftHanded","CanPickUpLoot"})
            if(!optional(f,key,new ByteTag((byte)0)))return null;
        for(String key:new String[]{"DeathTime","HurtTime","Fire"})
            if(!optional(f,key,new ShortTag((short)0)))return null;
        for(String key:new String[]{"ForcedAge","InLove","PortalCooldown","current_impulse_context_reset_grace_time","invulnerable_time"})
            if(!optional(f,key,new IntTag(0)))return null;
        if(!same(f,"Health",new FloatTag(3F))||!optional(f,"Air",new ShortTag((short)300))||
                !optional(f,"fall_distance",new DoubleTag(0))||!optional(f,"AbsorptionAmount",new FloatTag(0)))return null;
        if(LiveItemEntities.strictSavedVector(f.get("Pos"))==null||
                !(f.get("Motion") instanceof ListTag v&&v.elementType()==6&&v.elements().size()==3)||
                !(f.get("Rotation") instanceof ListTag r&&r.elementType()==5&&r.elements().size()==2))return null;
        for(var component:v.elements())if(!(component instanceof DoubleTag n&&Double.doubleToRawLongBits(n.value())==0))return null;
        for(var component:r.elements())if(!(component instanceof FloatTag n&&Float.floatToRawIntBits(n.value())==0))return null;
        return new StockSavedRabbit(type.value(),carrot.value());
    }
    private static String[] requiredFlags(){return new String[]{"NoAI","NoGravity","Invulnerable","PersistenceRequired","Silent"};}
    static AnimalGrowth growth(Map<String,Tag> f){
        return new AnimalGrowth(AnimalGrowth.Kind.ORDINARY,new AnimalGrowth.Saved(((IntTag)f.get("Age")).value(),0,false,0,null,true));
    }
    static float eyes(boolean baby){return baby?.39F:.59F;}
    static Vec3 adultFeet(Vec3 feet){return new Vec3(feet.x(),feet.y()+(double).4F/2-(double).6F/2,feet.z());}
    static boolean held(LiveItemEntities.World world,Vec3 feet,boolean baby){
        // The actual stock air-collider reads only current held terrain.
        // The baby also proves the eventual native adult center and body.
        return world.headlessFrameAudienceFree()&&world.simpleDryAir(feet,baby?.24F:.49F,baby?.4F:.6F,SavedBodyMotion.REST)!=null
                &&(!baby||world.simpleDryAir(adultFeet(feet),.49F,.6F,SavedBodyMotion.REST)!=null);
    }
    /** Mob.base_tick_end and play_ambient_in: rabbit's ordinary sound
     * interval is 120 and voice_pitch consumes two floats even Silent. */
    void ambient(WorldgenRandom.Legacy random){
        boolean due=random.nextInt(1000)<quiet;
        quiet=due?-120:quiet+1;
        if(due){random.nextFloat();random.nextFloat();}
    }
    void save(Map<String,Tag> fields){
        fields.put("RabbitType",new IntTag(variant));fields.put("MoreCarrotTicks",new IntTag(carrots));
    }
}
