package calcite.runtime;

import calcite.game.EntityUuids;
import calcite.game.MovementShapeCatalog;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

public final class ResidentKillCreditTest {
    private static final ChunkPos COLUMN=new ChunkPos(0,0);
    private static final UUID PLAYER=new UUID(1,2),MOB=new UUID(8,8);
    private static final Vec3 FEET=new Vec3(8.5,65,8.5);
    private static void equal(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static ListTag vec(double x,double y,double z){
        return new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)));
    }
    private static CompoundTag mob(int memory){
        var f=new HashMap<String,Tag>();
        f.put("id",new StringTag("minecraft:cow"));f.put("UUID",LiveItemEntities.uuidTag(MOB));
        f.put("Pos",vec(FEET.x(),FEET.y(),FEET.z()));f.put("Motion",vec(0,0,0));
        f.put("Health",new FloatTag(10));f.put("NoAI",new ByteTag((byte)1));
        if(memory>=0){
            // UUIDUtil accepts the first four integers of a longer stream.
            f.put("last_hurt_by_player",new IntArrayTag(new int[]{0,1,0,2,99}));
            f.put("last_hurt_by_player_memory_time",new IntTag(memory));
        }
        return new CompoundTag(f);
    }
    private static LiveItemEntities owner(LiveItemPhysics physics,ItemEntityAnvil store)throws Exception{
        var o=new LiveItemEntities(physics,store,new AtomicInteger()::incrementAndGet,UUID::randomUUID);
        o.activate(COLUMN);return o;
    }
    private static LiveResidentMobs.Target target(LiveItemEntities o){
        return o.mobTarget(o.mobViews().getFirst().entity()).orElseThrow();
    }
    private static void hit(LiveItemEntities o,float amount,UUID player)throws Exception{
        Objects.requireNonNull(o.prepareMobStrike(target(o),amount,FEET,player)).run();
    }
    private static Map<String,Tag> saved(ItemEntityAnvil store)throws Exception{
        return store.read(COLUMN).entities().stream().filter(r->MOB.equals(EntityUuids.read(r.children().get("UUID"))))
                .findFirst().orElseThrow().children();
    }
    private static void fixture(Path dir,LiveItemPhysics physics,int[] v)throws Exception{
        int start=v[0],ticks=v[1];var store=new ItemEntityAnvil(dir);
        store.initializeIfAbsent(COLUMN,List.of(mob(start)),0,()->{});
        var o=owner(physics,store);
        if(start<0)hit(o,1,PLAYER);
        for(int i=0;i<ticks;i++)o.tick(List.of(COLUMN),i,2);
        Objects.requireNonNull(o.prepareMobStrike(target(o),100,FEET,new UUID(9,9)));
        // A reserved but uncommitted hit must never change the credit.
        o.tick(List.of(),Map.of(COLUMN,1L),ticks,2);
        o.mobLanded(target(o),100);o.flush(ticks+1,()->{});
        var fields=saved(store);
        equal(fields.get("Health"),new FloatTag(0));
        equal(fields.get("last_hurt_by_player_memory_time"),v[4]!=0?new IntTag(v[3]):null);
        equal(EntityUuids.read(fields.get("last_hurt_by_player")),v[4]!=0?PLAYER:null);
        equal(v[5]!=0,v[3]>0);equal(!o.orbViews().isEmpty(),v[6]!=0);equal(!o.views().isEmpty(),v[7]!=0);
        var re=owner(physics,new ItemEntityAnvil(dir));
        equal(o.orbViews().size(),re.orbViews().size());equal(o.views().size(),re.views().size());
    }
    private static void betweenHits(Path dir,LiveItemPhysics physics)throws Exception{
        var store=new ItemEntityAnvil(dir);store.initializeIfAbsent(COLUMN,List.of(mob(-1)),0,()->{});
        var o=owner(physics,store);hit(o,1,PLAYER);
        for(int i=0;i<4;i++)o.tick(List.of(COLUMN),i,2);
        UUID second=new UUID(2,3);
        equal(o.prepareMobStrike(target(o),1,FEET,second),null);
        o.flush(4,()->{});equal(saved(store).get("last_hurt_by_player_memory_time"),new IntTag(96));
        o=owner(physics,new ItemEntityAnvil(dir));hit(o,2,second);o.flush(5,()->{});
        equal(saved(store).get("last_hurt_by_player_memory_time"),new IntTag(100));
        equal(EntityUuids.read(saved(store).get("last_hurt_by_player")),second);
    }
    private static void jockey(Path dir,LiveItemPhysics physics,boolean drops)throws Exception{
        var f=new HashMap<>(mob(-1).children());
        f.put("id",new StringTag("minecraft:chicken"));f.put("IsChickenJockey",new ByteTag((byte)1));
        var store=new ItemEntityAnvil(dir);store.initializeIfAbsent(COLUMN,List.of(new CompoundTag(f)),0,()->{});
        var o=owner(physics,store);hit(o,100,PLAYER);o.flush(1,()->{});
        equal(EntityUuids.read(saved(store).get("last_hurt_by_player")),PLAYER);
        equal(saved(store).get("last_hurt_by_player_memory_time"),new IntTag(100));
        int xp=0;
        for(var row:store.read(COLUMN).entities())if(new StringTag("minecraft:experience_orb").equals(row.children().get("id"))){
            int value=((ShortTag)row.children().get("Value")).value();
            int count=row.children().get("Count") instanceof IntTag n?n.value():1;
            xp+=value*count;
        }
        equal(xp,drops?10:0);equal(!o.views().isEmpty(),drops);
    }
    private static void fireVsLanding(Path dir,TicketedStockLevel level,boolean fire)throws Exception{
        var f=new HashMap<>(mob(1).children());f.put("Health",new FloatTag(1));f.remove("NoAI");
        f.put("NoGravity",new ByteTag((byte)1));f.put("Pos",vec(8.5,65.125,8.5));f.put("Motion",vec(0,-1,0));
        f.put("fall_distance",new DoubleTag(9));if(fire)f.put("Fire",new ShortTag((short)20));
        var store=new ItemEntityAnvil(dir);store.initializeIfAbsent(COLUMN,List.of(new CompoundTag(f)),0,()->{});
        var o=ResidentWaterFallTest.residents(level,store,true);
        o.tick(List.of(COLUMN),1,2);o.flush(1,()->{});
        equal(saved(store).get("Health"),new FloatTag(0));
        // On-fire hurts before living_tick_end; travel's landing hurts afterwards.
        equal(!o.orbViews().isEmpty(),fire);
    }
    public static void main(String[] args)throws Exception{
        var dir=Files.createTempDirectory("resident-kill-credit");
        int stone=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:stone"));
        try(var level=ResidentWaterFallTest.level(stone);var hold=level.holdSpawn(COLUMN)){
            level.settleBetweenTicks();level.startWork(COLUMN,true);level.startWork(COLUMN,false);
            var shapes=MovementShapeCatalog.builtin();
            var physics=List.of(new LiveItemPhysics(level,shapes,-64,320,null,true,false),
                    new LiveItemPhysics(level,shapes,-64,320,null,true,true));
            int n=0;
            try(var in=Objects.requireNonNull(ResidentKillCreditTest.class.getResourceAsStream("resident-kill-credit-26.4.1.tsv"))){
                for(var line:new String(in.readAllBytes(),StandardCharsets.US_ASCII).lines().toList()){
                    if(line.startsWith("#"))continue;
                    var row=Arrays.stream(line.split(" ")).mapToInt(Integer::parseInt).toArray();
                    fixture(dir.resolve("v"+n++),physics.get(row[2]),row);
                }
            }
            jockey(dir.resolve("jockey"),physics.get(1),true);jockey(dir.resolve("no-jockey-loot"),physics.get(0),false);
            equal(n,80);betweenHits(dir.resolve("refresh"),physics.get(1));
            fireVsLanding(dir.resolve("fire"),level,true);fireVsLanding(dir.resolve("fall"),level,false);
        }finally{try(var files=Files.walk(dir)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
