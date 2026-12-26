package calcite.runtime;

import calcite.game.*;
import calcite.game.AuthoritativeMovement.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Native full-pass nearest targeting and every-turn BlazeAttack state in a physical held column. */
public final class ResidentBlazeNearestTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final Vec3 AT=new Vec3(8.5,80,8.5),ZERO=new Vec3(0,0,0);
    private static final UUID BLAZE=new UUID(3171,601),DUMMY=new UUID(3171,602),PLAYER=new UUID(3171,603);
    private static final int STONE=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:stone"));
    private static void eq(Object got,Object want,String row){if(!Objects.equals(got,want))throw new AssertionError(row+": "+got+" != "+want);}
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static ListTag vec(double x,double y,double z){return new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)));}
    private static CompoundTag blaze(boolean narrow){
        var f=new LinkedHashMap<String,Tag>();
        f.put("id",new StringTag("minecraft:blaze"));f.put("UUID",LiveItemEntities.uuidTag(BLAZE));
        f.put("Pos",vec(AT.x(),AT.y(),AT.z()));f.put("Motion",vec(0,0,0));f.put("NoGravity",new ByteTag((byte)1));
        f.put("OnGround",new ByteTag((byte)0));f.put("PersistenceRequired",new ByteTag((byte)1));f.put("Health",new FloatTag(20));
        if(narrow)f.put("attributes",new ListTag(10,List.of(new CompoundTag(Map.of(
                "id",new StringTag("minecraft:follow_range"),"base",new DoubleTag(16))))));
        return new CompoundTag(f);
    }
    private static CompoundTag dummy(){
        return new CompoundTag(Map.of("id",new StringTag("minecraft:cow"),"UUID",LiveItemEntities.uuidTag(DUMMY),
                "Pos",vec(2.5,80,2.5),"Motion",vec(0,0,0),"NoAI",new ByteTag((byte)1),
                "NoGravity",new ByteTag((byte)1),"PersistenceRequired",new ByteTag((byte)1)));
    }
    private static void observe(LiveItemEntities o,double y){
        var p=new Vec3(8.5,y,8.5);
        var snap=new Snapshot(new Physics(p,ZERO,false,false,false,false,null,false),new Angles(0,0),
                Profile.SURVIVAL,p,p,ZERO,0,0,0,false,0,true,false);
        o.followSnowballs(PLAYER,100,snap);
    }
    private static LiveResidentMobs.View body(LiveItemEntities o){
        return o.mobViews().stream().filter(m->m.uuid().equals(BLAZE)).findFirst().orElseThrow();
    }
    private static void wall(TicketedStockLevel level,boolean visible)throws IOException{
        var w=level.editable(COL).orElseThrow().world();
        w.setBlock(8,72,8,visible?0:STONE);
    }
    private static void verifyRay(LiveItemPhysics physics,double y,boolean visible){
        var hit=physics.traceProjectile(new Vec3(AT.x(),AT.y()+(double)1.53F,AT.z()),new Vec3(AT.x(),y+(double)1.62F,AT.z()));
        eq(hit==null||hit.missed(),visible,"actual vertical held ray");
    }
    private static LiveItemEntities owner(LiveItemPhysics physics,ItemEntityAnvil disk)throws Exception{
        var o=new LiveItemEntities(physics,disk,new StockEntityIds(),UUID::randomUUID);o.activate(COL);return o;
    }
    private static void run(Path path,int scene,List<String> rows,boolean old)throws Exception{
        var disk=new ItemEntityAnvil(path);boolean narrow=scene==2||scene==3,even=scene==1||scene==3;
        disk.initializeIfAbsent(COL,even?List.of(dummy(),blaze(narrow)):List.of(blaze(narrow)),0,()->{});
        try(var level=ResidentWaterFallTest.level(0);var hold=level.holdSpawn(COL)){
            level.settleBetweenTicks();level.startWork(COL,true);level.startWork(COL,false);
            // Plain held physical collision and ray owner; mob griefing
            // disabled so fixture terrain receives only the explicit wall edits.
            var physics=new LiveItemPhysics(level,MovementShapeCatalog.builtin(),-64,320);
            var o=owner(physics,disk);eq(body(o).entity(),even?2:1,"actual initial entity ID");
            boolean wasVisible=true;int t=0;
            for(String line:rows){
                var f=line.split("\\|");if(Integer.parseInt(f[0])!=scene)continue;
                eq(++t,Integer.parseInt(f[1]),line);boolean visible=f[2].equals("1");
                double y=Double.longBitsToDouble(Long.parseUnsignedLong(f[3]));
                if(t==1||visible!=wasVisible){wall(level,visible);wasVisible=visible;}
                verifyRay(physics,y,visible);
                observe(o,y);o.tick(List.of(COL),Map.of(COL,1L),t,2);
                eq(body(o).position(),AT,line+" stable body");
                eq(body(o).velocity(),ZERO,line+" dry stationary velocity");
                eq(body(o).health(),20F,line+" body health");
                eq(o.mobGoalTarget(BLAZE),f[4].equals("100")?PLAYER:null,line+" target");
                eq(body(o).charged(),f[5].equals("1"),line+" client charge state");
                eq(o.blazeFireballShots().size(),Integer.parseInt(f[6]),line+" actual fireball launches");
                eq(o.mobAttacks().stream().filter(a->a.projectileMotion()==null).count(),
                        (long)Integer.parseInt(f[7]),line+" no melee");
            }
            if(old)return;
            o.flush(t,()->{});
            var saved=disk.read(COL).entities().stream().filter(r->BLAZE.equals(LiveItemEntities.uuid(r.children().get("UUID")))).findFirst().orElseThrow().children();
            check(!saved.containsKey("nearestPlayerGoal")&&!saved.containsKey("UnseenTicks")&&!saved.containsKey("BlazeCharged"),"transient goal persisted");
            var again=owner(physics,new ItemEntityAnvil(path));
            eq(again.mobGoalTarget(BLAZE),null,"reopened target");
            eq(body(again).charged(),false,"reopened charge");
            wall(level,true);observe(again,narrow?64.5:64.0);
            again.tick(List.of(COL),Map.of(COL,1L),1,2);
            eq(again.mobGoalTarget(BLAZE),PLAYER,"reopened actual initial selection");
            eq(body(again).charged(),true,"reopened new attack goal");
        }
    }
    public static void main(String[] args)throws Exception{
        List<String> rows;
        try(var in=Objects.requireNonNull(ResidentBlazeNearestTest.class.getResourceAsStream("resident-blaze-nearest-0a957126.tsv"));
            var reader=new BufferedReader(new InputStreamReader(in,StandardCharsets.US_ASCII))){rows=reader.lines().toList();}
        eq(rows.size(),346,"source reference count");
        var root=Files.createTempDirectory("resident-blaze-nearest");
        try{
            if(args.length>0){run(root.resolve("old"),Integer.parseInt(args[0]),rows,true);return;}
            for(int scene=0;scene<6;scene++)run(root.resolve("scene-"+scene),scene,rows,false);
        }finally{try(var all=Files.walk(root)){for(var p:all.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("ResidentBlazeNearestTest: 346 native target/charge/volley decisions, 4 actual fireball launches, held vertical ray flips, two IDs and 6 Anvil reopens");
    }
}
