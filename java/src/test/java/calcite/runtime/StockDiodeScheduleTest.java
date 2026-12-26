package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.game.MovementShapeCatalog;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.random.RandomGenerator;

/** Native stock diode scheduling, side-shape lock and powered publication. */
public final class StockDiodeScheduleTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final String DIM="minecraft:overworld";

    private static final BlockPos R0=new BlockPos(3,6,3),R1=new BlockPos(9,6,3),R2=new BlockPos(3,6,9),
            C0=new BlockPos(9,6,9),C1=new BlockPos(13,6,9),L=new BlockPos(3,6,13),RW=new BlockPos(13,6,3),
            D1=R1.offset(-1,0,0),DC0=C0.offset(-1,0,0),DC1=C1.offset(-1,0,0),SIDE=L.offset(0,0,-1),
            WIRE=RW.offset(1,0,0),WIRE_TRIGGER=RW.offset(0,0,-1);
    private static int state(String id,String... kv){
        var props=new HashMap<String,Tag>();for(int i=0;i<kv.length;i+=2)props.put(kv[i],new StringTag(kv[i+1]));
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+id),"properties",new CompoundTag(props))));
    }
    private static int repeater(String facing,boolean locked,boolean powered){
        return state("repeater","facing",facing,"delay","1","locked",""+locked,"powered",""+powered);
    }
    private static int r(boolean powered){return repeater("east",false,powered);}
    private static int comparator(boolean powered){
        return state("comparator","facing","east","mode","compare","powered",""+powered);
    }
    private static final int REPEATER_KIND=state("repeater"),COMP_KIND=state("comparator"),STONE=state("stone"),POWER=state("redstone_block");
    private static final Map<BlockPos,Integer> INITIAL=geometry();
    private static Map<BlockPos,Integer> geometry(){
        var map=new LinkedHashMap<BlockPos,Integer>();
        for(var at:List.of(R0,R1,R2,L,RW,D1,DC0)){
            map.put(at,r(at.equals(R2)));map.put(at.offset(0,-1,0),STONE);
        }
        map.put(DC1,repeater("west",false,false));map.put(DC1.offset(0,-1,0),STONE);
        map.put(SIDE,repeater("north",false,false));map.put(SIDE.offset(0,-1,0),STONE);
        for(var at:List.of(C0,C1)){map.put(at,comparator(false));map.put(at.offset(0,-1,0),STONE);}
        map.put(source(R2),POWER);
        map.put(WIRE,state("redstone_wire","power","7","north","none","east","none","south","none","west","none"));
        map.put(WIRE.offset(0,-1,0),STONE);
        return Map.copyOf(map);
    }
    private static BlockPos source(BlockPos pos){return pos.offset(1,0,0);}
    private static CompoundTag row(BlockPos p,int output){
        return new CompoundTag(Map.of("id",new StringTag("minecraft:comparator"),"x",new IntTag(p.x()),
                "y",new IntTag(p.y()),"z",new IntTag(p.z()),"OutputSignal",new IntTag(output)));
    }
    private static calcite.game.ScheduledBlockTicks.Saved saved(int kind,BlockPos pos,int delay,int priority){
        return new calcite.game.ScheduledBlockTicks.Saved(kind,pos,delay,priority);
    }
    private record Edit(BlockPos pos,int flags,int state){}
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static void expect(LivePlayWorld w,BlockPos p,int s){
        check(w.state(p).orElseThrow()==s,"actual state "+p+": "+R.commandText(w.state(p).orElseThrow())+" expected "+R.commandText(s));
    }
    private static int output(LivePlayWorld w,BlockPos p){return ((IntTag)w.blockEntity(p).orElseThrow().children().get("OutputSignal")).value();}
    public static void main(String[] args)throws Exception{
        var asset=System.getenv("CALCITE_TEST_FEATURE_FACTS");
        if(asset==null)throw new IllegalArgumentException("pinned stock feature facts required");
        var facts=StockFluidFacts.open(Path.of(asset));
        var dir=Files.createTempDirectory("stock-diode-schedule");var disk=new Columns(dir);var age=new AtomicLong();
        var edits=new ArrayList<Edit>();var runs=new ArrayList<BlockPos>();
        var observed=Set.of(R0,R1,R2,C0,C1,L,RW,D1,DC0,DC1);
        try{
            for(int pass=0;pass<2;pass++){
                var bref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];var sref=new TicketedStockSimulation[1];
                try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                            new TicketedStockSimulation.Hooks(){
                                public void block(calcite.game.ScheduledBlockTicks.Owned t){
                                    var at=t.tick().position();
                                    if(observed.contains(at)){
                                        runs.add(at);
                                        if(at.equals(R1))check(sref[0].willBlockTickThisTick(REPEATER_KIND,D1),"downstream due in same collected batch");
                                    }
                                    bref[0].tick(t.tick().kind(),at);
                                }
                                public void fluid(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError("fluid");}
                                public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long t)throws IOException{wref[0].saveTicks(p,q,t,TICKS);}
                            },age::get)){
                    sref[0]=sim;
                    level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new Ticket(Type.FORCED,31))));
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var world=new LivePlayWorld(level,false,e->{
                        if(e.block()==null)return;
                        var q=calcite.world.BlockPos.unpack(e.block().packedPosition());var pos=new BlockPos(q.x(),q.y(),q.z());
                        if(observed.contains(pos))edits.add(new Edit(pos,wref[0].updateFlags(),e.block().stateId()));
                        bref[0].changed(e,wref[0].updateFlags());
                    });wref[0]=world;world.bind(sim);
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),facts,new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}
                        public void event(BlockPos p,int id,int data){throw new AssertionError();}
                        public void sound(BlockPos p,String id){throw new AssertionError();}
                        public void blockChanged(BlockPos p){throw new AssertionError();}
                    },new RandomGenerator(){public long nextLong(){throw new AssertionError("no level draw");}},1,2,false,false,false);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);bref[0]=blocks;
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    if(pass==0){
                        // Ordinary actual source changes; after the short pulse R0
                        // remains queued and must emit its native minimum pulse.
                        check(world.replace(source(R0),POWER,3).isPresent(),"R0 rise");
                        check(world.replace(source(R0),0,3).isPresent(),"R0 short source removed");
                        check(world.replace(source(R1),POWER,3).isPresent(),"prioritized repeater rise");
                        check(world.replace(source(R2),0,3).isPresent(),"powered repeater fall");
                        check(world.replace(source(C0),POWER,3).isPresent(),"prioritized comparator rise");
                        check(world.replace(source(C1),POWER,3).isPresent(),"normal comparator rise");
                        // Side shape, even with flags 2, updates the visible lock.
                        check(world.replace(SIDE,repeater("north",false,true),2).isPresent(),"locking side");
                        expect(world,L,repeater("east",true,false));
                        check(world.replace(source(L),POWER,3).isPresent(),"locked input rise");
                        check(!world.hasBlockTick(REPEATER_KIND,L),"locked diode never queued");
                        check(world.replace(SIDE,repeater("north",false,false),2).isPresent(),"unlocking side");
                        expect(world,L,r(false));
                        check(world.replace(source(L),0,3).isPresent(),"clear rear");
                        check(world.replace(source(L),POWER,3).isPresent(),"unlocked input rise");
                        check(world.replace(WIRE_TRIGGER,STONE,3).isPresent(),"ordinary neighboring check for physical rear wire");
                        check(world.hasBlockTick(REPEATER_KIND,RW),"actual rear wire power queried");
                        check(edits.equals(List.of(new Edit(L,2,repeater("east",true,false)),new Edit(L,2,r(false)))),"side lock shape publishes only state facts");
                    }else{
                        expect(world,R0,r(false));expect(world,R1,r(false));expect(world,R2,r(true));expect(world,L,r(false));
                        age.set(1);sim.tickAt(true,age.get(),0);check(runs.isEmpty(),"no early diode turns");
                        age.set(2);sim.tickAt(true,age.get(),0);
                        check(runs.equals(List.of(R1,R2,D1,R0,C0,L,RW,C1)),"native physical priority/order "+runs);
                        check(!world.hasBlockTick(REPEATER_KIND,D1),"already collected downstream check was not duplicated");
                        expect(world,R1,r(true));expect(world,R2,r(false));expect(world,D1,r(true));expect(world,R0,r(true));
                        expect(world,C0,comparator(true));expect(world,C1,comparator(true));
                        check(output(world,C0)==15&&output(world,C1)==15,"physical comparator output");
                        expect(world,L,r(true));expect(world,RW,r(true));
                        check(world.hasBlockTick(REPEATER_KIND,R0)&&world.hasBlockTick(REPEATER_KIND,DC0),"minimum pulse and actual following diode");
                        age.set(3);sim.tickAt(true,age.get(),0);expect(world,R0,r(true));
                        age.set(4);sim.tickAt(true,age.get(),0);expect(world,R0,r(false));expect(world,DC0,r(true));expect(world,DC1,repeater("west",false,false));
                        check(runs.equals(List.of(R1,R2,D1,R0,C0,L,RW,C1,R0,DC0)),"short pulse and following ordered turns "+runs);
                    }
                }
                var doc=disk.read(CENTER).orElseThrow();
                var queue=TICKS.read(CENTER,doc.tag());
                if(pass==0)check(queue.blocks().equals(List.of(saved(REPEATER_KIND,D1,2,-1),
                        saved(REPEATER_KIND,R0,2,-1),saved(REPEATER_KIND,R1,2,-3),saved(REPEATER_KIND,R2,2,-2),
                        saved(COMP_KIND,C0,2,-1),saved(COMP_KIND,C1,2,0),saved(REPEATER_KIND,L,2,-1),
                        saved(REPEATER_KIND,RW,2,-1))),"actual native saved priorities "+queue.blocks());
                else check(queue.blocks().isEmpty()&&doc.tag().children().get("block_entities").equals(new ListTag(10,List.of(row(C0,15),row(C1,15)))),"physical outputs and drained queues");
                check(queue.fluids().isEmpty(),"no fluids");
            }
            check(edits.equals(List.of(new Edit(L,2,repeater("east",true,false)),new Edit(L,2,r(false)),
                    new Edit(R1,2,r(true)),new Edit(R2,2,r(false)),new Edit(D1,2,r(true)),new Edit(R0,2,r(true)),
                    new Edit(C0,2,comparator(true)),new Edit(L,2,r(true)),new Edit(RW,2,r(true)),
                    new Edit(C1,2,comparator(true)),new Edit(R0,2,r(false)),new Edit(DC0,2,r(true)))),"exact native flags2 directed state order "+edits);
        }finally{try(var fs=Files.walk(dir)){for(var f:fs.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
        System.out.println("stock diodes: 8 physical priority rows (-3/-2/-1/0), exact 10 scheduled run order, 12 flags2 lock/power publications, same-batch downstream no duplicate, rear wire and minimum pulse, Anvil reopen");
    }
    private static final class Columns implements TicketedStockChunks.Storage {
        private final Path dir;
        Columns(Path dir){this.dir=dir;}
        Optional<ChunkNbtDocument> read(ChunkPos p)throws IOException{
            try(var f=AnvilRegionFile.openReadOnly(dir,p.regionX(),p.regionZ())){return ChunkNbtDocument.readFrom(f,p);}
            catch(NoSuchFileException missing){return Optional.empty();}
        }
        void write(ChunkNbtDocument doc)throws IOException{
            var p=doc.position();try(var f=AnvilRegionFile.open(dir,p.regionX(),p.regionZ(),true)){doc.writeTo(f,AnvilCompression.DEFLATE,1);}
        }
        public Optional<FreshStockLighting.Full> load(ChunkPos p)throws IOException{
            var doc=read(p).orElse(null);
            if(doc==null){
                doc=ChunkNbtDocument.createFull(p,0);
                for(int y=0;y<2;y++){
                    var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
                    if(p.equals(CENTER)&&y==0)INITIAL.forEach((at,s)->palette.set(at.x(),at.y(),at.z(),s));
                    doc=doc.withSection(ChunkSectionNbt.create(y).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette));
                }
                var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));
                if(p.equals(CENTER)){
                    f.put("block_entities",new ListTag(10,List.of(row(C0,0),row(C1,0))));
                    // A genuine already-collected downstream repeater check.
                    f.putAll(TICKS.pack(0,new SavedChunkTicks.Queues(List.of(saved(REPEATER_KIND,D1,2,-1)),List.of())).children());
                }
                doc=doc.withTag(new CompoundTag(f));write(doc);
            }
            var decoded=SavedChunkFeed.decodeStock(doc,BOUNDS);
            return Optional.of(new FreshStockLighting.Full(decoded.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean ok)throws IOException{
            check(ok.get()&&Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()),"physical owner compare and save");
            write(after);
        }
        public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated g,AtomicBoolean ok){throw new AssertionError("unexpected generation");}
    }
    private static final class Immediate extends AbstractExecutorService{
        public void execute(Runnable job){job.run();}
        public void shutdown(){}
        public List<Runnable> shutdownNow(){return List.of();}
        public boolean isShutdown(){return false;}
        public boolean isTerminated(){return false;}
        public boolean awaitTermination(long t,TimeUnit u){return true;}
    }
}
