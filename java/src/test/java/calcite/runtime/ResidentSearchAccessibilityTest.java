package calcite.runtime;

import calcite.game.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Native entity-section search ignores a pinned or late-flush but not accessible holder. */
public final class ResidentSearchAccessibilityTest {
    private static final ChunkPos A=new ChunkPos(0,0),B=new ChunkPos(7,0);
    private static final UUID HURT=new UUID(1785,1),HURTER=new UUID(1785,2),NEAR=new UUID(1785,3),REMOTE=new UUID(1785,4);
    private static ListTag vec(double x,double y,double z){return new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)));}
    private static void eq(Object got,Object want){if(!Objects.equals(got,want))throw new AssertionError(got+" != "+want);}
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static CompoundTag mob(UUID id,String type,double x,double z,boolean noAI,int age,int love,double range){
        var f=new LinkedHashMap<String,Tag>();
        f.put("id",new StringTag("minecraft:"+type));f.put("UUID",LiveItemEntities.uuidTag(id));
        f.put("Pos",vec(x,64,z));f.put("Motion",vec(0,0,0));f.put("NoAI",new ByteTag((byte)(noAI?1:0)));
        f.put("NoGravity",new ByteTag((byte)1));f.put("OnGround",new ByteTag((byte)1));f.put("PersistenceRequired",new ByteTag((byte)1));
        f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        if(age!=0)f.put("Age",new IntTag(age));if(love!=0)f.put("InLove",new IntTag(love));
        if(range>0)f.put("attributes",new ListTag(10,List.of(new CompoundTag(Map.of("id",new StringTag("minecraft:follow_range"),
                "base",new DoubleTag(range))))));
        return new CompoundTag(f);
    }
    private static void install(TicketedStockLevel level,ChunkPos p)throws Exception{
        long until=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(8);
        do{
            level.settleBetweenTicks();level.startWork(p,true);level.startWork(p,false);level.promoteWaitingBodies();
            if(level.fullResident(p))return;
            Thread.sleep(1);
        }while(System.nanoTime()<until);
        throw new AssertionError("fixture FULL not installed "+p);
    }
    private static int entity(LiveItemEntities o,UUID who){
        return o.mobViews().stream().filter(v->v.uuid().equals(who)).findFirst().orElseThrow().entity();
    }
    private static LiveItemEntities open(TicketedStockLevel level,ItemEntityAnvil disk,ChunkPos a,ChunkPos b)throws Exception{
        var o=new LiveItemEntities(new LiveItemPhysics(level,MovementShapeCatalog.builtin(),-64,320),
                disk,new AtomicInteger()::incrementAndGet,UUID::randomUUID);
        o.activate(a);o.activate(b);return o;
    }
    private static void tick(LiveItemEntities o,ChunkPos c,int low,int high)throws Exception{
        for(int t=low;t<=high;t++)o.tick(List.of(c),Map.of(c,1L),t,2);
    }
    private static void hurt(LiveItemEntities o)throws Exception{
        tick(o,A,1,2);
        o.smallFireballHit(entity(o,HURT),new Vec3(0,0,.1),HURTER);
        tick(o,A,3,6);
        eq(o.mobGoalTarget(HURT),HURTER);eq(o.mobGoalTarget(NEAR),HURTER);
    }
    private static void alert(Path dir,boolean pinned,boolean old)throws Exception{
        var disk=new ItemEntityAnvil(dir);
        disk.initializeIfAbsent(A,List.of(mob(HURT,"zombie",8.5,8.5,false,0,0,128),
                mob(HURTER,"blaze",11.5,8.5,true,0,0,0),mob(NEAR,"zombie",3.5,8.5,true,0,0,0)),0,()->{});
        disk.initializeIfAbsent(B,List.of(mob(REMOTE,"zombie",120.5,8.5,true,0,0,0)),0,()->{});
        try(var level=ResidentWaterFallTest.level(0);var anchor=level.holdSpawn(A)){
            var other=level.holdSpawn(B);
            try{
                install(level,A);install(level,B);var o=open(level,disk,A,B);
                check(level.fullResident(B),"control FULL missing");
                if(pinned)level.pin(B);
                other.close();level.settleBetweenTicks();
                try{
                    check(!level.fullResident(B),"withdrawn still accessible");
                    eq(level.full(B).isPresent(),pinned);
                    eq(o.loadedColumns(),Set.of(A,B));var before=disk.read(B);
                    hurt(o);
                    eq(o.mobGoalTarget(REMOTE),null);
                    eq(disk.read(B),before);eq(o.loadedColumns(),Set.of(A,B));
                    check(!level.fullResident(B),"alert acquired holder");
                    if(old)return;
                    o.flush(6,()->{});o.unload(B);
                    eq(disk.read(B),before);
                }finally{if(pinned)level.unpin(B);}
            }finally{other.close();}
        }
        // New physical owner after fresh FULL demands and the old
        // resident row's normal flush/unload: same candidate becomes eligible.
        try(var level=ResidentWaterFallTest.level(0);var anchor=level.holdSpawn(A);var returned=level.holdSpawn(B)){
            install(level,A);install(level,B);var reopened=open(level,new ItemEntityAnvil(dir),A,B);
            check(level.fullResident(B),"return not FULL");
            // The first run's target itself is not saved, but its
            // hurt-by timestamp is. Start a new actual hurt once the
            // reopened body has a distinct nonzero turn stamp.
            hurt(reopened);eq(reopened.mobGoalTarget(REMOTE),HURTER);
        }
    }
    private static UUID kin(int i){return new UUID(1785,10+i);}
    private static void kin(Path dir)throws Exception{
        var source=A;var denied=new ChunkPos(1,0);double x=15.5;
        var disk=new ItemEntityAnvil(dir);
        disk.initializeIfAbsent(source,List.of(mob(kin(1),"pig",x,4.5,false,-1000,0,0),
                mob(kin(2),"pig",x-4.5,4.5,true,0,0,0),
                mob(kin(3),"cow",x,12.5,false,0,600,0),
                mob(kin(4),"cow",x-4.5,12.5,true,0,600,0)),0,()->{});
        disk.initializeIfAbsent(denied,List.of(mob(kin(5),"pig",x+3.5,4.5,true,0,0,0),
                mob(kin(6),"cow",x+3.5,12.5,true,0,600,0)),0,()->{});
        try(var level=ResidentWaterFallTest.level(0)){
            var other=level.holdSpawn(denied);
            try{
                install(level,denied);level.pin(denied);
                try{
                    other.close();level.settleBetweenTicks();
                    check(!level.fullResident(denied),"old pinned holder still accessible");
                    try(var anchor=level.holdSpawn(source)){
                        install(level,source);
                        check(level.fullResident(source)&&!level.fullResident(denied),"distinct published access");
                        check(level.full(denied).isPresent(),"physical pinned body must persist");
                        var o=open(level,disk,source,denied);var before=disk.read(denied);
                        // The stock acquisition owner receives an explicit body
                        // turn on a held column; this is not a native ticket/tick-
                        // eligibility proof while the neighbor awaits rehold.
                        tick(o,source,1,1);
                        eq(o.residentKinTarget(kin(1),false),kin(2));
                        eq(o.residentKinTarget(kin(3),true),kin(4));
                        eq(disk.read(denied),before);check(!level.fullResident(denied),"kin acquired holder");
                        o.flush(1,()->{});o.unload(denied);eq(disk.read(denied),before);
                    }
                }finally{level.unpin(denied);}
            }finally{other.close();}
        }
    }
    public static void main(String[] args)throws Exception{
        Path root=Files.createTempDirectory("resident-search-access");
        try{
            if(args.length>0&&Arrays.asList(args).contains("--old-kin-probe")){kin(root.resolve("kin"));return;}
            boolean old=Arrays.asList(args).contains("--old-owner-probe");
            alert(root.resolve("withdrawn"),false,old);
            if(!old){alert(root.resolve("pinned"),true,false);kin(root.resolve("kin"));}
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("ResidentSearchAccessibilityTest: real withdrawn/pinned recipient refusal, reheld physical row accepts; pinned closer parent/partner excluded without acquisition");
    }
}
