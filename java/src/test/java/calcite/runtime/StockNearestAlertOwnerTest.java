package calcite.runtime;

import calcite.game.Vec3;
import calcite.game.MovementShapeCatalog;
import calcite.game.AuthoritativeMovement.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;

/** Actual CAL-3171 external alert replacing a now absent player selected
 * by a running nearest owner, with a physical held sight wall. */
public final class StockNearestAlertOwnerTest {
    private static final ChunkPos C=new ChunkPos(0,0);
    private static final UUID CALLER=new UUID(3171,6201),ZOMBIE=new UUID(3171,6202),
            PREY=new UUID(3171,6203),PLAYER=new UUID(3171,6204);
    private static final Vec3 AT=new Vec3(8.5,64,8.5),ZERO=new Vec3(0,0,0),PLAYER_AT=new Vec3(12,64,8.5);
    private static void eq(Object got,Object want,String why){if(!Objects.equals(got,want))throw new AssertionError(why+": "+got+" != "+want);}
    private static ListTag vec(Vec3 p){return new ListTag(6,List.of(new DoubleTag(p.x()),new DoubleTag(p.y()),new DoubleTag(p.z())));}
    private static CompoundTag row(UUID uuid,String species,Vec3 p,boolean noAi){
        var f=new LinkedHashMap<String,Tag>();
        f.put("id",new StringTag("minecraft:"+species));f.put("UUID",LiveItemEntities.uuidTag(uuid));
        f.put("Pos",vec(p));f.put("Motion",vec(ZERO));f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        f.put("Health",new FloatTag(20));f.put("PersistenceRequired",new ByteTag((byte)1));
        f.put("NoGravity",new ByteTag((byte)1));f.put("NoAI",new ByteTag((byte)(noAi?1:0)));f.put("OnGround",new ByteTag((byte)0));
        if(uuid.equals(ZOMBIE))f.put("attributes",new ListTag(10,List.of(new CompoundTag(Map.of(
                "id",new StringTag("minecraft:follow_range"),"base",new DoubleTag(4))))));
        return new CompoundTag(f);
    }
    private static LiveResidentMobs.View body(LiveItemEntities owner,UUID who){
        return owner.mobViews().stream().filter(m->m.uuid().equals(who)).findFirst().orElseThrow();
    }
    private static void player(LiveItemEntities owner){
        var snap=new Snapshot(new Physics(PLAYER_AT,ZERO,false,false,false,false,null,false),new Angles(0,0),
                Profile.SURVIVAL,PLAYER_AT,PLAYER_AT,ZERO,0,0,0,false,0,true,false);
        owner.followSnowballs(PLAYER,100,snap);
    }
    private static void checkClock(LiveItemEntities owner,boolean nearest,int unseen,String why)throws Exception{
        var m=LiveItemEntities.class.getDeclaredField("mobs");m.setAccessible(true);
        var rows=LiveResidentMobs.class.getDeclaredField("mobs");rows.setAccessible(true);
        var mob=((Map<?,?>)rows.get(m.get(owner))).get(ZOMBIE);
        var selected=mob.getClass().getDeclaredField("nearestPlayerGoal");selected.setAccessible(true);
        var counter=mob.getClass().getDeclaredField("unseen");counter.setAccessible(true);
        eq(selected.getBoolean(mob),nearest,why+" actual owner remains the nearest goal");
        if(nearest)eq(counter.getInt(mob),unseen,why+" existing goal's unseen clock");
    }
    private static void verifyRay(LiveItemPhysics physics,Vec3 target,float eyes,boolean visible){
        var hit=physics.traceProjectile(new Vec3(AT.x(),AT.y()+(double)1.74F,AT.z()),
                new Vec3(target.x(),target.y()+(double)eyes,target.z()));
        eq(hit==null||hit.missed(),visible,"physical held ray");
    }
    private static void run(Path path,int scene,List<String[]> expected)throws Exception{
        Vec3 prey=scene==0?new Vec3(13.5,64,8.5):new Vec3(8.5,64,12);
        var disk=new ItemEntityAnvil(path);
        disk.initializeIfAbsent(C,List.of(row(CALLER,"zombie",new Vec3(3.5,64,12.5),false),
                row(ZOMBIE,"zombie",AT,false),row(PREY,"blaze",prey,true)),0,()->{});
        try(var level=ResidentWaterFallTest.level(0);var hold=level.holdSpawn(C)){
            level.settleBetweenTicks();level.startWork(C,true);level.startWork(C,false);
            var owner=ResidentWaterFallTest.residents(level,disk,false);owner.sunBurning(()->false);
            eq(body(owner,CALLER).entity(),1,"caller executes before observing recipient");eq(body(owner,ZOMBIE).entity(),2,"recipient selector parity");
            var rays=new LiveItemPhysics(level,MovementShapeCatalog.builtin(),-64,320);
            int alert=scene==0?3:23,tick=0;
            for(var r:expected){
                if(Integer.parseInt(r[0])!=scene)continue;
                eq(++tick,Integer.parseInt(r[1]),"native tick");String why=scene+"/"+tick;
                if(scene==1&&tick==2){
                    int stone=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:stone"));
                    var terrain=level.editable(C).orElseThrow().world();
                    for(int y=64;y<=66;y++){terrain.setBlock(10,y,8,stone);terrain.setBlock(8,y,10,stone);}
                }
                if(tick<alert){
                    verifyRay(rays,PLAYER_AT,1.62F,scene==0||tick==1);
                    player(owner);
                }else if(tick==alert){
                    // Actual committed resident damage attribution at
                    // the caller before its full selector turn.
                    owner.smallFireballHit(body(owner,CALLER).entity(),new Vec3(0,0,.1),PREY);
                    verifyRay(rays,prey,1.53F,scene==0);
                }
                var holders=owner.loadedColumns();owner.tick(List.of(C),Map.of(C,1L),tick,2);
                var mob=body(owner,ZOMBIE);
                var target=switch(Integer.parseInt(r[2])){case 100->PLAYER;case 3->PREY;default->null;};
                eq(owner.mobGoalTarget(ZOMBIE),target,why+" native target identity");
                checkClock(owner,Boolean.parseBoolean(r[3]),Integer.parseInt(r[4]),why);
                eq(mob.position(),AT,why+" actual physical zero-input body");eq(mob.velocity(),ZERO,why+" no movement");eq(mob.health(),20F,why+" no attack");
                eq(owner.loadedColumns(),holders,why+" no new holder");
                if(tick==alert)eq(owner.mobGoalTarget(CALLER),PREY,why+" actual hurt-by caller target");
            }
            owner.flush(tick,()->{});
            var record=disk.read(C).entities().stream().filter(r->ZOMBIE.equals(LiveItemEntities.uuid(r.children().get("UUID")))).findFirst().orElseThrow().children();
            eq(record.get("Pos"),vec(AT),"physical saved recipient pose");eq(record.get("Motion"),vec(ZERO),"physical saved delta");
            eq(record.containsKey("nearestPlayerGoal"),false,"transient goal not saved");eq(record.containsKey("UnseenTicks"),false,"transient clock not saved");
            owner.unload(C);var reopened=ResidentWaterFallTest.residents(level,new ItemEntityAnvil(path),false);
            reopened.sunBurning(()->false);
            eq(reopened.mobGoalTarget(ZOMBIE),null,"cold Anvil goal reset");checkClock(reopened,false,0,"cold");
            // The caller's own saved hurt-by attribution may make a
            // fresh alert on its first cold turn. The recipient's
            // previous selected goal/clock itself is never serialized.
        }
    }
    public static void main(String[] args)throws Exception{
        var rows=new ArrayList<String[]>();
        try(var in=Objects.requireNonNull(StockNearestAlertOwnerTest.class.getResourceAsStream("stock-nearest-alert-source.tsv"))){
            for(String line:new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().toList())rows.add(line.split(":"));
        }
        eq(rows.size(),71,"source reference");
        var tmp=Files.createTempDirectory("nearest-alert-owner");
        try{for(int scene=0;scene<2;scene++)run(tmp.resolve("scene-"+scene),scene,rows);}
        finally{try(var paths=Files.walk(tmp)){for(var path:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(path);}}
        System.out.println("71 native CAL-3171 held target decisions, real alert replacing invalid player, partial range and inherited unseen clock, two physical cold reopens");
    }
}
