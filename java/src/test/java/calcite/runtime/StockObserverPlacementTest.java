package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.game.FlowingFluid.Direction;
import calcite.game.MovementShapeCatalog;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.random.RandomGenerator;

/** Actual powered observer first placement and native output-side notification. */
public final class StockObserverPlacementTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final Direction[] FACES={Direction.DOWN,Direction.UP,Direction.NORTH,Direction.SOUTH,Direction.WEST,Direction.EAST};
    private static final int COUNT=FACES.length;
    private static final int KIND=R.blockStates().decode(new StringTag("minecraft:observer"));
    private static final int LAMP=R.blockStates().decode(new StringTag("minecraft:redstone_lamp"));
    private static final int STONE=R.blockStates().decode(new StringTag("minecraft:stone"));
    private static final BlockPos PENDING=new BlockPos(3,6,13),SAME=new BlockPos(8,6,13);
    private static final Map<BlockPos,Integer> INITIAL=new LinkedHashMap<>();
    static {
        for(int i=0;i<COUNT;i++){
            INITIAL.put(pos(i),(i&1)==0?0:STONE);INITIAL.put(output(i),lamp(true));INITIAL.put(input(i),lamp(true));
        }
        INITIAL.put(SAME,observer(Direction.NORTH,false));
    }
    private static BlockPos pos(int i){return new BlockPos(3+(i%3)*5,6,3+(i/3)*6);}
    private static BlockPos output(int i){return FACES[i].opposite().move(pos(i));}
    private static BlockPos input(int i){return FACES[i].move(pos(i));}
    private static int observer(Direction d,boolean powered){return R.blockStates().decode(new CompoundTag(Map.of(
            "id",new StringTag("minecraft:observer"),"properties",new CompoundTag(Map.of(
                    "facing",new StringTag(d.name().toLowerCase(Locale.ROOT)),"powered",new StringTag(Boolean.toString(powered)))))));}
    private static int lamp(boolean lit){return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:redstone_lamp"),
            "properties",new CompoundTag(Map.of("lit",new StringTag(Boolean.toString(lit)))))));}
    private static int block(ChunkNbtDocument doc,BlockPos p)throws IOException{
        return SavedChunkFeed.decodeStock(doc,BOUNDS).world().block(p.x()&15,p.y(),p.z()&15);
    }
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private record Edit(BlockPos pos,int state,int flags){}
    public static void main(String[] args)throws Exception{
        var dir=Files.createTempDirectory("stock-observer-placement");var disk=new Columns(dir);var age=new AtomicLong();
        var edits=new ArrayList<Edit>();var expected=new ArrayList<Edit>();var ticks=new ArrayList<BlockPos>();
        try{
            for(int pass=0;pass<2;pass++){
                var bref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];
                try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                            new TicketedStockSimulation.Hooks(){
                                public void block(calcite.game.ScheduledBlockTicks.Owned t){
                                    check(t.tick().kind()==LAMP,"only scheduled output lamps should run: "+t);ticks.add(t.tick().position());
                                    bref[0].tick(t.tick().kind(),t.tick().position());
                                }
                                public void fluid(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError("fluid");}
                                public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long t)throws IOException{wref[0].saveTicks(p,q,t,TICKS);}
                            },age::get)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new Ticket(Type.FORCED,31))));
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var world=new LivePlayWorld(level,false,e->{
                        if(e.block()==null)return;
                        var q=calcite.world.BlockPos.unpack(e.block().packedPosition());var at=new BlockPos(q.x(),q.y(),q.z());
                        edits.add(new Edit(at,e.block().stateId(),wref[0].updateFlags()));
                        try{check(block(disk.read(CENTER).orElseThrow(),at)==e.block().stateId(),"durable block receipt "+at);}
                        catch(IOException failure){throw new UncheckedIOException(failure);}
                        bref[0].changed(e,wref[0].updateFlags());
                    });wref[0]=world;world.bind(sim);
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("drops");}
                        public void event(BlockPos p,int id,int data){throw new AssertionError("level events");}
                        public void sound(BlockPos p,String id){throw new AssertionError("sound");}
                        public void blockChanged(BlockPos p){throw new AssertionError("fluid change");}
                        public void stockSound(BlockPos p,String id,float volume,float pitch){throw new AssertionError("stock sound");}
                    },new RandomGenerator(){public long nextLong(){throw new AssertionError("level RNG without redstone experiments");}},1,2,false,false,false);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);
                    bref[0]=blocks;sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    if(pass==1){
                        for(int i=0;i<COUNT;i++){
                            check(world.state(pos(i)).orElseThrow()==observer(FACES[i],false),"cold observer facing/reset");
                            check(world.state(output(i)).orElseThrow()==lamp(false)&&world.state(input(i)).orElseThrow()==lamp(true),"cold output-only lamp");
                            check(!world.hasBlockTick(KIND,pos(i))&&!world.hasBlockTick(LAMP,output(i))&&!world.hasBlockTick(LAMP,input(i)),"no stale queue");
                        }
                        check(world.state(PENDING).orElseThrow()==observer(Direction.SOUTH,true)&&world.hasBlockTick(KIND,PENDING),"pending retained on cold reopen");
                        check(world.state(SAME).orElseThrow()==observer(Direction.EAST,true)&&!world.hasBlockTick(KIND,SAME),"same-kind retained on cold reopen");
                        continue;
                    }
                    for(int i=0;i<COUNT;i++){
                        int off=observer(FACES[i],false),on=observer(FACES[i],true);
                        expected.add(new Edit(pos(i),off,18));
                        if(i==0){
                            disk.refuse=true;
                            try{world.replace(pos(i),on,3);throw new AssertionError("expected observer reset storage failure");}
                            catch(IOException failure){check(failure.getMessage().contains("expected observer reset refusal"),"specific failure");}
                            check(!disk.refuse&&edits.isEmpty()&&!world.hasBlockTick(LAMP,output(i)),"failed placement has no publication/front notice");
                            check(block(disk.read(CENTER).orElseThrow(),pos(i))==0,"physical original before retry");
                            world.flush();world.flush();
                        }else{
                            var edit=world.replace(pos(i),on,3).orElseThrow();check(edit.block().stateId()==off,"actual returned final edit");
                        }
                        check(edits.equals(expected)&&world.state(pos(i)).orElseThrow()==off,"one final flags18 observer, no superseded power");
                        check(world.hasBlockTick(LAMP,output(i)),"native output side received update "+i);
                        check(!world.hasBlockTick(LAMP,input(i))&&!world.hasBlockTick(KIND,pos(i)),"native input side / observer not spuriously notified "+i);
                    }
                    world.scheduleBlock(KIND,PENDING,20,0);
                    check(world.replace(PENDING,observer(Direction.SOUTH,true),3).isPresent(),"pending release new placement");
                    expected.add(new Edit(PENDING,observer(Direction.SOUTH,true),3));
                    check(world.state(PENDING).orElseThrow()==observer(Direction.SOUTH,true)&&world.hasBlockTick(KIND,PENDING),"native pending guard");
                    check(world.replace(SAME,observer(Direction.EAST,true),3).isPresent(),"same-kind powered state placement");
                    expected.add(new Edit(SAME,observer(Direction.EAST,true),3));
                    check(world.state(SAME).orElseThrow()==observer(Direction.EAST,true)&&!world.hasBlockTick(KIND,SAME),"native same-kind guard");
                    check(edits.equals(expected),"no premature lamp publication");
                    age.set(3);sim.tickAt(true,age.get(),0);check(ticks.isEmpty(),"no early output lamp");
                    age.set(4);sim.tickAt(true,age.get(),0);
                    for(int i=0;i<COUNT;i++){
                        check(world.state(output(i)).orElseThrow()==lamp(false)&&world.state(input(i)).orElseThrow()==lamp(true),"actual output-only lamp release "+i);
                        expected.add(new Edit(output(i),lamp(false),2));
                    }
                    check(ticks.equals(java.util.stream.IntStream.range(0,COUNT).mapToObj(StockObserverPlacementTest::output).toList()),"actual lamp tick order "+ticks);
                    check(edits.equals(expected),"exact physical observer plus lamp flags/order "+edits);
                }
                var saved=TICKS.read(CENTER,disk.read(CENTER).orElseThrow().tag());
                check(saved.blocks().equals(List.of(new calcite.game.ScheduledBlockTicks.Saved(KIND,PENDING,16,0)))&&saved.fluids().isEmpty(),"actual queued pending control "+saved);
            }
            check(edits.size()==14,"6 resets, 2 controls, 6 output lamps");
        }finally{try(var fs=Files.walk(dir)){for(var f:fs.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
        System.out.println("6 observer facings: 6 final flags18 powered-placement resets, 2 pending/same-kind control states, 6 actual output-only lamp timers/flags2 releases, failed-write retry and cold Anvil reopen");
    }
    private static final class Columns implements TicketedStockChunks.Storage {
        private final Path dir;
        boolean refuse;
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
                doc=doc.withTag(new CompoundTag(f));write(doc);
            }
            var decoded=SavedChunkFeed.decodeStock(doc,BOUNDS);
            return Optional.of(new FreshStockLighting.Full(decoded.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean ok)throws IOException{
            check(ok.get()&&Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()),"physical owner compare and save");
            if(refuse&&p.equals(CENTER)&&block(after,pos(0))==observer(FACES[0],false)&&block(before,pos(0))==0){
                refuse=false;throw new IOException("expected observer reset refusal");
            }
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
