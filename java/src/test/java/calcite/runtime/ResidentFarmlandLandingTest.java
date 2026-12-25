package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.*;

/** CAL-3046 living fallOn on real stock farmland, with native volume and level draw. */
public final class ResidentFarmlandLandingTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final BlockPos AT=new BlockPos(8,64,8);
    private static final double TOP=64.9375;
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final long SEED=3046;
    private static void eq(Object got,Object wanted){if(!Objects.equals(got,wanted))throw new AssertionError(got+" != "+wanted);}
    private static ListTag vec(double x,double y,double z){return new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)));}
    private static int state(String name,int moisture){return name.equals("farmland")?REG.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:farmland"),"properties",new CompoundTag(Map.of("moisture",new StringTag(""+moisture)))))):REG.blockStates().decode(new StringTag("minecraft:"+name));}
    private static TicketedStockLevel level(int floor,boolean wet){
        return TicketedStockReadinessTest.level(new TicketedStockChunks.Storage(){
            final Map<ChunkPos,ChunkNbtDocument> docs=new HashMap<>();
            public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean permit){if(!permit.get()||!docs.replace(p,before,after))throw new AssertionError("unsaved terrain");}
            public Optional<FreshStockLighting.Full> load(ChunkPos pos)throws java.io.IOException{
                var initial=ChunkNbtDocument.createFull(pos,-4);var fields=new LinkedHashMap<>(initial.tag().children());fields.put("isLightOn",new ByteTag((byte)1));
                var doc=initial.withTag(new CompoundTag(fields));
                if(pos.equals(COL)){
                    var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
                    palette.set(8,0,8,floor);if(wet)palette.set(8,1,8,state("water",0));
                    doc=doc.withSection(ChunkSectionNbt.create(4).withPalette(palette.kind(),REG.blockStates(),palette));
                }
                var prior=docs.putIfAbsent(pos,doc);if(prior!=null)doc=prior;
                var stock=SavedChunkFeed.decodeStock(doc,new SavedChunkFeed.Dimension(-64,24,true));
                return Optional.of(new FreshStockLighting.Full(stock.packet(),new SavedChunkTicks.Queues(List.of(),List.of()),doc));
            }
            public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos pos,FreshStockLighting.Generated data,AtomicBoolean permit){throw new AssertionError("unexpected generation");}
        });
    }
    private static final class Draws extends Random{
        int floats;Draws(long seed){super(seed);}
        @Override public float nextFloat(){floats++;return super.nextFloat();}
    }
    private static CompoundTag mob(String type,boolean baby,double fall,double at){
        var m=new LinkedHashMap<String,Tag>();m.put("id",new StringTag("minecraft:"+type));m.put("UUID",LiveItemEntities.uuidTag(new UUID(0,3046)));
        m.put("Pos",vec(8.5,at,8.5));m.put("Motion",vec(0,-.5,0));m.put("Health",new FloatTag(type.equals("chicken")?4:10));
        m.put("NoGravity",new ByteTag((byte)1));m.put("fall_distance",new DoubleTag(fall));
        if(baby)m.put("Age",new IntTag(-1200));
        return new CompoundTag(m);
    }
    private static CompoundTag item(double at){return new CompoundTag(Map.of("id",new StringTag("minecraft:item"),"UUID",LiveItemEntities.uuidTag(new UUID(0,1)),
            "Pos",vec(8.5,at,8.5),"Motion",vec(0,0,0),"Item",new CompoundTag(Map.of("id",new StringTag("minecraft:stone"),"count",new IntTag(1))),
            "OnGround",new ByteTag((byte)1),"NoGravity",new ByteTag((byte)1)));}
    private static void run(String floor,int moisture,String type,boolean baby,boolean grief,double prior,double above,boolean wet,boolean trampled,int draws,int health)throws Exception{
        run(floor,moisture,type,baby,grief,prior,above,wet,trampled,draws,health,true);
    }
    private static void run(String floor,int moisture,String type,boolean baby,boolean grief,double prior,double above,boolean wet,boolean trampled,int draws,int health,boolean pushReady)throws Exception{
        int old=state(floor,moisture),next=trampled?LiveSoilCover.DIRT:old;double top=floor.equals("stone")?65:TOP;double start=top+above;
        var root=Files.createTempDirectory("resident-farmland-landing");var random=new Draws(SEED);var oracle=new Random(SEED);oracle.nextInt();
        var publications=new ArrayList<LiveChunkEditor.Edit>();var pushed=new AtomicInteger();
        try(var level=level(old,wet);var hold=level.holdSpawn(COL);var simulation=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),new TicketedStockSimulation.Hooks(){
            public void block(ScheduledBlockTicks.Owned tick){throw new AssertionError(tick);}
            public void fluid(ScheduledBlockTicks.Owned tick){throw new AssertionError(tick);}
            public void save(BlockPos.ChunkPos chunk,SavedChunkTicks.Queues queues,long time){throw new AssertionError(chunk);}
        })){
            level.settleBetweenTicks();level.startWork(COL,true);level.startWork(COL,false);simulation.bindRandomTicks(()->0,random);
            var play=new LivePlayWorld(level,true,publications::add);play.bind(simulation);var shapes=MovementShapeCatalog.builtin();
            var fluids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
                public void destroyWithDrops(BlockPos p,int limit){throw new AssertionError();}
                public void event(BlockPos p,int id,int data){throw new AssertionError();}
                public void sound(BlockPos p,String sound){throw new AssertionError();}
                public void blockChanged(BlockPos p){throw new AssertionError();}
            },new Random(1),1,2,false,true,true);
            var physics=new LiveItemPhysics(level,shapes,-64,320,play,grief,true);
            physics.residentFluids(new LiveFluidCurrents(play,fluids));physics.farmlandDraw(()->{throw new AssertionError("nonliving draw");});
            physics.mobFarmlandDraw(simulation::mobFarmlandFall);
            var store=new ItemEntityAnvil(root);store.initializeIfAbsent(COL,List.of(mob(type,baby,prior,start),item(top)),0,()->{});
            var owner=new LiveItemEntities(physics,store,new AtomicInteger()::incrementAndGet,UUID::randomUUID);owner.activate(COL);
            physics.residentSoilPushUp(pos->{eq(pos,AT);if(!pushReady)return false;pushed.incrementAndGet();owner.pushResidentMobsUp(pos);owner.pushUp(pos);return true;});
            owner.tick(List.of(COL),1,2);owner.flush(1,()->{});
            double due=trampled?65:top;
            eq(random.floats,draws);eq(level.block(AT).orElseThrow(),next);eq(pushed.get(),trampled?1:0);
            var view=owner.mobViews().getFirst();eq(view.position().y(),due);eq(view.health(),(float)health);
            var saved=store.read(COL).entities().stream().filter(t->t.children().get("id").equals(new StringTag("minecraft:"+type))).findFirst().orElseThrow();
            eq(saved.children().get("fall_distance"),new DoubleTag(0));eq(saved.children().get("Health"),new FloatTag(health));
            if(trampled){
                eq(owner.views().getFirst().position().y(),65.0);
                eq(publications.stream().filter(e->e.block()!=null&&e.block().stateId()==next).count(),1L);
            }else eq(publications.size(),0);
            owner.unload(COL);owner.activate(COL);owner.tick(List.of(COL),2,2);owner.flush(2,()->{});
            eq(random.floats,draws);eq(level.block(AT).orElseThrow(),next);eq(pushed.get(),trampled?1:0);
            for(int i=0;i<draws;i++)oracle.nextFloat();eq(random.nextLong(),oracle.nextLong());
        }finally{try(var files=Files.walk(root)){for(var path:files.sorted(Comparator.reverseOrder()).toList())Files.delete(path);}}
    }
    public static void main(String[] args)throws Exception{
        for(int moisture=0;moisture<=7;moisture++)run("farmland",moisture,"cow",false,true,4.125,.125,false,true,1,9);
        run("farmland",0,"cow",false,false,4.125,.125,false,false,1,9);
        run("farmland",7,"cow",true,true,4.125,.125,false,false,1,9);
        run("farmland",3,"chicken",false,true,4.125,.125,false,false,1,4);
        run("farmland",3,"cow",false,true,.125,0,false,false,1,10);
        run("farmland",3,"cow",false,true,0,0,false,false,0,10);
        var r=new Random(SEED);r.nextInt();double tie=(double)r.nextFloat()+.5;
        run("farmland",3,"cow",false,true,tie,0,false,false,1,10);
        run("farmland",3,"cow",false,true,Math.nextUp(tie),0,false,true,1,10);
        run("stone",0,"cow",false,true,4.125,.125,false,false,0,9);
        // Water has no positive fall to settle (the bystander may move in the same water).
        run("farmland",7,"cow",false,true,4.125,.125,true,false,0,10);
        // Detached push owner does not silently grow a block through a body; its draw is still consumed.
        run("farmland",7,"cow",false,true,4.125,.125,false,false,1,9,false);
        System.out.println("18 resident CAL-3046 farmland cases: float draw/strict tie, all moisture, size, griefing, fall damage, wet/zero/stone, supported occupants lifted and Anvil reopen");
    }
}
