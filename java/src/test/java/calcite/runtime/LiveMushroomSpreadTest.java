package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.game.MovementShapeCatalog;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.random.RandomGenerator;

public final class LiveMushroomSpreadTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,1,false);
    private static final SavedChunkTicks.Queues EMPTY=new SavedChunkTicks.Queues(List.of(),List.of());
    private static final int STONE=state("stone"),AIR=state("air"),GLOW=state("glowstone"),
            DIRT=state("dirt"),PODZOL=state("podzol"),BROWN=state("brown_mushroom"),RED=state("red_mushroom"),
            FENCE=state("oak_fence");
    private record Draw(int bound,int value){}
    private static final class Draws implements RandomGenerator {
        final ArrayDeque<Draw> draws;
        Draws(List<Draw> rows){draws=new ArrayDeque<>(rows);}
        public long nextLong(){throw new AssertionError("unexpected random draw");}
        public int nextInt(int bound){
            var draw=draws.removeFirst();
            check(draw.bound==bound,"native RNG bound "+bound+" != "+draw.bound);
            return draw.value;
        }
        void done(){check(draws.isEmpty(),"unconsumed native draw");}
    }
    private static int state(String name){return R.blockStates().decode(new StringTag("minecraft:"+name));}
    private static void check(boolean ok,String what){if(!ok)throw new AssertionError(what);}
    private static void put(LivePlayWorld world,BlockPos p,int s)throws Exception{
        if(world.state(p).orElseThrow()!=s)check(world.replace(p,s,2).isPresent(),"edit "+p);
    }
    private static void expected(LivePlayWorld world,BlockPos p,int s){check(world.state(p).orElseThrow()==s,"state at "+p);}
    private static void tick(LiveRandomBlockTicks live,BlockPos p,List<Draw> ints){
        var random=new Draws(ints);live.tick(p,random);random.done();
    }
    private static List<Draw> draws(int... values){
        check(values.length==20,"five native attempts");
        var out=new ArrayList<Draw>();out.add(new Draw(25,0));
        for(int i=0;i<values.length;i++)out.add(new Draw(i%4==0||i%4==3?3:2,values[i]));
        return out;
    }
    private static void mushroom(LivePlayWorld world,BlockPos p,int species)throws Exception{
        put(world,p.offset(0,-1,0),DIRT);put(world,p,species);
    }
    private static void compare(Columns disk,LivePlayWorld world,BlockPos pos)throws IOException{
        var doc=disk.read(new ChunkPos(pos.x()>>4,pos.z()>>4)).orElseThrow();
        var palette=doc.section(pos.y()>>4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow();
        check(palette.get(pos.x()&15,pos.y()&15,pos.z()&15)==world.state(pos).orElseThrow(),"physical save "+pos);
    }
    public static void main(String[] args)throws Exception{
        var dir=Files.createTempDirectory("live-mushroom-spread");
        var sink=new Columns(dir);var edits=new ArrayList<BlockPos>();var flags=new ArrayList<Integer>();
        var blocksRef=new LiveBlockUpdates[1];var worldRef=new LivePlayWorld[1];
        try(var level=new TicketedStockLevel(2,1,sink,p->{throw new AssertionError("no generation");},new Immediate(),false,TICKS,()->0L,BOUNDS);
            var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
            new TicketedStockSimulation.Hooks(){
                public void block(calcite.game.ScheduledBlockTicks.Owned t){}
                public void fluid(calcite.game.ScheduledBlockTicks.Owned t){}
                public void save(BlockPos.ChunkPos at,SavedChunkTicks.Queues q,long time){}
            })){
            var tickets=new ArrayList<TicketSavedData.Restored>();
            for(int z=-1;z<=1;z++)for(int x=-1;x<=1;x++)
                tickets.add(new TicketSavedData.Restored(new ChunkPos(x,z),new Ticket(Type.PREGEN,33)));
            level.restoreTickets(tickets);
            for(var t:tickets){check(level.startWork(t.position(),true),"start "+t.position());level.startWork(t.position(),false);}
            level.promoteWaitingBodies();level.settleBetweenTicks();
            var world=new LivePlayWorld(level,false,e->{
                check(worldRef[0].updateFlags()==2,"native mushroom flags");
                var p=calcite.world.BlockPos.unpack(e.block().packedPosition());
                edits.add(new BlockPos(p.x(),p.y(),p.z()));flags.add(worldRef[0].updateFlags());
                blocksRef[0].changed(e,worldRef[0].updateFlags());
            });worldRef[0]=world;world.bind(sim);
            var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),
                    StockFluidFacts.open(Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_FEATURE_FACTS")))),new LiveFluidWorld.Effects(){
                public void destroyWithDrops(BlockPos p,int limit){throw new AssertionError("unexpected drop");}
                public void event(BlockPos p,int id,int data){throw new AssertionError("unexpected event");}
                public void sound(BlockPos p,String id){throw new AssertionError("unexpected sound");}
                public void blockChanged(BlockPos p){}
            },new Random(42),1,2,false,false,false);
            var blocks=new LiveBlockUpdates(world,R::blockTypeId,fluids,512);blocksRef[0]=blocks;
            var random=new LiveRandomBlockTicks(level,world,fluids,false);
            var cross=new BlockPos(13,4,-8);
            mushroom(world,cross,BROWN);
            var first=cross.offset(1,0,0);var blocked=cross.offset(2,0,0);
            var third=cross.offset(2,0,1);var fourth=cross.offset(3,0,1);
            var last=cross.offset(4,1,1);
            put(world,first.offset(0,-1,0),DIRT);put(world,blocked,STONE);
            put(world,third.offset(0,-1,0),DIRT);put(world,fourth.offset(0,-1,0),DIRT);
            put(world,last.offset(0,-1,0),FENCE);
            check(!fluids.fullFace(FENCE,calcite.game.FlowingFluid.Direction.UP),"fixture is not full-face support");
            edits.clear();flags.clear();
            // The blocked second candidate doesn't advance the base. The last
            // candidate steps vertically as +1 from the difference of two binary draws.
            tick(random,cross,draws(2,0,0,1, 2,0,0,1, 2,0,0,2, 2,0,0,1, 2,1,0,1));
            expected(world,first,AIR);expected(world,third,AIR);expected(world,fourth,AIR);
            expected(world,last,BROWN);check(edits.equals(List.of(last))&&flags.equals(List.of(2)),"only final candidate writes "+edits);
            compare(sink,world,last);
            var bright=new BlockPos(2,4,2);var target=bright.offset(1,0,0);
            mushroom(world,bright,RED);put(world,target.offset(0,-1,0),DIRT);
            put(world,target.offset(0,0,1),GLOW);
            check(level.light(target,false)>=13,"bright candidate fixture");
            edits.clear();flags.clear();
            tick(random,bright,draws(2,0,0,1, 2,0,0,1, 2,0,0,1, 2,0,0,1, 2,0,0,1));
            expected(world,target,AIR);check(edits.isEmpty(),"brightness rejects normal support");
            put(world,target.offset(0,-1,0),PODZOL);edits.clear();flags.clear();
            tick(random,bright,draws(2,0,0,1, 1,0,0,1, 1,0,0,1, 1,0,0,1, 1,0,0,1));
            expected(world,target,RED);check(edits.equals(List.of(target)),"stock light override admits bright support");
            compare(sink,world,target);
            var species=new BlockPos(12,4,12);
            mushroom(world,species,BROWN);
            for(int i=-2;i<=2;i++)mushroom(world,species.offset(i,0,-1),RED);
            var spread=species.offset(1,0,0);put(world,spread.offset(0,-1,0),DIRT);edits.clear();flags.clear();
            tick(random,species,draws(2,0,0,1, 1,0,0,1, 1,0,0,1, 1,0,0,1, 1,0,0,1));
            expected(world,spread,BROWN);compare(sink,world,spread);
            check(edits.equals(List.of(spread)),"opposite species excluded from density");
            for(int i=-2;i<=0;i++)mushroom(world,species.offset(i,0,1),BROWN);
            edits.clear();flags.clear();
            tick(random,species,List.of(new Draw(25,0)));
            check(edits.isEmpty(),"five of same species stop before candidate draws");
            tick(random,species,List.of(new Draw(25,1)));
            check(edits.isEmpty(),"missed draw");
            var unavailable=new BlockPos(31,4,12);mushroom(world,unavailable,RED);edits.clear();flags.clear();
            tick(random,unavailable,List.of(new Draw(25,0)));
            check(edits.isEmpty(),"unloaded density input not treated as air");
        } finally {
            try(var paths=Files.walk(dir)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}
        }
        System.out.println("live mushroom: five ordered candidate draws and failed-step retention, cross-column final only, center-only fence, raw light/override, same-species cap and unavailable no-op; physical Anvil edits");
    }
    private static final class Columns implements TicketedStockChunks.Storage {
        private final Path dir;
        Columns(Path dir){this.dir=dir;}
        Optional<ChunkNbtDocument> read(ChunkPos p)throws IOException{
            try(var f=AnvilRegionFile.openReadOnly(dir,p.regionX(),p.regionZ())){return ChunkNbtDocument.readFrom(f,p);}
            catch(NoSuchFileException missing){return Optional.empty();}
        }
        void write(ChunkNbtDocument doc)throws IOException{
            var p=doc.position();
            try(var f=AnvilRegionFile.open(dir,p.regionX(),p.regionZ(),true)){doc.writeTo(f,AnvilCompression.DEFLATE,1);}
        }
        public Optional<FreshStockLighting.Full> load(ChunkPos p)throws IOException{
            var doc=read(p).orElse(null);
            if(doc==null){
                doc=ChunkNbtDocument.createFull(p,0).withSection(ChunkSectionNbt.create(0)
                        .withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),
                            new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0)));
                var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));
                doc=doc.withTag(new CompoundTag(f));write(doc);
            }
            var decoded=SavedChunkFeed.decodeStock(doc,BOUNDS);
            return Optional.of(new FreshStockLighting.Full(decoded.packet(),EMPTY,doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean ok)throws IOException{
            check(ok.get()&&Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()),"physical owner compare-and-save");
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
