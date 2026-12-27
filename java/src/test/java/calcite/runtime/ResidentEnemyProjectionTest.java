package calcite.runtime;

import calcite.game.*;
import calcite.game.AuthoritativeMovement.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Native valid_target/HurtByTargetGoal enemy projection of actual stock residents. */
public final class ResidentEnemyProjectionTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final UUID VICTIM=new UUID(3171,1),ATTACKER=new UUID(3171,2),ALLY=new UUID(3171,3),PLAYER=new UUID(3171,4);
    private static final Vec3 ZERO=new Vec3(0,0,0);
    private static void eq(Object got,Object expected){if(!Objects.equals(got,expected))throw new AssertionError(got+" != "+expected);}
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static ListTag vec(double x,double y,double z){return new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)));}
    private static CompoundTag mob(UUID id,String type,double x,boolean noAI,boolean invulnerable,int immuneTime){
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:"+type));f.put("UUID",LiveItemEntities.uuidTag(id));
        f.put("Pos",vec(x,64,8.5));f.put("Motion",vec(0,0,0));f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        f.put("NoAI",new ByteTag((byte)(noAI?1:0)));f.put("NoGravity",new ByteTag((byte)1));f.put("OnGround",new ByteTag((byte)1));
        f.put("PersistenceRequired",new ByteTag((byte)1));
        if(invulnerable)f.put("Invulnerable",new ByteTag((byte)1));
        if(immuneTime!=0)f.put("invulnerable_time",new IntTag(immuneTime));
        return new CompoundTag(f);
    }
    private static LiveResidentMobs.View view(LiveItemEntities owner,UUID who){
        return owner.mobViews().stream().filter(m->m.uuid().equals(who)).findFirst().orElseThrow();
    }
    private static CompoundTag saved(ItemEntityAnvil disk,UUID id)throws Exception{
        return disk.read(COL).entities().stream().filter(r->id.equals(LiveItemEntities.uuid(r.children().get("UUID")))).findFirst().orElseThrow();
    }
    private static void tick(LiveItemEntities owner,int lo,int hi)throws Exception{
        for(int i=lo;i<=hi;i++)owner.tick(List.of(COL),Map.of(COL,1L),i,2);
    }
    private static void hurt(LiveItemEntities o)throws Exception{
        var victim=view(o,VICTIM);var attacker=view(o,ATTACKER);
        // Use the existing ordinary resident damage boundary. The attacker's
        // own permanent invulnerability never forbids its outgoing strike.
        o.residentMobMelee(victim.entity(),attacker.position(),1,ATTACKER,attacker.entity());
    }
    private static void resident(TicketedStockLevel terrain,Path dir,String type,boolean invulnerable,int immuneTime,boolean old)throws Exception{
        var disk=new ItemEntityAnvil(dir);
        String attacker=type.equals("zombie")?"blaze":"zombie";
        disk.initializeIfAbsent(COL,List.of(mob(VICTIM,type,8.5,false,false,0),
                mob(ATTACKER,attacker,12.5,true,invulnerable,immuneTime),
                // An invulnerable mob itself can still receive an alert
                // and has AI; the enemy predicate concerns its proposed target.
                mob(ALLY,type,3.5,true,true,0)),0,()->{});
        var o=ResidentWaterFallTest.residents(terrain,disk,true);var events=new ArrayList<LiveItemEntities.ResidentDamage>();
        var unbind=o.onResidentDamage(event->{events.add(event);return new LiveItemEntities.DamageDecision(false,event.amount(),event.knockback());});
        tick(o,1,2);float health=view(o,VICTIM).health();hurt(o);
        check(view(o,VICTIM).health()<health,"actual outgoing damage not accepted");
        check(events.stream().anyMatch(e->ATTACKER.equals(e.attacker())&&VICTIM.equals(e.victim())
                &&e.residentAttacker()==view(o,ATTACKER).entity()&&e.damageType().equals("minecraft:mob_attack")),"missing resident attribution");
        tick(o,3,8);
        UUID expected=invulnerable?null:ATTACKER;
        eq(o.mobGoalTarget(VICTIM),expected);
        eq(o.mobGoalTarget(ALLY),expected);
        if(old)return;
        unbind.run();o.flush(8,()->{});
        eq(saved(disk,ATTACKER).children().get("Invulnerable"),new ByteTag((byte)(invulnerable?1:0)));
        // The source remains a real living, attributed attacker, not a
        // dead or deleted body. Persisted hurt-by identity is still kept.
        check(view(o,ATTACKER).health()>0,"attacker vanished");
        eq(LiveItemEntities.uuid(saved(disk,VICTIM).children().get("last_hurt_by_mob")),ATTACKER);
        var reopened=ResidentWaterFallTest.residents(terrain,new ItemEntityAnvil(dir),true);
        tick(reopened,1,8);
        eq(reopened.mobGoalTarget(VICTIM),expected);
        eq(reopened.mobGoalTarget(ALLY),expected);
    }
    private static Snapshot snap(boolean changing,Mode mode,boolean alive){
        var p=new Vec3(12.5,64,8.5);
        var b=new Body(PlayerPose.STANDING,1,.6F,false,false,false,false,0,.08,alive);
        var profile=new Profile(mode,Abilities.SURVIVAL,new Posture(false,!alive,false,false,changing),b);
        return new Snapshot(new Physics(p,ZERO,true,false,false,false,null,false),new Angles(0,0),profile,p,p,ZERO,0,0,0,false,0,true,false);
    }
    private static void observe(LiveItemEntities o,int entity,boolean present,boolean changing,Mode mode,boolean alive){
        o.followSnowballs(PLAYER,entity,snap(changing,mode,alive),-1,-1,ResidentHostileSight.PLAIN,null,"observer",present);
    }
    private static void playerTurn(LiveItemEntities o,int from,int to,int entity,boolean present,boolean changing,Mode mode)throws Exception{
        for(int t=from;t<=to;t++){
            observe(o,entity,present,changing,mode,true);
            tick(o,t,t);
        }
    }
    private static void players(TicketedStockLevel level,Path dir,boolean old)throws Exception{
        var disk=new ItemEntityAnvil(dir);disk.initializeIfAbsent(COL,List.of(mob(VICTIM,"zombie",8.5,false,false,0)),0,()->{});
        var o=ResidentWaterFallTest.residents(level,disk,true);
        playerTurn(o,1,25,100,false,false,Mode.SURVIVAL);eq(o.mobGoalTarget(VICTIM),null);
        if(old)return;
        playerTurn(o,26,50,100,true,true,Mode.SURVIVAL);eq(o.mobGoalTarget(VICTIM),null);
        playerTurn(o,51,75,100,true,false,Mode.SURVIVAL);eq(o.mobGoalTarget(VICTIM),PLAYER);
        // Real target dropped after server session leaves the level,
        // although its last movement snapshot remains loaded and alive.
        observe(o,100,false,false,Mode.SURVIVAL,true);tick(o,76,76);eq(o.mobGoalTarget(VICTIM),null);
        playerTurn(o,77,101,101,true,false,Mode.CREATIVE);eq(o.mobGoalTarget(VICTIM),null);
        playerTurn(o,102,126,102,true,false,Mode.SURVIVAL);eq(o.mobGoalTarget(VICTIM),PLAYER);
        observe(o,102,true,false,Mode.SURVIVAL,true);o.forgetPlayer(100);tick(o,127,127);eq(o.mobGoalTarget(VICTIM),PLAYER);
        observe(o,102,true,false,Mode.SURVIVAL,false);tick(o,128,128);eq(o.mobGoalTarget(VICTIM),null);
        o.flush(128,()->{});eq(disk.read(COL).entities().size(),1);
    }
    public static void main(String[] args)throws Exception{
        Path root=Files.createTempDirectory("resident-enemy-projection");
        try(var level=ResidentWaterFallTest.level(0);var hold=level.holdSpawn(COL)){
            level.settleBetweenTicks();level.startWork(COL,true);level.startWork(COL,false);
            if(args.length>0&&Arrays.asList(args).contains("--old-player-probe")){players(level,root.resolve("player"),true);return;}
            boolean old=Arrays.asList(args).contains("--old-owner-probe");
            resident(level,root.resolve("zombie-invulnerable"),"zombie",true,0,old);
            if(!old){
                resident(level,root.resolve("blaze-invulnerable"),"blaze",true,0,false);
                resident(level,root.resolve("zombie-temporary"),"zombie",false,100,false);
                resident(level,root.resolve("blaze-temporary"),"blaze",false,100,false);
                resident(level,root.resolve("zombie-plain"),"zombie",false,0,false);
                players(level,root.resolve("player"),false);
            }
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("ResidentEnemyProjectionTest: actual attributed attacks from permanent/temporary/plain stock bodies, five physical reopens and 128 observer turns");
    }
}
