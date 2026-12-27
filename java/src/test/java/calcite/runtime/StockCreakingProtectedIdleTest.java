package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Canonical empty-Brain saved NoAI creaking native constructor and protected ambient stream. */
public final class StockCreakingProtectedIdleTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final BlockPos MATCH=new BlockPos(8,64,8),MISMATCH=new BlockPos(9,64,8),UNHELD=new BlockPos(24,64,8);
    private static final UUID ID=new UUID(1741,1);
    private static final long BASE=0x1741L;
    private static void eq(Object a,Object b,String why){if(!Objects.equals(a,b))throw new AssertionError(why+": "+a+" != "+b);}
    private static ListTag vec(Vec3 p){return new ListTag(6,List.of(new DoubleTag(p.x()),new DoubleTag(p.y()),new DoubleTag(p.z())));}
    private static CompoundTag saved(BlockPos home,boolean silent,Vec3 pos,UUID id){
        var f=new LinkedHashMap<>(StockCreakingOrphanDeathTest.row(home).children());
        f.put("UUID",LiveItemEntities.uuidTag(id));f.put("Pos",vec(pos));
        if(silent)f.put("Silent",new ByteTag((byte)1));return new CompoundTag(f);
    }
    private static final class Oracle {
        final WorldgenRandom.Legacy body;int silenceTicks,due;
        Oracle(int id){
            long seed=RegionCounters.mix(BASE^(long)id);body=new WorldgenRandom.Legacy(seed);
            // Native Body UUID's two nextLongs, yaw, constructor Brain
            // NEAREST_LIVING and NEAREST_PLAYERS, then valid saved empty
            // Brain reconstruction with the same two 20-bound draws.
            body.nextLong();body.nextLong();body.nextFloat();
            body.nextInt(20);body.nextInt(20);body.nextInt(20);body.nextInt(20);
        }
        void tick(){
            int draw=body.nextInt(1000);boolean heard=draw<silenceTicks;silenceTicks++;
            if(heard){silenceTicks=-80;float pitch=(body.nextFloat()-body.nextFloat())*.2F+1F;
                if(!Float.isFinite(pitch)||pitch<.8F||pitch>1.2F)throw new AssertionError("native pitch");due++;}
        }
    }
    private static LiveItemEntities owner(TicketedStockLevel level,ItemEntityAnvil disk,AtomicInteger ids,AtomicInteger sounds)throws Exception{
        var play=new LivePlayWorld(level,true,e->{throw new AssertionError("unexpected terrain publication");});
        var shapes=MovementShapeCatalog.builtin();var physics=new LiveItemPhysics(level,shapes,-64,320,play,false,true);
        var fluids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
            public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}
            public void event(BlockPos p,int id,int data){throw new AssertionError();}
            public void sound(BlockPos p,String id){throw new AssertionError();}
            public void blockChanged(BlockPos p){throw new AssertionError();}
        },new Random(1),1,2,false,true,true);
        physics.residentFluids(new LiveFluidCurrents(play,fluids));
        var o=new LiveItemEntities(physics,disk,ids::incrementAndGet,()->{throw new AssertionError("unexpected body birth");});
        o.bindBodySeeds(new RegionCounters.Seeds(BASE,0),()->74L);o.bindSavedCreakingHomes(sounds::incrementAndGet);
        o.activate(COL);return o;
    }
    private static int trajectory(TicketedStockLevel level,Path root,boolean silent)throws Exception{
        var r=saved(MATCH,silent,new Vec3(8.5,75,8.5),ID);
        var disk=new ItemEntityAnvil(root);disk.initializeIfAbsent(COL,List.of(r),0,()->{});
        var ids=new AtomicInteger();var sounds=new AtomicInteger();var o=owner(level,disk,ids,sounds);
        var reference=new Oracle(1);int earlier=0;
        eq(o.savedCreakingHomes().getFirst().heldHeartMatch(),Optional.of(true),"actual held matching heart");
        eq(o.savedCreakingRandomState(ID).orElseThrow(),reference.body.snapshot(),"native constructor + saved Brain draws");
        var before=List.copyOf(level.fullDemand());
        // Neither stale nor inactive turns advance the native ambient RNG.
        var stale=o.prepareResidents(List.of(COL),Map.of(COL,1L));eq(o.tickPrepared(stale,List.of(COL),Map.of(COL,2L),0,2),false,"stale cut");
        o.tick(List.of(),0,2);eq(o.savedCreakingRandomState(ID).orElseThrow(),reference.body.snapshot(),"idle cut constructor unchanged");
        for(int tick=1;tick<=600;tick++){
            reference.tick();o.tick(List.of(COL),tick,2);
            eq(o.savedCreakingRandomState(ID).orElseThrow(),reference.body.snapshot(),"native ambient private RNG turn "+tick);
            eq(sounds.get(),silent?0:earlier+reference.due,"native level sound seed turn "+tick);
            if(tick%30==0)o.flush(tick,()->{});
            if(tick==240){
                earlier+=reference.due;eq(disk.read(COL).entities(),List.of(r),"saved row unchanged before cold");
                o.unload(COL);o=owner(level,disk,ids,sounds);reference=new Oracle(2);
                eq(o.savedCreakingRandomState(ID).orElseThrow(),reference.body.snapshot(),"cold constructor/Brain and transient ambient reset");
            }
        }
        o.flush(600,()->{});eq(disk.read(COL).entities(),List.of(r),"unchanged physical protected NoAI root");
        eq(o.mobViews().isEmpty(),true,"no generic live mob");eq(o.views().isEmpty(),true,"no drops");
        eq(List.copyOf(level.fullDemand()),before,"no new demand");eq(ids.get(),2,"two source constructors");
        int due=earlier+reference.due;if(due<3)throw new AssertionError("insufficient native ambient due draws");
        return due;
    }
    private static void mixed(TicketedStockLevel level,Path root,boolean near)throws Exception{
        var alive=saved(MATCH,false,new Vec3(4.5,75,4.5),ID);
        UUID other=new UUID(1741,55);var orphan=saved(MISMATCH,false,near?new Vec3(5.3,75,4.5):new Vec3(11.5,75,11.5),other);
        var disk=new ItemEntityAnvil(root);disk.initializeIfAbsent(COL,List.of(alive,orphan),0,()->{});
        var sounds=new AtomicInteger();var o=owner(level,disk,new AtomicInteger(),sounds);var a=new Oracle(1);var b=new Oracle(2);
        for(int t=1;t<=20;t++){
            if(!near)a.tick();o.tick(List.of(COL),t,2);o.flush(t,()->{});
            eq(o.savedCreakingRandomState(ID).orElseThrow(),a.body.snapshot(),"mixed protected stream "+t);
            if(t<20||near)eq(o.savedCreakingRandomState(other).orElseThrow(),b.body.snapshot(),"dead/unsupported body no ambient draw "+t);
        }
        eq(disk.read(COL).entities(),near?List.of(alive,orphan):List.of(alive),"separated orphan retires, near pushing refuses");
        eq(sounds.get(),a.due,"ordered protected sound seed");
    }
    private static void refused(TicketedStockLevel level,Path root,String kind)throws Exception{
        var r=saved(kind.equals("unheld")?UNHELD:MATCH,false,new Vec3(8.5,75,8.5),ID);
        var disk=new ItemEntityAnvil(root);disk.initializeIfAbsent(COL,List.of(r),0,()->{});
        var ids=new AtomicInteger();var sounds=new AtomicInteger();var o=owner(level,disk,ids,sounds);
        if(kind.equals("stale"))disk.write(Map.of(COL,disk.read(COL)),Map.of(COL,List.of(saved(MISMATCH,true,new Vec3(8.5,75,8.5),ID))),1,()->{});
        if(kind.equals("player")){
            var p=new Vec3(8.5,75,8.5);var z=new Vec3(0,0,0);var physics=new AuthoritativeMovement.Physics(p,z,true,false,false,false,null,false);
            level.enter(707,new AuthoritativeMovement.Snapshot(physics,new AuthoritativeMovement.Angles(0,0),
                    AuthoritativeMovement.Profile.SURVIVAL,p,p,z,0,0,0,false,0,true,false));
        }
        try{
            var original=o.savedCreakingRandomState(ID).orElseThrow();
            for(int t=1;t<=80;t++)o.tick(List.of(COL),t,2);o.flush(80,()->{});
            eq(o.savedCreakingRandomState(ID).orElseThrow(),original,kind+" no ambient draw");eq(sounds.get(),0,kind+" no sound seed");
        }finally{if(kind.equals("player"))level.leave(707);}
    }
    public static void main(String[] args)throws Exception{
        Path root=Files.createTempDirectory("stock-creaking-protected");
        var store=new StockSavedCreakingHomeTest.Store(root.resolve("terrain"));
        try(var level=TicketedStockReadinessTest.level(store);var held=level.holdSpawn(COL)){
            level.settleBetweenTicks();level.startWork(COL,true);level.startWork(COL,false);
            eq(ScalarItemStacks.builtin().stockSoundId("minecraft:entity.creaking.ambient")>=0,true,"native registered ambient");
            int audible=trajectory(level,root.resolve("audible"),false),silent=trajectory(level,root.resolve("silent"),true);
            eq(audible,silent,"Silent keeps same body draws");
            mixed(level,root.resolve("mixed"),false);mixed(level,root.resolve("near"),true);
            for(String kind:List.of("unheld","stale","player"))refused(level,root.resolve(kind),kind);
            System.out.println("StockCreakingProtectedIdleTest: 1,200 exact physical NoAI ambient turns, "+audible+" audible draws/"+silent+" Silent same private due draws, four cold constructor+Brain states; separated orphan/live 20 turns and near/three refusal controls");
        }finally{try(var f=Files.walk(root)){for(var p:f.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
