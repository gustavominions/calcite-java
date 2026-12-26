package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.game.AuthoritativeMovement.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Real stock FollowParent selector and path request cadence, not a native pathfinder equivalence claim. */
public final class ResidentParentGoalTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final UUID CHILD=new UUID(159,1),PARENT=new UUID(159,2),PLAYER=new UUID(159,100);
    private static final Vec3 AT=new Vec3(8.5,64,8.5),ZERO=new Vec3(0,0,0);
    private static void eq(Object got,Object want){if(!Objects.equals(got,want))throw new AssertionError(got+" != "+want);}
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static ListTag vec(double x,double y,double z){return new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)));}
    private static CompoundTag cow(UUID uuid,boolean child,int age,boolean ground,boolean dead){
        var f=new LinkedHashMap<String,Tag>();
        f.put("id",new StringTag("minecraft:cow"));f.put("UUID",LiveItemEntities.uuidTag(uuid));
        f.put("Pos",vec(child?8.5:14.5,64,8.5));f.put("Motion",vec(0,0,0));
        f.put("NoAI",new ByteTag((byte)(child?0:1)));f.put("NoGravity",new ByteTag((byte)(ground?0:1)));
        f.put("OnGround",new ByteTag((byte)(ground?1:0)));f.put("PersistenceRequired",new ByteTag((byte)1));
        f.put("Age",new IntTag(age));f.put("Health",new FloatTag(dead?0:10));
        if(dead)f.put("DeathTime",new ShortTag((short)0));
        return new CompoundTag(f);
    }
    // Every counted path probe goes to the real held stock voxel/shape owner.
    private static final class Terrain implements LiveItemEntities.World,ExperienceOrb.World{
        final LiveItemPhysics live;int standReads;
        Terrain(TicketedStockLevel level)throws IOException{live=new LiveItemPhysics(level,MovementShapeCatalog.builtin(),-64,320);}
        public boolean available(ChunkPos c){return live.available(c);}
        public boolean residentSearchAccessible(ChunkPos c){return live.residentSearchAccessible(c);}
        public LiveItemEntities.Move move(Vec3 p,Vec3 v){return live.move(p,v);}
        public LiveItemEntities.Move moveBody(Vec3 p,Vec3 v,double w,double h){return live.moveBody(p,v,w,h);}
        public LiveItemEntities.Move simpleDryAir(Vec3 p,double w,double h,Vec3 v){return live.simpleDryAir(p,w,h,v);}
        public LiveItemEntities.Move simpleDryFloor(Vec3 p,double w,double h,Vec3 v,boolean ground){return live.simpleDryFloor(p,w,h,v,ground);}
        public boolean canStand(BlockPos p,double w,double h){standReads++;return live.canStand(p,w,h);}
        public LiveItemEntities.Fluid fluid(Vec3 p){return live.fluid(p);}
        public double groundFriction(Vec3 p){return live.groundFriction(p);}
        public int minY(){return -64;}
        public List<BodyKinematics.Contact> blocks(Aabb b){return live.blocks(b);}
        public Vec3 residentGrowth(Vec3 p,float w0,float h0,float w,float h){return live.residentGrowth(p,w0,h0,w,h);}
        public boolean mobDrops(){return false;}
    }
    private static void observe(LiveItemEntities o){
        var p=new Vec3(3.5,64,8.5);
        var snap=new Snapshot(new Physics(p,ZERO,true,false,false,false,null,false),new Angles(0,0),
                Profile.SURVIVAL,p,p,ZERO,0,0,0,false,0,true,false);
        o.followSnowballs(PLAYER,100,snap,StockItemData.id("minecraft:wheat"),-1);
    }
    private static LiveResidentMobs.View body(LiveItemEntities o){
        return o.mobViews().stream().filter(m->m.uuid().equals(CHILD)).findFirst().orElseThrow();
    }
    private static void terrain(TicketedStockLevel level,boolean enclosed)throws IOException{
        var world=level.editable(COL).orElseThrow().world();
        int stone=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:stone"));
        for(int x=2;x<=15;x++)for(int z=2;z<=15;z++)world.setBlock(x,63,z,stone);
        if(enclosed)for(int x=7;x<=9;x++)for(int z=7;z<=9;z++)if(x!=8||z!=8)
            for(int y=64;y<=66;y++)world.setBlock(x,y,z,stone);
    }
    private static void run(Path dir,int scene,boolean enclosed,List<String> expected,String probe)throws Exception{
        boolean ground=scene==0,competing=scene==1,dying=scene==2;
        var disk=new ItemEntityAnvil(dir);var child=cow(CHILD,true,scene==3?-1:-1000,ground,false);
        var parent=cow(PARENT,false,0,ground,dying);
        disk.initializeIfAbsent(COL,competing?List.of(parent,child):List.of(child,parent),0,()->{});
        try(var level=ResidentWaterFallTest.level(0);var hold=level.holdSpawn(COL)){
            level.settleBetweenTicks();level.startWork(COL,true);level.startWork(COL,false);
            if(ground)terrain(level,enclosed);
            var w=new Terrain(level);var o=new LiveItemEntities(w,disk,new StockEntityIds(),UUID::randomUUID);o.activate(COL);
            eq(body(o).entity(),competing?2:1);
            int t=0,previousReads=0,previousRequests=0;
            for(String line:expected){
                var f=line.split("\\|");if(Integer.parseInt(f[0])!=scene)continue;
                eq(++t,Integer.parseInt(f[1]));
                if(competing)observe(o);
                o.tick(List.of(COL),Map.of(COL,1L),t,2);
                UUID wanted=Integer.parseInt(f[2])==0?null:PARENT;
                eq(o.residentKinTarget(CHILD,false),wanted); // existing observable target (old behavior probe)
                if(probe.equals("competition"))return;
                int requests=Integer.parseInt(f[4]);
                if(enclosed){
                    // An enclosed root finds no usable path. A genuine new
                    // request must therefore consult the real stand owner;
                    // no generic 11-full-pass throttle, no reduced pass read.
                    eq(w.standReads>previousReads,requests>previousRequests);
                }
                if(!probe.equals("cadence")){
                    var g=o.residentParentGoal(CHILD);eq(g.parent(),wanted);
                    eq(g.recalc(),Integer.parseInt(f[3]));eq(g.requests(),(long)requests);
                    if(competing)eq(o.residentTemptTarget(CHILD),PLAYER);
                }
                if((!ground&&scene!=3)||enclosed)eq(body(o).position(),AT);
                if(scene==3)check(!body(o).baby(),"actual age boundary did not grow");
                if(ground&&!enclosed){check(body(o).position().x()>AT.x(),"held path did not move child");check(body(o).ground(),"actual floor lost");}
                previousReads=w.standReads;previousRequests=requests;
            }
            if(!probe.isEmpty())return;
            o.flush(t,()->{});var saved=disk.read(COL).entities().stream().filter(r->CHILD.equals(LiveItemEntities.uuid(r.children().get("UUID")))).findFirst().orElseThrow();
            check(!saved.children().containsKey("parent")&&!saved.children().containsKey("parentRecalc"),"transient goal persisted");
            // Real new admission resets request clock. The grown scene has
            // no parent goal on its first pass; all other fixtures still
            // have a parent at sufficient distance.
            var again=new LiveItemEntities(new Terrain(level),new ItemEntityAnvil(dir),new StockEntityIds(),UUID::randomUUID);
            again.activate(COL);
            if(competing)observe(again);
            again.tick(List.of(COL),Map.of(COL,1L),1,2);
            eq(again.residentParentGoal(CHILD).requests(),scene==3?0L:1L);
            eq(again.residentKinTarget(CHILD,false),scene==3?null:PARENT);
        }
    }
    public static void main(String[] args)throws Exception{
        List<String> expected;
        try(var in=Objects.requireNonNull(ResidentParentGoalTest.class.getResourceAsStream("resident-parent-goal-0a957126.tsv"));var r=new BufferedReader(new InputStreamReader(in,StandardCharsets.US_ASCII))){
            expected=r.lines().toList();
        }
        eq(expected.size(),57);var root=Files.createTempDirectory("resident-parent-goal");
        try{
            if(args.length>0){String probe=args[0];run(root.resolve("old"),probe.equals("competition")?1:0,probe.equals("cadence"),expected,probe);return;}
            for(int s=0;s<4;s++)run(root.resolve("scene-"+s),s,false,expected,"");
            run(root.resolve("enclosed"),0,true,expected,"");
            System.out.println("ResidentParentGoalTest: 57 native goal observations + 16 physical enclosed cadence turns, concurrent tempting, both entity parities, dying parent reacquisition and age boundary, five physical reopens");
        }finally{try(var p=Files.walk(root)){for(var f:p.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    }
}
