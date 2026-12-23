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

public final class LiveChorusGrowthTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,1,false);
    private static final SavedChunkTicks.Queues EMPTY=new SavedChunkTicks.Queues(List.of(),List.of());
    private static final int STONE=state("end_stone"),STEM=state("chorus_plant"),AIR=state("air");
    private static final BlockPos VERTICAL=new BlockPos(3,4,3),BRANCH=new BlockPos(8,4,8),
            DEAD=new BlockPos(12,4,12),OLD=new BlockPos(3,4,12),TOP=new BlockPos(12,15,3);
    private record Event(BlockPos pos,int id,int data){}
    private record Draw(int bound,int value){}
    private static final class Draws implements RandomGenerator {
        final ArrayDeque<Draw> draws;
        Draws(Draw... rows){draws=new ArrayDeque<>(List.of(rows));}
        public long nextLong(){throw new AssertionError("unexpected random draw");}
        public int nextInt(int bound){
            var draw=draws.removeFirst();
            check(draw.bound==bound,"native RNG bound "+bound+" != "+draw.bound);
            return draw.value;
        }
        void done(){check(draws.isEmpty(),"unconsumed native draw");}
    }
    private static int state(String name){return R.blockStates().decode(new StringTag("minecraft:"+name));}
    private static int flower(int age){return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:chorus_flower"),
            "properties",new CompoundTag(Map.of("age",new StringTag(""+age))))));}
    private static void check(boolean ok,String what){if(!ok)throw new AssertionError(what);}
    private static void put(LivePlayWorld world,BlockPos p,int s)throws Exception{
        if(world.state(p).orElseThrow()!=s)check(world.replace(p,s,2).isPresent(),"edit "+p);
    }
    private static void expected(LivePlayWorld world,BlockPos p,int s){check(world.state(p).orElseThrow()==s,"state at "+p);}
    private static void tick(LiveRandomBlockTicks live,BlockPos p,Draw... draws){
        var random=new Draws(draws);live.tick(p,random);random.done();
    }
    private static void compare(Columns disk,LivePlayWorld world,BlockPos pos)throws IOException{
        var doc=disk.read(new ChunkPos(pos.x()>>4,pos.z()>>4)).orElseThrow();
        var palette=doc.section(pos.y()>>4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow();
        check(palette.get(pos.x()&15,pos.y()&15,pos.z()&15)==world.state(pos).orElseThrow(),"physical save "+pos);
    }
    public static void main(String[] args)throws Exception{
        var dir=Files.createTempDirectory("live-chorus");
        var sink=new Columns(dir);var events=new ArrayList<Event>();var edits=new ArrayList<BlockPos>();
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
                check(worldRef[0].updateFlags()==2,"native growth flags");
                var p=calcite.world.BlockPos.unpack(e.block().packedPosition());
                edits.add(new BlockPos(p.x(),p.y(),p.z()));
                blocksRef[0].changed(e,worldRef[0].updateFlags());
            });worldRef[0]=world;world.bind(sim);
            var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                public void destroyWithDrops(BlockPos p,int limit){throw new AssertionError("unexpected drop");}
                public void event(BlockPos p,int id,int data){events.add(new Event(p,id,data));}
                public void sound(BlockPos p,String id){throw new AssertionError("unexpected sound");}
                public void blockChanged(BlockPos p){}
            },new Random(42),1,2,false,false,false);
            var blocks=new LiveBlockUpdates(world,R::blockTypeId,fluids,512);blocksRef[0]=blocks;
            var random=new LiveRandomBlockTicks(level,world,fluids,false);
            put(world,VERTICAL.offset(0,-1,0),STONE);put(world,VERTICAL,flower(2));edits.clear();
            tick(random,VERTICAL);
            check(blocks.name(world.state(VERTICAL).orElseThrow()).equals("minecraft:chorus_plant"),"vertical stem");
            check(blocks.prop(world.state(VERTICAL).orElseThrow(),"up").equals("true")
                    &&blocks.prop(world.state(VERTICAL).orElseThrow(),"down").equals("true"),"joined vertical");
            expected(world,VERTICAL.offset(0,1,0),flower(2));
            check(events.equals(List.of(new Event(VERTICAL.offset(0,1,0),1033,0))),"vertical event");
            check(edits.equals(List.of(VERTICAL,VERTICAL.offset(0,1,0),VERTICAL)),"native vertical order, then shape connection "+edits);
            compare(sink,world,VERTICAL);compare(sink,world,VERTICAL.offset(0,1,0));
            put(world,BRANCH.offset(0,-3,0),STONE);put(world,BRANCH.offset(0,-2,0),STEM);
            put(world,BRANCH.offset(0,-1,0),STEM);put(world,BRANCH,flower(1));
            edits.clear();events.clear();
            tick(random,BRANCH,new Draw(5,0),new Draw(4,2),new Draw(4,0),new Draw(4,1),new Draw(4,0));
            var north=BRANCH.offset(0,0,-1);var east=BRANCH.offset(1,0,0);
            expected(world,north,flower(2));expected(world,east,flower(2));
            int stem=world.state(BRANCH).orElseThrow();
            check(blocks.name(stem).equals("minecraft:chorus_plant")&&blocks.prop(stem,"north").equals("true")
                    &&blocks.prop(stem,"east").equals("true")&&blocks.prop(stem,"down").equals("true")
                    &&blocks.prop(stem,"up").equals("false"),"branch joins");
            check(events.equals(List.of(new Event(north,1033,0),new Event(east,1033,0))),"ordered two real branch events");
            check(edits.get(0).equals(north)&&edits.get(1).equals(east)&&edits.get(2).equals(BRANCH),"native sequential branch writes "+edits);
            compare(sink,world,north);compare(sink,world,east);compare(sink,world,BRANCH);
            put(world,DEAD.offset(0,-1,0),STONE);put(world,DEAD,flower(4));
            put(world,DEAD.offset(0,2,0),STONE);edits.clear();events.clear();
            tick(random,DEAD);expected(world,DEAD,flower(5));compare(sink,world,DEAD);
            check(events.equals(List.of(new Event(DEAD,1034,0)))&&edits.equals(List.of(DEAD)),"dead event");
            put(world,OLD,flower(5));put(world,TOP,flower(1));edits.clear();events.clear();
            tick(random,OLD);tick(random,TOP);tick(random,DEAD);
            check(edits.isEmpty()&&events.isEmpty(),"old/top no draws or writes");
            put(world,TOP.offset(0,-1,0),STONE);
            // A flower on end stone with blocked above is unchanged.
            put(world,OLD,flower(0));put(world,OLD.offset(0,1,0),STONE);edits.clear();events.clear();
            tick(random,OLD);
            expected(world,OLD,flower(0));check(edits.isEmpty()&&events.isEmpty(),"blocked above");
            var cross=new BlockPos(15,4,8);var across=cross.offset(1,0,0);
            put(world,cross.offset(0,-1,0),STONE);put(world,cross,flower(0));put(world,cross.offset(0,2,0),STONE);
            edits.clear();events.clear();
            tick(random,cross,new Draw(4,1),new Draw(4,1));expected(world,across,flower(1));
            check(blocks.prop(world.state(cross).orElseThrow(),"east").equals("true")
                    &&events.equals(List.of(new Event(across,1033,0))),"cross-column branch");
            compare(sink,world,cross);compare(sink,world,across);
            var edge=new BlockPos(31,4,8);
            put(world,edge.offset(0,-1,0),STONE);put(world,edge,flower(0));edits.clear();events.clear();
            tick(random,edge);expected(world,edge,flower(0));
            check(edits.isEmpty()&&events.isEmpty(),"unavailable neighbor preflight");
            var noBranch=new BlockPos(12,4,6);
            put(world,noBranch.offset(0,-1,0),STONE);put(world,noBranch,flower(2));
            put(world,noBranch.offset(0,2,0),STONE);put(world,noBranch.offset(0,0,-1),STONE);edits.clear();events.clear();
            tick(random,noBranch,new Draw(4,2),new Draw(4,0),new Draw(4,0));
            expected(world,noBranch,flower(5));
            check(events.equals(List.of(new Event(noBranch,1034,0))),"failed branch leaves dead flower");
            compare(sink,world,noBranch);
        } finally {
            try(var paths=Files.walk(dir)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}
        }
        System.out.println("live chorus: vertical, two sequential branches with a rejected duplicate, cross-column branch, dead/failed branch, age/height/blocked/unavailable no-op; native RNG/events/flags and physical Anvil edits");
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
