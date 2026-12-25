package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Actual stock saved free rocket: CAL-3046 Body.land after its self move. */
public final class FreeRocketLandingTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static void same(double got,double wanted){if(Double.doubleToRawLongBits(got)!=Double.doubleToRawLongBits(wanted))throw new AssertionError(got+" != "+wanted);}
    private static ListTag vector(double x,double y,double z){return new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)));}
    private static CompoundTag row(double start,double vy,Tag prior){
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:firework_rocket"));
        f.put("UUID",LiveItemEntities.uuidTag(new UUID(0,3046)));f.put("Pos",vector(8.5,start,8.5));
        f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));f.put("Motion",vector(0,vy,0));
        f.put("Life",new IntTag(1));f.put("LifeTime",new IntTag(30));
        f.put("FireworksItem",new CompoundTag(Map.of("id",new StringTag("minecraft:firework_rocket"),"count",new IntTag(1))));
        if(prior!=null)f.put("fall_distance",prior);return new CompoundTag(f);
    }
    private static double savedFall(ItemEntityAnvil store)throws Exception{
        var tag=store.read(COL).entities().getFirst().children().get("fall_distance");
        if(!(tag instanceof DoubleTag n))throw new AssertionError("fall not saved as Double: "+tag);
        return n.value();
    }
    private static final class Draws extends Random{
        int floats;
        Draws(long seed){super(seed);}
        @Override public float nextFloat(){floats++;return super.nextFloat();}
    }
    private static LiveItemEntities owner(TicketedStockLevel level,ItemEntityAnvil store,Runnable draws)throws Exception{
        var shapes=MovementShapeCatalog.builtin();var play=new LivePlayWorld(level,true,e->{});
        var fluids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
            public void destroyWithDrops(BlockPos p,int limit){throw new AssertionError();}
            public void event(BlockPos p,int id,int data){throw new AssertionError();}
            public void sound(BlockPos p,String sound){throw new AssertionError();}
            public void blockChanged(BlockPos p){throw new AssertionError();}
        },new Random(1),1,2,false,true,true);
        var physics=new LiveItemPhysics(level,shapes,-64,320,play,true,true);
        physics.residentFluids(new LiveFluidCurrents(play,fluids));physics.farmlandDraw(draws);
        var owner=new LiveItemEntities(physics,store,new AtomicInteger()::incrementAndGet,UUID::randomUUID);owner.activate(COL);return owner;
    }
    private static int state(String name,int moisture){
        return name.equals("farmland")?REG.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:farmland"),"properties",new CompoundTag(Map.of("moisture",new StringTag(""+moisture)))))):REG.blockStates().decode(new StringTag("minecraft:"+name));
    }
    private static void run(String name,int moisture,double start,double vy,Tag prior,double pending,boolean twoTurns,int expectedDraws,boolean water)throws Exception{
        var root=Files.createTempDirectory("free-rocket-landing");
        int state=state(name,moisture);
        var random=new Draws(3046);var oracle=new Random(3046);oracle.nextInt();
        try(var level=ResidentWaterFallTest.level(state);var hold=level.holdSpawn(COL);
            var simulation=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),new TicketedStockSimulation.Hooks(){
                public void block(ScheduledBlockTicks.Owned tick){throw new AssertionError(tick);}
                public void fluid(ScheduledBlockTicks.Owned tick){throw new AssertionError(tick);}
                public void save(BlockPos.ChunkPos chunk,SavedChunkTicks.Queues queues,long time){throw new AssertionError(chunk);}
            })){
            level.settleBetweenTicks();level.startWork(COL,true);level.startWork(COL,false);simulation.bindRandomTicks(()->0,random);
            var store=new ItemEntityAnvil(root);store.initializeIfAbsent(COL,List.of(row(start,vy,prior)),0,()->{});
            var owner=owner(level,store,simulation::drawFarmlandFall);
            owner.tick(List.of(COL),1,2);owner.flush(1,()->{});
            var view=owner.fireworkViews().getFirst();double first=view.position().y();
            double floor=name.equals("farmland")?64.9375:65;
            if(twoTurns){
                if(!(first>floor&&first<start))throw new AssertionError("first movement not airborne "+view);
                same(savedFall(store),pending+(start-first));same(view.velocity().y(),vy+.04);
                if(random.floats!=0)throw new AssertionError("early landing draw");
                owner.unload(COL);owner.activate(COL);owner.tick(List.of(COL),2,2);owner.flush(2,()->{});
                view=owner.fireworkViews().getFirst();same(view.position().y(),floor);same(savedFall(store),0);
            }else if(water){
                if(!(first<64+1.0))throw new AssertionError("rocket did not enter water");same(savedFall(store),0);
            }else if(name.equals("air")){
                same(savedFall(store),pending+(first<start?start-first:0));
            }else{
                same(first,floor);same(savedFall(store),0);
            }
            if(random.floats!=expectedDraws)throw new AssertionError("farmland draw count "+random.floats+" wanted "+expectedDraws);
            if(name.equals("farmland")||name.equals("stone")){
                if(level.block(new BlockPos(8,64,8)).orElseThrow()!=state)throw new AssertionError("rocket trampled/edited floor");
                owner.unload(COL);owner.activate(COL);owner.tick(List.of(COL),3,2);owner.flush(3,()->{});
                same(savedFall(store),0);if(random.floats!=expectedDraws)throw new AssertionError("duplicate landing after reopen");
            }
            if(!owner.fireworkEvents().isEmpty())throw new AssertionError("ordinary loaded rocket burst unexpectedly");
            for(int i=0;i<expectedDraws;i++)oracle.nextFloat();
            if(random.nextLong()!=oracle.nextLong())throw new AssertionError("level RNG differs");
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
    public static void main(String[] args)throws Exception{
        for(int moisture=0;moisture<=7;moisture++){
            run("farmland",moisture,65.5875,-.5,moisture==0?new DoubleTag(3.125):new FloatTag(3.125F),3.125,true,1,false);
            run("farmland",moisture,64.9375,-.5,new DoubleTag(.125),.125,false,1,false);
        }
        run("farmland",7,64.9375,-.5,null,0,false,0,false);
        run("farmland",0,65.5875,-.5,null,0,true,1,false);
        run("stone",0,65.65,-.5,new DoubleTag(4),4,true,0,false);
        run("air",0,65.65,-.5,new LongTag(4),4,false,0,false);
        run("air",0,65.65,.2,new DoubleTag(4),4,false,0,false);
        run("water",0,65.1,-.5,new DoubleTag(4),4,false,0,true);
        System.out.println("22 free-rocket CAL-3046 cases: airborne, rising, water, grounded stone/farmland, NBT, exact level RNG and no trample/duplicate after reopen");
    }
}
