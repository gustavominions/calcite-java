package calcite.runtime;

import calcite.game.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** CAL-3171 for the resident types the Java owner currently supports (not villagers/golems). */
public final class ResidentMobAlertTargetTest {
    private static final Vec3 ZERO=new Vec3(0,0,0);
    private static final UUID HUNTER=new UUID(1,1),IDLE=new UUID(1,2),HURT=new UUID(1,3),LATER=new UUID(1,4),
            FIRST=new UUID(2,1),SECOND=new UUID(2,2);
    private static final ChunkPos A=new ChunkPos(0,0),B=new ChunkPos(1,0);
    private static final class Terrain implements LiveItemEntities.World,ExperienceOrb.World{
        public boolean available(ChunkPos at){return true;}
        public LiveItemEntities.Move move(Vec3 p,Vec3 v){return new LiveItemEntities.Move(p,ZERO,true);}
        public LiveItemEntities.Fluid fluid(Vec3 p){return LiveItemEntities.Fluid.NONE;}
        public double groundFriction(Vec3 p){return .6;}
        public int minY(){return -64;}
        public List<BodyKinematics.Contact> blocks(Aabb b){return List.of();}
        public boolean mobDrops(){return false;}
    }
    private static CompoundTag mob(UUID who,String name,double x,double range,boolean noAi){
        var fields=new HashMap<String,Tag>();
        fields.put("id",new StringTag(name));fields.put("UUID",LiveItemEntities.uuidTag(who));
        fields.put("Pos",new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(64),new DoubleTag(.5))));
        fields.put("PersistenceRequired",new ByteTag((byte)1));fields.put("Health",new FloatTag(20));
        fields.put("NoAI",new ByteTag((byte)(noAi?1:0)));fields.put("OnGround",new ByteTag((byte)1));
        fields.put("attributes",new ListTag(10,List.of(attribute("minecraft:follow_range",range))));
        return new CompoundTag(fields);
    }
    private static CompoundTag attribute(String name,double value){
        return new CompoundTag(Map.of("id",new StringTag(name),"base",new DoubleTag(value)));
    }
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static int id(LiveItemEntities owner,UUID who){return owner.mobViews().stream().filter(v->v.uuid().equals(who)).findFirst().orElseThrow().entity();}
    private static float health(LiveItemEntities owner,UUID who){return owner.mobViews().stream().filter(v->v.uuid().equals(who)).findFirst().orElseThrow().health();}
    private static void tick(LiveItemEntities owner,int first,int n)throws Exception{
        for(int i=first;i<first+n;i++)owner.tick(List.of(A,B),i,2);
    }
    private static void hit(LiveItemEntities owner,UUID victim,UUID attacker)throws Exception{
        owner.smallFireballHit(id(owner,victim),new Vec3(0,0,.1),attacker);
    }
    public static void main(String[] args)throws Exception{
        var dir=Files.createTempDirectory("resident-alert-target");
        try{
            var disk=new ItemEntityAnvil(dir);
            disk.initializeIfAbsent(A,List.of(mob(HUNTER,"minecraft:zombie",1.5,20,false),
                    mob(FIRST,"minecraft:blaze",2.5,35,true)),0,()->{});
            disk.initializeIfAbsent(B,List.of(mob(HURT,"minecraft:zombie",21.5,35,false),
                    mob(IDLE,"minecraft:zombie",25.5,35,false),
                    mob(LATER,"minecraft:zombie",22.5,35,false),
                    mob(SECOND,"minecraft:blaze",20.5,35,true)),0,()->{});
            var owner=new LiveItemEntities(new Terrain(),disk,new AtomicInteger()::incrementAndGet,UUID::randomUUID);
            owner.activate(A);owner.activate(B);
            // Native universal_anger only suppresses player hurt-by goals, not a resident attacker.
            owner.universalAnger(()->true);
            var damage=new ArrayList<LiveItemEntities.ResidentDamage>();
            var cancelMelee=new java.util.concurrent.atomic.AtomicBoolean();
            var unbind=owner.onResidentDamage(event->{
                damage.add(event);return new LiveItemEntities.DamageDecision(cancelMelee.get()&&event.damageType().equals("minecraft:mob_attack"),event.amount(),event.knockback());
            });
            tick(owner,1,2); // nonzero hurt goal stamp
            hit(owner,HUNTER,FIRST);
            tick(owner,3,3);
            eq(owner.mobGoalTarget(HUNTER),FIRST);eq(owner.mobGoalTarget(IDLE),null);
            if(!(health(owner,FIRST)<20))throw new AssertionError("zombie attack didn't settle against actual resident");
            if(damage.stream().noneMatch(x->x.attacker().equals(HUNTER)&&x.victim().equals(FIRST)
                    &&x.residentAttacker()==id(owner,HUNTER)&&x.damageType().equals("minecraft:mob_attack")))
                throw new AssertionError("resident melee attribution missing");
            if(damage.stream().noneMatch(x->x.attacker().equals(FIRST)&&x.victim().equals(HUNTER)
                    &&x.residentAttacker()==id(owner,FIRST)&&x.damageType().equals("minecraft:fireball")))
                throw new AssertionError("resident projectile hurt attribution missing");
            hit(owner,HURT,SECOND);
            tick(owner,6,3);
            eq(owner.mobGoalTarget(HURT),SECOND);eq(owner.mobGoalTarget(IDLE),SECOND);
            eq(owner.mobGoalTarget(HUNTER),FIRST); // the fix: a non-player target is still a target.
            var first=owner.mobTarget(id(owner,FIRST)).orElseThrow();
            var lethal=Objects.requireNonNull(owner.prepareMobStrike(first,100,first.position()));
            lethal.run();
            if(health(owner,FIRST)>0)throw new AssertionError("first target not dead");
            hit(owner,LATER,SECOND);
            tick(owner,9,3);
            eq(owner.mobGoalTarget(LATER),SECOND);eq(owner.mobGoalTarget(HUNTER),SECOND);
            // Neither resident melee nor its target may be treated as a synthetic player.
            if(!owner.mobAttacks().isEmpty())throw new AssertionError("resident melee leaked to player attack queue");
            // The new resident settlement still respects the existing cancellable damage owner.
            float prior=health(owner,SECOND);int observed=damage.size();
            cancelMelee.set(true);
            owner.residentMobMelee(id(owner,SECOND),new Vec3(1.5,64,.5),100,HUNTER,id(owner,HUNTER));
            eq(health(owner,SECOND),prior);eq(damage.size(),observed+1);
            unbind.run();
        }finally{try(var paths=Files.walk(dir)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
        System.out.println("resident zombie alert: real projectile attacker, universal anger, melee owner/attribution, live target preserved then reassigned after death");
    }
}
