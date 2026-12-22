package calcite.runtime;

import calcite.game.*;
import calcite.game.AuthoritativeMovement.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

public final class ResidentAttackMemoryTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final UUID WHO=new UUID(1,2),COW=new UUID(7,2),BALL=new UUID(7,3);
    private static final Vec3 WAY=new Vec3(1,0,0),ZERO=new Vec3(0,0,0);
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static ListTag vec(double x,double y,double z){return new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)));}
    private static CompoundTag cow(UUID uuid,int health){
        var f=new HashMap<String,Tag>();
        f.put("id",new StringTag("minecraft:cow"));f.put("UUID",LiveItemEntities.uuidTag(uuid));
        f.put("Pos",vec(8,65,uuid.equals(COW)?8:12));f.put("Motion",vec(0,0,0));
        f.put("NoAI",new ByteTag((byte)1));f.put("Health",new FloatTag(health));
        f.put("attributes",new ListTag(10,List.of(new CompoundTag(Map.of("id",new StringTag("minecraft:burning_time"),"base",new DoubleTag(0))))));
        return new CompoundTag(f);
    }
    private static CompoundTag ball(boolean fire)throws Exception{
        var f=new HashMap<String,Tag>();
        f.put("id",new StringTag(fire?"minecraft:small_fireball":"minecraft:snowball"));f.put("UUID",LiveItemEntities.uuidTag(BALL));
        f.put("Pos",vec(3,65.5,8));f.put("Motion",vec(7,0,0));f.put("LeftOwner",new ByteTag((byte)1));
        f.put("Owner",new IntArrayTag(new int[]{0,1,0,2,99}));
        if(fire)f.put("acceleration_power",new DoubleTag(0));
        else{f.put("NoGravity",new ByteTag((byte)1));f.put("Item",StockItemData.toSavedPlay(new Stack(StockItemData.id("minecraft:snowball"),1,List.of())));}
        return new CompoundTag(f);
    }
    private static CompoundTag saved(ItemEntityAnvil store)throws Exception{
        return store.read(COL).entities().stream().filter(r->COW.equals(EntityUuids.read(r.children().get("UUID")))).findFirst().orElseThrow();
    }
    private static LiveItemEntities owner(LiveItemPhysics w,ItemEntityAnvil store)throws Exception{
        var o=new LiveItemEntities(w,store,new AtomicInteger()::incrementAndGet,UUID::randomUUID);o.activate(COL);return o;
    }
    private static Snapshot player(boolean alive){
        var p=new Vec3(3,65,12);
        var b=new Body(PlayerPose.STANDING,1,.6F,false,false,false,false,0,.08,alive);
        return new Snapshot(new Physics(p,ZERO,true,false,false,false,null,false),new Angles(0,0),
                new Profile(Mode.SPECTATOR,Abilities.SURVIVAL,Posture.ON_FOOT,b),p,p,ZERO,0,0,0,false,0,true,false);
    }
    private static CompoundTag first(Path dir,LiveItemPhysics w,int attack)throws Exception{
        var store=new ItemEntityAnvil(dir);var rows=new ArrayList<CompoundTag>();rows.add(cow(COW,10));
        if(attack==1||attack==2)rows.add(cow(WHO,10));
        if(attack!=0)rows.add(ball(attack!=1));
        store.initializeIfAbsent(COL,rows,0,()->{});
        var o=owner(w,store);
        if(attack==0){
            var t=o.mobTarget(o.mobViews().getFirst().entity()).orElseThrow();
            Objects.requireNonNull(o.prepareMobStrike(t,1,WAY,WHO)).run();
        }else o.tick(List.of(COL),1,2);
        o.flush(1,()->{});eq(o.orbViews().size(),0);eq(o.snowballViews().size()+o.blazeFireballViews().size(),0);
        var f=saved(store);eq(f.children().get("Health"),new FloatTag(attack==0?9:attack==1?10:5));return f;
    }
    private static void verify(Map<String,Tag> f,int[] v){
        eq(EntityUuids.read(f.get("last_hurt_by_mob")),v[3]==1?WHO:null);
        eq(f.get("ticks_since_last_hurt_by_mob"),v[3]==1?new IntTag(v[4]):null);
        eq(EntityUuids.read(f.get("last_hurt_by_player")),v[5]==1?WHO:null);
        eq(f.get("last_hurt_by_player_memory_time"),v[5]==1?new IntTag(v[6]):null);
    }
    private static void vectors(Path dir,LiveItemPhysics w)throws Exception{
        int n=0;var initial=new ArrayList<CompoundTag>();
        for(int i=0;i<4;i++)initial.add(first(dir.resolve("hit"+i),w,i));
        try(var in=Objects.requireNonNull(ResidentAttackMemoryTest.class.getResourceAsStream("resident-attack-memory-26.4.1.tsv"))){
            for(var line:new String(in.readAllBytes(),StandardCharsets.US_ASCII).lines().toList()){
                if(line.startsWith("#"))continue;
                var v=Arrays.stream(line.split(" ")).mapToInt(Integer::parseInt).toArray();int state=v[1],count=v[2];
                var store=new ItemEntityAnvil(dir.resolve("v"+n));var rows=new ArrayList<CompoundTag>();rows.add(initial.get(v[0]));
                if(state==1||state==2)rows.add(cow(WHO,state==1?10:0));
                store.initializeIfAbsent(COL,rows,0,()->{});var o=owner(w,store);
                for(int i=0;i<count;i++){
                    if(state==3||state==4)o.followSnowballs(WHO,90,player(state==3));
                    o.tick(List.of(COL),i+1,2);
                }
                o.flush(count+1,()->{});verify(saved(store).children(),v);n++;
            }
        }
        eq(n,120);
    }
    private static void fatal(Path dir,LiveItemPhysics w,boolean prior,boolean invulnerable)throws Exception{
        var old=new UUID(31,32);var f=new HashMap<>(cow(COW,2).children());
        if(prior){
            f.put("last_hurt_by_mob",LiveItemEntities.uuidTag(old));f.put("ticks_since_last_hurt_by_mob",new IntTag(4));
            f.put("last_hurt_by_player",LiveItemEntities.uuidTag(old));f.put("last_hurt_by_player_memory_time",new IntTag(10));
        }
        if(invulnerable)f.put("Invulnerable",new ByteTag((byte)1));
        var store=new ItemEntityAnvil(dir);store.initializeIfAbsent(COL,List.of(new CompoundTag(f),cow(WHO,10),ball(true)),0,()->{});
        var o=owner(w,store);o.tick(List.of(COL),1,2);o.flush(1,()->{});
        var row=saved(store).children();eq(EntityUuids.read(row.get("last_hurt_by_player")),prior?old:null);
        eq(row.get("last_hurt_by_player_memory_time"),prior?new IntTag(9):null);
        eq(EntityUuids.read(row.get("last_hurt_by_mob")),invulnerable?(prior?old:null):WHO);
        eq(row.get("ticks_since_last_hurt_by_mob"),invulnerable?(prior?new IntTag(5):null):new IntTag(0));
        eq(row.get("Health"),new FloatTag(invulnerable?2:0));
        eq(!owner(w,new ItemEntityAnvil(dir)).orbViews().isEmpty(),prior&&!invulnerable);
    }
    private static void resume(Path dir,LiveItemPhysics w)throws Exception{
        var f=new HashMap<>(cow(COW,10).children());
        f.put("last_hurt_by_mob",new IntArrayTag(new int[]{0,1,0,2,99}));f.put("ticks_since_last_hurt_by_mob",new IntTag(98));
        var store=new ItemEntityAnvil(dir);store.initializeIfAbsent(COL,List.of(new CompoundTag(f)),0,()->{});var o=owner(w,store);
        o.tick(List.of(),Map.of(COL,1L),1,2);
        for(int i=1;i<=4;i++){
            if(i==2)o.followSnowballs(WHO,90,player(true));
            if(i==4)o=owner(w,store);
            if(i==4)o.followSnowballs(WHO,90,player(true));
            o.tick(List.of(COL),i+1,2);o.flush(i+1,()->{});
            eq(saved(store).children().get("ticks_since_last_hurt_by_mob"),i<4?new IntTag(98+i):null);
        }
    }
    public static void main(String[] args)throws Exception{
        var dir=Files.createTempDirectory("resident-attack-memory");
        try(var level=ResidentWaterFallTest.level(0);var hold=level.holdSpawn(COL)){
            level.settleBetweenTicks();level.startWork(COL,true);level.startWork(COL,false);
            var w=new LiveItemPhysics(level,MovementShapeCatalog.builtin(),-64,320,null,true,true);
            vectors(dir,w);resume(dir.resolve("resume"),w);
            for(boolean prior:List.of(false,true))for(boolean inv:List.of(false,true))fatal(dir.resolve("fatal"+prior+inv),w,prior,inv);
        }finally{try(var files=Files.walk(dir)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
