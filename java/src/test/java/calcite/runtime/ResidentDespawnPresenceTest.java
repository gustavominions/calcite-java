package calcite.runtime;

import calcite.game.*;
import calcite.game.AuthoritativeMovement.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Native checkDespawn uses non-spectating players still in the level, not alive enemies. */
public final class ResidentDespawnPresenceTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final Vec3 ZERO=new Vec3(0,0,0);
    private static final UUID DEAD=new UUID(1739,1);
    private static UUID body(int id){return new UUID(1739,id+100);}
    private static void eq(Object got,Object expected){
        if(!Objects.equals(got,expected))throw new AssertionError(got+" != "+expected);
    }
    private static ListTag vec(double x,double y,double z){return new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)));}
    private static CompoundTag row(int id,String type,double x,boolean persistent){
        var f=new LinkedHashMap<String,Tag>();
        f.put("id",new StringTag("minecraft:"+type));f.put("UUID",LiveItemEntities.uuidTag(body(id)));
        f.put("Pos",vec(x,64,8.5));f.put("Motion",vec(0,0,0));f.put("NoAI",new ByteTag((byte)1));
        f.put("NoGravity",new ByteTag((byte)1));f.put("OnGround",new ByteTag((byte)1));
        if(persistent)f.put("PersistenceRequired",new ByteTag((byte)1));
        return new CompoundTag(f);
    }
    private static Snapshot observation(Vec3 at,Mode mode,boolean alive,boolean changing){
        var body=new Body(PlayerPose.STANDING,1,.6F,false,false,false,false,0,.08,alive);
        var profile=new Profile(mode,Abilities.SURVIVAL,new Posture(false,!alive,false,false,changing),body);
        return new Snapshot(new Physics(at,ZERO,true,false,false,false,null,false),new Angles(0,0),profile,
                at,at,ZERO,0,0,0,false,0,true,false);
    }
    private static void follow(LiveItemEntities owner,UUID id,int entity,double x,Mode mode,boolean alive,boolean inLevel,boolean changing){
        owner.followSnowballs(id,entity,observation(new Vec3(x,64,8.5),mode,alive,changing),-1,-1,
                ResidentHostileSight.PLAIN,null,"test",inLevel);
    }
    private static void far(LiveItemEntities owner,int count){
        for(int i=0;i<count;i++)follow(owner,new UUID(1739,10+i),1000+i,240+i,Mode.SURVIVAL,true,true,false);
    }
    private static void dead(LiveItemEntities owner,double x,Mode mode,boolean present){
        follow(owner,DEAD,501,x,mode,false,present,false);
    }
    private static List<UUID> ids(LiveItemEntities owner){
        return owner.mobViews().stream().map(LiveResidentMobs.View::uuid).toList();
    }
    private static List<UUID> saved(ItemEntityAnvil disk)throws Exception{
        return disk.read(COL).entities().stream().map(r->LiveItemEntities.uuid(r.children().get("UUID"))).toList();
    }
    private static void tick(LiveItemEntities owner,boolean active,long time)throws Exception{
        owner.tick(active?List.of(COL):List.of(),Map.of(COL,1L),time,2);
    }
    private static void farBoundary(TicketedStockLevel terrain,Path dir,int count,boolean active)throws Exception{
        var disk=new ItemEntityAnvil(dir);
        disk.initializeIfAbsent(COL,List.of(row(1,"zombie",8.5,false),row(2,"zombie",9.5,true)),0,()->{});
        var o=ResidentWaterFallTest.residents(terrain,disk,true);
        far(o,count);dead(o,136.5,Mode.SURVIVAL,true); // exactly 128
        tick(o,active,1);eq(ids(o),List.of(body(1),body(2)));
        o.flush(1,()->{});eq(saved(disk),List.of(body(1),body(2)));
        far(o,count);dead(o,Math.nextUp(136.5),Mode.CREATIVE,true); // strictly beyond 128
        tick(o,active,2);eq(ids(o),List.of(body(2)));
        o.flush(2,()->{});eq(saved(disk),List.of(body(2)));
        // Reopen the actual saved entity Anvil; the removed row stays gone.
        var reopen=ResidentWaterFallTest.residents(terrain,new ItemEntityAnvil(dir),true);
        eq(ids(reopen),List.of(body(2)));
    }
    private static void retire(TicketedStockLevel terrain,Path dir,int count)throws Exception{
        var disk=new ItemEntityAnvil(dir);disk.initializeIfAbsent(COL,List.of(row(3,"zombie",8.5,false)),0,()->{});
        var o=ResidentWaterFallTest.residents(terrain,disk,true);
        far(o,count);dead(o,40.5,Mode.CREATIVE,true);tick(o,false,1);eq(ids(o),List.of(body(3)));
        // No near living enemy; a loaded dead motion sample may continue
        // after the session's actual removal. The presence flag wins.
        far(o,count);dead(o,40.5,Mode.CREATIVE,false);tick(o,false,2);eq(ids(o),List.of());
        o.flush(2,()->{});eq(saved(disk),List.of());
    }
    private static void turnCache(TicketedStockLevel terrain,Path dir,boolean remove)throws Exception{
        var disk=new ItemEntityAnvil(dir);
        disk.initializeIfAbsent(COL,List.of(row(4,"zombie",7.5,false),row(5,"zombie",9.5,false)),0,()->{});
        var o=ResidentWaterFallTest.residents(terrain,disk,true);
        far(o,13);dead(o,40.5,Mode.SURVIVAL,true);
        var turns=new ArrayList<Integer>();
        o.sunlight(eyes->{
            turns.add(eyes.x());
            // The first active ordinary mob has consumed the indexed nearest
            // observer cut. Update that same owner before the next body.
            if(eyes.x()==7){
                if(remove)o.forgetPlayer(501);
                else dead(o,240,Mode.SURVIVAL,true);
            }
            return 0;
        });
        tick(o,true,1);eq(turns,List.of(7));eq(ids(o),List.of(body(4)));
        o.flush(1,()->{});eq(saved(disk),List.of(body(4)));
    }
    private static long mix(long z){z=(z^(z>>>30))*0xbf58476d1ce4e5b9L;z=(z^(z>>>27))*0x94d049bb133111ebL;return z^(z>>>31);}
    private static long seedForZero(){
        for(long seed=0;seed<100000;seed++){
            var r=new Random(mix(seed^1));r.nextLong();r.nextLong();r.nextFloat();
            if(r.nextInt(800)==0)return seed;
        }
        throw new AssertionError("seed not found");
    }
    private static void idle(TicketedStockLevel terrain,Path dir)throws Exception{
        var disk=new ItemEntityAnvil(dir);disk.initializeIfAbsent(COL,List.of(row(6,"blaze",8.5,false)),0,()->{});
        var o=new LiveItemEntities(new LiveItemPhysics(terrain,MovementShapeCatalog.builtin(),-64,320),
                disk,new StockEntityIds(),()->{throw new AssertionError("seed-backed body");});
        o.bindBodySeeds(new RegionCounters.Seeds(seedForZero(),0),()->0L);o.activate(COL);
        for(int t=1;t<=301;t++)tick(o,true,t);
        eq(o.residentIdleTicks(body(6)),602);
        var expected=WorldgenRandom.Legacy.fromState(o.bodyRandomState(body(6)).orElseThrow());
        eq(expected.nextInt(800),0);
        // At exactly 32, the native idle draw runs, but neither discard
        // nor reset applies even when the draw is zero.
        dead(o,40.5,Mode.SURVIVAL,true);tick(o,true,302);
        eq(o.residentIdleTicks(body(6)),604);eq(o.bodyRandomState(body(6)).orElseThrow(),expected.snapshot());
        expected.nextInt(800);
        // Inside 32, consume the next draw then reset; this NoAI blaze's
        // native Monster.updateNoActionTime adds two afterwards.
        far(o,13);dead(o,Math.nextDown(40.5),Mode.CREATIVE,true);tick(o,true,303);
        eq(o.residentIdleTicks(body(6)),2);eq(o.bodyRandomState(body(6)).orElseThrow(),expected.snapshot());
        // Spectating, crossing dimension or a retired observer alone
        // should not reset the idle timer (and no nearest means no draw).
        dead(o,8.5,Mode.SPECTATOR,true);tick(o,true,304);eq(o.residentIdleTicks(body(6)),4);
        follow(o,DEAD,501,8.5,Mode.SURVIVAL,false,true,true);tick(o,true,305);eq(o.residentIdleTicks(body(6)),6);
        dead(o,8.5,Mode.SURVIVAL,false);tick(o,true,306);eq(o.residentIdleTicks(body(6)),8);
        eq(o.bodyRandomState(body(6)).orElseThrow(),expected.snapshot());
        o.flush(306,()->{});eq(saved(disk),List.of(body(6)));
    }
    public static void main(String[] args)throws Exception{
        Path root=Files.createTempDirectory("resident-despawn-presence");
        try(var level=ResidentWaterFallTest.level(0);var hold=level.holdSpawn(COL)){
            level.settleBetweenTicks();level.startWork(COL,true);level.startWork(COL,false);
            farBoundary(level,root.resolve("listed-small"),1,false);
            if(args.length>0&&Arrays.asList(args).contains("--old-owner-probe"))return;
            farBoundary(level,root.resolve("listed-index"),13,false);
            farBoundary(level,root.resolve("active-small"),1,true);
            farBoundary(level,root.resolve("active-index"),13,true);
            retire(level,root.resolve("retire-small"),1);retire(level,root.resolve("retire-index"),13);
            turnCache(level,root.resolve("move"),false);turnCache(level,root.resolve("forget"),true);
            idle(level,root.resolve("idle"));
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("ResidentDespawnPresenceTest: four strict 128 active/listed boundaries, two retired-player cases, two actual indexed between-body updates, strict 32 idle draws and 306 real active body turns");
    }
}
