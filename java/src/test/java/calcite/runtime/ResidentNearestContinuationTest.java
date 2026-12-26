package calcite.runtime;

import calcite.game.*;
import calcite.game.AuthoritativeMovement.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Native ordinary nearest-player continuation on a real held stock ray and stable zombie body. */
public final class ResidentNearestContinuationTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final Vec3 AT=new Vec3(8.5,64,8.5),ZERO=new Vec3(0,0,0);
    private static final UUID ZOMBIE=new UUID(3171,501),DUMMY=new UUID(3171,502),PLAYER=new UUID(3171,503);
    private static void eq(Object got,Object want){if(!Objects.equals(got,want))throw new AssertionError(got+" != "+want);}
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static ListTag vec(double x,double y,double z){return new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)));}
    private static CompoundTag zombie(boolean narrow){
        var f=new LinkedHashMap<String,Tag>();
        f.put("id",new StringTag("minecraft:zombie"));f.put("UUID",LiveItemEntities.uuidTag(ZOMBIE));
        f.put("Pos",vec(AT.x(),AT.y(),AT.z()));f.put("Motion",vec(0,0,0));f.put("NoGravity",new ByteTag((byte)1));
        f.put("OnGround",new ByteTag((byte)0));f.put("PersistenceRequired",new ByteTag((byte)1));f.put("Health",new FloatTag(20));
        if(narrow)f.put("attributes",new ListTag(10,List.of(new CompoundTag(Map.of(
                "id",new StringTag("minecraft:follow_range"),"base",new DoubleTag(4))))));
        return new CompoundTag(f);
    }
    private static CompoundTag dummy(){
        return new CompoundTag(Map.of("id",new StringTag("minecraft:cow"),"UUID",LiveItemEntities.uuidTag(DUMMY),
                "Pos",vec(2.5,64,2.5),"Motion",vec(0,0,0),"NoAI",new ByteTag((byte)1),
                "NoGravity",new ByteTag((byte)1),"PersistenceRequired",new ByteTag((byte)1)));
    }
    private static void player(LiveItemEntities o,double x){
        var p=new Vec3(x,64,8.5);
        var snap=new Snapshot(new Physics(p,ZERO,false,false,false,false,null,false),new Angles(0,0),
                Profile.SURVIVAL,p,p,ZERO,0,0,0,false,0,true,false);
        o.followSnowballs(PLAYER,100,snap);
    }
    private static LiveResidentMobs.View body(LiveItemEntities o){
        return o.mobViews().stream().filter(m->m.uuid().equals(ZOMBIE)).findFirst().orElseThrow();
    }
    private static void wall(TicketedStockLevel level,boolean visible)throws IOException{
        var w=level.editable(COL).orElseThrow().world();
        int state=visible?0:VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:stone"));
        for(int y=64;y<=66;y++)w.setBlock(11,y,8,state);
    }
    private static void verifyRay(LiveItemPhysics physics,double x,boolean visible){
        var hit=physics.traceProjectile(new Vec3(AT.x(),AT.y()+(double)1.74F,AT.z()),new Vec3(x,64+(double)1.62F,8.5));
        eq(hit==null||hit.missed(),visible);
    }
    private static void run(Path path,int scene,List<String> expected,boolean old)throws Exception{
        var disk=new ItemEntityAnvil(path);boolean narrow=scene==2||scene==3,even=scene==1||scene==3;
        disk.initializeIfAbsent(COL,even?List.of(dummy(),zombie(narrow)):List.of(zombie(narrow)),0,()->{});
        try(var level=ResidentWaterFallTest.level(0);var hold=level.holdSpawn(COL)){
            level.settleBetweenTicks();level.startWork(COL,true);level.startWork(COL,false);
            var o=ResidentWaterFallTest.residents(level,disk,false);o.sunBurning(()->false);
            var rays=new LiveItemPhysics(level,MovementShapeCatalog.builtin(),-64,320);
            eq(body(o).entity(),even?2:1);
            boolean wasVisible=true;int t=0;
            for(String line:expected){
                var f=line.split("\\|");if(Integer.parseInt(f[0])!=scene)continue;
                eq(++t,Integer.parseInt(f[1]));boolean visible=f[2].equals("1");
                double x=Double.longBitsToDouble(Long.parseUnsignedLong(f[3]));
                if(t==1||visible!=wasVisible){wall(level,visible);wasVisible=visible;}
                verifyRay(rays,x,visible);
                player(o,x);o.tick(List.of(COL),Map.of(COL,1L),t,2);
                eq(body(o).position(),AT);eq(body(o).velocity(),ZERO);eq(body(o).health(),20F);
                UUID wanted=f[4].equals("100")?PLAYER:null;
                if(!Objects.equals(o.mobGoalTarget(ZOMBIE),wanted))
                    throw new AssertionError("scene "+scene+" tick "+t+" native target "+wanted+" actual "+o.mobGoalTarget(ZOMBIE));
            }
            if(old)return;
            o.flush(t,()->{});
            var saved=disk.read(COL).entities().stream().filter(r->ZOMBIE.equals(LiveItemEntities.uuid(r.children().get("UUID")))).findFirst().orElseThrow().children();
            check(!saved.containsKey("nearestPlayerGoal")&&!saved.containsKey("UnseenTicks"),"transient nearest goal persisted");
            var again=ResidentWaterFallTest.residents(level,new ItemEntityAnvil(path),false);again.sunBurning(()->false);
            eq(again.mobGoalTarget(ZOMBIE),null);
            wall(level,true);player(again,narrow?12.5:13.5);
            again.tick(List.of(COL),Map.of(COL,1L),1,2);
            eq(again.mobGoalTarget(ZOMBIE),PLAYER);
        }
    }
    public static void main(String[] args)throws Exception{
        List<String> expected;
        try(var in=Objects.requireNonNull(ResidentNearestContinuationTest.class.getResourceAsStream("resident-nearest-continuation-0a957126.tsv"));var r=new BufferedReader(new InputStreamReader(in,StandardCharsets.US_ASCII))){
            expected=r.lines().toList();
        }
        eq(expected.size(),245);var root=Files.createTempDirectory("resident-nearest-continuation");
        try{
            if(args.length>0){run(root.resolve("old"),Integer.parseInt(args[0]),expected,true);return;}
            for(int i=0;i<5;i++)run(root.resolve("scene-"+i),i,expected,false);
            System.out.println("ResidentNearestContinuationTest: 245 native target decisions, physical held LOS/clear changes, two ID parities, range boundary and 5 Anvil reopens");
        }finally{try(var p=Files.walk(root)){for(var f:p.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    }
}
