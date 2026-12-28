package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.game.AuthoritativeMovement.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Native ground target projection and ordinary goal request gating over actual held columns. */
public final class ResidentGroundNavigationTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final UUID COW=new UUID(161,1),MATE=new UUID(161,2),PLAYER=new UUID(161,100);
    private static final Vec3 AT=new Vec3(8.5,64,8.5),ZERO=new Vec3(0,0,0);
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final MovementShapeCatalog SHAPES=shapes();
    private static MovementShapeCatalog shapes(){try{return MovementShapeCatalog.builtin();}catch(IOException e){throw new ExceptionInInitializerError(e);}}
    private static void eq(Object got,Object want,String note){if(!Objects.equals(got,want))throw new AssertionError(note+": "+got+" != "+want);}
    private static void check(boolean yes,String note){if(!yes)throw new AssertionError(note);}
    private static int state(String name){return REG.blockStates().decode(new StringTag("minecraft:"+name));}
    private static ListTag vec(double x,double y,double z){return new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)));}
    private static CompoundTag cow(UUID uuid,boolean gravity,boolean ground,boolean love,boolean absentAi){
        var f=new LinkedHashMap<String,Tag>();
        f.put("id",new StringTag("minecraft:cow"));f.put("UUID",LiveItemEntities.uuidTag(uuid));
        f.put("Pos",vec(uuid.equals(COW)?8.5:14.5,64,8.5));f.put("Motion",vec(0,0,0));
        f.put("PersistenceRequired",new ByteTag((byte)1));f.put("NoGravity",new ByteTag((byte)(gravity?0:1)));
        f.put("OnGround",new ByteTag((byte)(ground?1:0)));f.put("NoAI",new ByteTag((byte)(absentAi?1:0)));
        f.put("Age",new IntTag(0));f.put("Health",new FloatTag(10));
        if(love)f.put("InLove",new IntTag(600));return new CompoundTag(f);
    }
    private static void surfaces(List<String> rows)throws Exception{
        try(var level=ResidentWaterFallTest.level(0);var hold=level.holdSpawn(COL)){
            level.settleBetweenTicks();level.startWork(COL,true);level.startWork(COL,false);
            var world=level.editable(COL).orElseThrow().world();
            int stone=state("stone");world.setBlock(3,63,8,stone);
            for(int y=65;y<=67;y++)world.setBlock(4,y,8,stone);
            // Water is non-air but not legacy solid. The native descent
            // returns the cell ABOVE it rather than looking for a cube.
            world.setBlock(5,63,8,state("water"));world.setBlock(7,319,8,stone);
            world.setBlock(8,63,8,stone);world.setBlock(8,64,8,state("cave_air"));world.setBlock(8,65,8,state("void_air"));
            var physics=new LiveItemPhysics(level,SHAPES,-64,320);
            int count=0;
            for(var line:rows){
                var f=line.split("\\|");if(!f[0].equals("surface"))continue;
                int x=Integer.parseInt(f[1]),y=Integer.parseInt(f[2]),want=Integer.parseInt(f[3]);
                eq(physics.groundNavigationTarget(new BlockPos(x,y,8)),new BlockPos(x,want,8),line);count++;
            }
            eq(count,30,"surface reference rows");
            eq(physics.groundNavigationTarget(new BlockPos(16,64,8)),null,"not a held FULL owner");
            eq(physics.groundNavigationTarget(new BlockPos(8,Integer.MAX_VALUE,8)),null,"unbounded height refused");
        }
    }
    /** Actual saved Anvil holders: native getChunkNow is distinct from
     * peek_chunk and does not admit a missing target. */
    private static void physicalCacheOwner()throws Exception{
        var root=Files.createTempDirectory("stock-navigation-now");
        var east=new ChunkPos(1,0);var first=new BlockPos(8,64,8);var second=new BlockPos(24,64,8);
        try{
            SavedWorldStartTest.setUp(root);StockLocalBlockCommandOwnerTest.seed(root);
            var settings=StockLocalBlockCommandOwnerTest.settings(root);var ticks=SavedChunkTicks.stockOwner();
            byte[] beforeA,beforeB;
            try(var save=SavedWorldStart.open(root)){
                var storage=save.openStockChunkStorage("minecraft:overworld",settings,ticks,FreshStockLighting::project);
                beforeA=storage.load(COL).orElseThrow().document().bytes();
                beforeB=storage.load(east).orElseThrow().document().bytes();
                var workers=new StockPregenTasksTest.Queued();
                try(var level=new TicketedStockLevel(2,2,storage,p->{throw new AssertionError("navigation generated terrain");},
                        workers,true,ticks,()->0L,new SavedChunkFeed.Dimension(-64,24,true))){
                    check(level.holdPregen(COL),"real first hold");level.settleBetweenTicks();
                    check(level.startWork(COL,true),"first saved work");workers.runAll();level.startWork(COL,false);
                    var live=new LiveItemPhysics(level,SHAPES,-64,320);
                    level.clearResidentReadSlots();
                    check(live.groundNavigationTarget(first)!=null,"first held target unavailable");
                    eq(level.residentReadSlots(),List.of(COL.pack()),"native getChunkNow held miss");
                    eq(live.groundNavigationTarget(second),null,"absent target admitted");
                    eq(level.residentReadSlots(),List.of(COL.pack()),"getChunkNow absent did not insert");
                    check(!level.fullDemand().contains(east),"navigation acquired missing target");
                    level.peekDifficultyFull(east); // actual FULL(false) owner remembers none
                    eq(level.residentReadSlots(),List.of(east.pack(),COL.pack()),"native separate no-load none");
                    check(level.holdPregen(east),"real second hold");level.settleBetweenTicks();
                    check(level.startWork(east,true),"second saved work");workers.runAll();level.startWork(east,false);
                    check(level.fullResident(east),"second real body not ready");
                    eq(live.groundNavigationTarget(second),null,"remembered none escaped into current path target");
                    eq(level.residentReadSlots(),List.of(east.pack(),COL.pack()),"cached none was promoted");
                    var actualLoad=new NativeResidentChunkReads.Plan(k->level.fullResidencyOrder(ChunkPos.unpack(k)));
                    actualLoad.load(second);check(level.acceptResidentReads(actualLoad),"actual held load receipt refused");
                    eq(level.residentReadSlots(),List.of(east.pack(),east.pack(),COL.pack()),"new held load replaced native newest slot");
                    check(live.groundNavigationTarget(second)!=null,"new real held cache not visible to path");
                    check(level.unholdPregen(east),"second hold release");level.settleBetweenTicks();
                    check(level.fullDemand().contains(east),"actual held load did not retain UNKNOWN");
                    level.ageTickets(true);level.ageTickets(true);level.settleBetweenTicks();
                    eq(live.groundNavigationTarget(second),null,"stale retired holder visible to navigation");
                    check(!level.fullDemand().contains(east),"getChunkNow revived expired request");
                }
            }
            try(var save=SavedWorldStart.open(root)){
                var storage=save.openStockChunkStorage("minecraft:overworld",settings,ticks,FreshStockLighting::project);
                check(Arrays.equals(beforeA,storage.load(COL).orElseThrow().document().bytes())&&
                        Arrays.equals(beforeB,storage.load(east).orElseThrow().document().bytes()),"native navigation cache changed physical terrain");
            }
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
    // Probe receipts delegate every terrain read to real held stock shapes
    // and blocks. The test never supplies path results, positions, or grounding.
    private static final class Terrain implements LiveItemEntities.World,ExperienceOrb.World {
        final LiveItemPhysics live;int requests,standReads;
        Terrain(TicketedStockLevel level){live=new LiveItemPhysics(level,SHAPES,-64,320);}
        public boolean stockGroundNavigation(){return live.stockGroundNavigation();}
        public BlockPos groundNavigationTarget(BlockPos at){requests++;return live.groundNavigationTarget(at);}
        public boolean available(ChunkPos c){return live.available(c);}
        public boolean residentSearchAccessible(ChunkPos c){return live.residentSearchAccessible(c);}
        public LiveItemEntities.Move move(Vec3 p,Vec3 v){return live.move(p,v);}
        public LiveItemEntities.Move moveBody(Vec3 p,Vec3 v,double w,double h){return live.moveBody(p,v,w,h);}
        public boolean canStand(BlockPos at,double w,double h){standReads++;return live.canStand(at,w,h);}
        public LiveItemEntities.Fluid fluid(Vec3 at){return live.fluid(at);}
        public double groundFriction(Vec3 at){return live.groundFriction(at);}
        public int minY(){return live.minY();}
        public List<BodyKinematics.Contact> blocks(Aabb b){return live.blocks(b);}
        public boolean mobDrops(){return false;}
    }
    private static void observe(LiveItemEntities owner,int scene,int tick){
        double x=tick>=13&&tick<15?16.5:tick>=9&&tick<11?8.5:
                scene==1&&tick>=5&&tick<9?3.5:14.5;
        double y=scene==1&&tick>=3&&tick<5?66:64;
        var p=new Vec3(x,y,8.5);
        var snap=new Snapshot(new Physics(p,ZERO,true,false,false,false,null,false),new Angles(0,0),
                Profile.SURVIVAL,p,p,ZERO,0,0,0,false,0,true,false);
        owner.followSnowballs(PLAYER,100,snap,StockItemData.id("minecraft:wheat"),-1);
    }
    private static LiveResidentMobs.View cow(LiveItemEntities o){
        return o.mobViews().stream().filter(v->v.uuid().equals(COW)).findFirst().orElseThrow();
    }
    private static void goal(Path dir,List<String> rows,int scene,boolean old)throws Exception{
        boolean ground=scene!=2,closed=scene==0||scene==3,breed=scene==3;
        var disk=new ItemEntityAnvil(dir);
        disk.initializeIfAbsent(COL,breed?List.of(cow(COW,ground,ground,true,false),cow(MATE,ground,ground,true,true)):
                List.of(cow(COW,ground,ground,false,false)),0,()->{});
        try(var level=ResidentWaterFallTest.level(0);var hold=level.holdSpawn(COL)){
            level.settleBetweenTicks();level.startWork(COL,true);level.startWork(COL,false);
            if(ground){
                var world=level.editable(COL).orElseThrow().world();int stone=state("stone");
                for(int x=2;x<=15;x++)for(int z=2;z<=15;z++)world.setBlock(x,63,z,stone);
                if(closed)for(int x=7;x<=9;x++)for(int z=7;z<=9;z++)if(x!=8||z!=8)
                    for(int y=64;y<=67;y++)world.setBlock(x,y,z,stone);
            }
            var w=new Terrain(level);
            var o=new LiveItemEntities(w,disk,new StockEntityIds(),UUID::randomUUID);
            o.activate(COL);eq(cow(o).entity(),1,"ordinary goal parity");
            int ticks=0,priorRequests=0,priorReads=0,nativeSearches=0;
            for(var row:rows){
                var f=row.split("\\|");if(!f[0].equals("goal")||Integer.parseInt(f[1])!=scene)continue;
                int tick=Integer.parseInt(f[2]);eq(++ticks,tick,"goal tick");
                if(!breed)observe(o,scene,tick);
                o.tick(List.of(COL),Map.of(COL,1L),tick,2);
                int request=Integer.parseInt(f[3]),searches=Integer.parseInt(f[4]);
                eq(w.standReads>priorReads,searches>nativeSearches,row+" actual stand search");
                if(!old)eq(w.requests-priorRequests,request,row+" normalized target request");
                eq(breed?o.residentKinTarget(COW,true):o.residentTemptTarget(COW),breed?MATE:PLAYER,row+" retained goal");
                if(closed||!ground)eq(cow(o).position(),AT,row+" boxed or airborne");
                if(scene==1&&tick==1)check(cow(o).position().x()>AT.x(),"actual held path failed to move");
                if(ground)check(cow(o).ground(),"lost ground "+row);
                priorReads=w.standReads;priorRequests=w.requests;nativeSearches=searches;
            }
            if(old)return;
            eq(ticks,15,"full fixture ticks");o.flush(ticks,()->{});
            var saved=disk.read(COL).entities().stream().filter(r->COW.equals(LiveItemEntities.uuid(r.children().get("UUID")))).findFirst().orElseThrow();
            check(!saved.children().containsKey("pathTarget")&&!saved.children().containsKey("stockEntityPath"),"transient path persisted");
            var w2=new Terrain(level);var again=new LiveItemEntities(w2,new ItemEntityAnvil(dir),new StockEntityIds(),UUID::randomUUID);
            again.activate(COL);if(!breed)observe(again,scene,1);again.tick(List.of(COL),Map.of(COL,1L),1,2);
            eq(w2.requests,1,"reopened initial request");eq(w2.standReads>0,ground,"reopened search ownership");
        }
    }
    public static void main(String[] args)throws Exception{
        List<String> rows;
        try(var in=Objects.requireNonNull(ResidentGroundNavigationTest.class.getResourceAsStream("resident-ground-navigation-0a957126.tsv"));
            var reader=new BufferedReader(new InputStreamReader(in,StandardCharsets.US_ASCII))){rows=reader.lines().toList();}
        eq(rows.size(),90,"reference rows");
        if(args.length==0){surfaces(rows);physicalCacheOwner();}
        var root=Files.createTempDirectory("resident-ground-navigation");
        try{
            boolean old=args.length>0;
            for(int s=0;s<(old?1:4);s++)goal(root.resolve("case-"+s),rows,s,old);
        }finally{try(var all=Files.walk(root)){for(var p:all.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("ResidentGroundNavigationTest: 30 native surface projections, 60 actual ordinary goal calls/search gates, four physical reopens and two exact saved FULL getChunkNow/cache receipts");
    }
}
