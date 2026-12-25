package calcite.runtime;

import calcite.game.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** A blaze's existing attack/hover owner accepts the living resident that hurt it as a target. */
public final class ResidentBlazeHurtTargetTest {
    private static final UUID RANGED=new UUID(3,1),ALLY=new UUID(3,2),FAR=new UUID(4,1),NEAR=new UUID(4,2);
    private static final ChunkPos C=new ChunkPos(0,0);
    private static final Vec3 ZERO=new Vec3(0,0,0);
    private static final class Terrain implements LiveItemEntities.World,ExperienceOrb.World{
        public boolean available(ChunkPos at){return true;}
        public LiveItemEntities.Move move(Vec3 p,Vec3 v){return new LiveItemEntities.Move(p,ZERO,true);}
        public LiveItemEntities.Fluid fluid(Vec3 p){return LiveItemEntities.Fluid.NONE;}
        public double groundFriction(Vec3 p){return .6;}
        public int minY(){return -64;}
        public List<BodyKinematics.Contact> blocks(Aabb b){return List.of();}
        public boolean mobDrops(){return false;}
    }
    private static CompoundTag mob(UUID who,String type,Vec3 at,boolean noAi){
        return new CompoundTag(Map.of("id",new StringTag(type),"UUID",LiveItemEntities.uuidTag(who),
                "Pos",new ListTag(6,List.of(new DoubleTag(at.x()),new DoubleTag(at.y()),new DoubleTag(at.z()))),
                "PersistenceRequired",new ByteTag((byte)1),"Health",new FloatTag(100),
                "NoAI",new ByteTag((byte)(noAi?1:0)),"OnGround",new ByteTag((byte)1),
                "attributes",new ListTag(10,List.of(new CompoundTag(Map.of("id",new StringTag("minecraft:max_health"),"base",new DoubleTag(100)))))));
    }
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static LiveResidentMobs.View view(LiveItemEntities owner,UUID id){return owner.mobViews().stream().filter(v->v.uuid().equals(id)).findFirst().orElseThrow();}
    private static void tick(LiveItemEntities owner,int first,int n)throws Exception{
        for(int i=first;i<first+n;i++)owner.tick(List.of(C),i,2);
    }
    private static void hurt(LiveItemEntities owner,UUID victim,UUID attacker)throws Exception{
        var a=view(owner,attacker);var v=view(owner,victim);
        owner.residentMobMelee(v.entity(),a.position(),1,a.uuid(),a.entity());
    }
    public static void main(String[] args)throws Exception{
        var dir=Files.createTempDirectory("resident-blaze-hurt-target");
        try{
            var disk=new ItemEntityAnvil(dir);
            disk.initializeIfAbsent(C,List.of(
                    mob(RANGED,"minecraft:blaze",new Vec3(.5,64,.5),false),
                    mob(ALLY,"minecraft:blaze",new Vec3(.5,64,7.5),false),
                    mob(FAR,"minecraft:zombie",new Vec3(8.5,64,.5),true),
                    mob(NEAR,"minecraft:zombie",new Vec3(1.5,64,7.5),true)),0,()->{});
            var owner=new LiveItemEntities(new Terrain(),disk,new AtomicInteger()::incrementAndGet,UUID::randomUUID);
            owner.activate(C);owner.universalAnger(()->true);
            var strikes=new ArrayList<LiveItemEntities.ResidentDamage>();
            var unbind=owner.onResidentDamage(event->{
                strikes.add(event);return new LiveItemEntities.DamageDecision(false,event.amount(),event.knockback());
            });
            tick(owner,1,2);
            hurt(owner,RANGED,FAR);
            tick(owner,3,3);
            eq(owner.mobGoalTarget(RANGED),FAR);eq(owner.mobGoalTarget(ALLY),FAR);
            if(!view(owner,RANGED).charged())throw new AssertionError("resident target did not start actual blaze volley");
            float prior=view(owner,NEAR).health();
            hurt(owner,ALLY,NEAR); // the ally now has its own hurt-by goal; alerts the first blaze.
            tick(owner,6,3);
            eq(owner.mobGoalTarget(ALLY),NEAR);eq(owner.mobGoalTarget(RANGED),FAR);
            // The ally had a pending ranged charge before the new, nearby target. Continue its real
            // attack timer rather than assuming the new target resets the old goal's timer.
            tick(owner,9,75);
            eq(owner.mobGoalTarget(RANGED),FAR);eq(owner.mobGoalTarget(ALLY),NEAR);
            if(owner.blazeFireballShots().isEmpty())throw new AssertionError("resident target did not produce a native-shaped fireball volley");
            if(!(view(owner,NEAR).health()<prior))throw new AssertionError("near resident target did not receive melee damage");
            if(strikes.stream().noneMatch(e->e.damageType().equals("minecraft:mob_attack")&&e.attacker().equals(ALLY)
                    &&e.victim().equals(NEAR)&&e.residentAttacker()==view(owner,ALLY).entity()))
                throw new AssertionError("blaze melee lost resident attacker identity");
            if(!owner.mobAttacks().isEmpty())throw new AssertionError("resident attack leaked to player event queue");
            unbind.run();
        }finally{try(var paths=Files.walk(dir)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
        System.out.println("blaze resident hurt-by, allied alert preservation, actual volley/melee and resident damage attribution");
    }
}
