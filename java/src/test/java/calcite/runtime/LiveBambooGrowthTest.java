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

public final class LiveBambooGrowthTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final SavedChunkTicks.Queues EMPTY=new SavedChunkTicks.Queues(List.of(),List.of());
    private static final int DIRT=state("dirt"),GLOW=state("glowstone"),SAPLING=state("bamboo_sapling"),
            AIR=state("air"),STEM=state("bamboo");
    private record Draw(int bound,int value){}
    private static final class Draws implements RandomGenerator {
        final ArrayDeque<Draw> draws;
        final ArrayDeque<Float> floats;
        Draws(List<Draw> ints,List<Float> floats){draws=new ArrayDeque<>(ints);this.floats=new ArrayDeque<>(floats);}
        public long nextLong(){throw new AssertionError("unexpected random draw");}
        public int nextInt(int bound){
            var draw=draws.removeFirst();
            check(draw.bound==bound,"native RNG bound "+bound+" != "+draw.bound);
            return draw.value;
        }
        public float nextFloat(){return floats.removeFirst();}
        void done(){check(draws.isEmpty()&&floats.isEmpty(),"unconsumed native draw");}
    }
    private static int state(String name){return R.blockStates().decode(new StringTag("minecraft:"+name));}
    private static int bamboo(int age,String leaves,int stage){return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:bamboo"),
            "properties",new CompoundTag(Map.of("age",new StringTag(""+age),"leaves",new StringTag(leaves),"stage",new StringTag(""+stage))))));}
    private static void check(boolean ok,String what){if(!ok)throw new AssertionError(what);}
    private static void put(LivePlayWorld world,BlockPos p,int s)throws Exception{
        if(world.state(p).orElseThrow()!=s)check(world.replace(p,s,3).isPresent(),"edit "+p);
    }
    private static void expected(LivePlayWorld world,BlockPos p,int s){check(world.state(p).orElseThrow()==s,"state at "+p);}
    private static void tick(LiveRandomBlockTicks live,BlockPos p,List<Draw> ints,Float... floats){
        var random=new Draws(ints,List.of(floats));live.tick(p,random);random.done();
    }
    private static void grow(LiveRandomBlockTicks live,BlockPos p,Float... floats){
        tick(live,p,List.of(new Draw(3,0)),floats);
    }
    private static BlockPos pillar(LivePlayWorld world,int x,int z,int height,int age)throws Exception{
        var root=new BlockPos(x,1,z);
        put(world,root.offset(0,-1,0),DIRT);
        for(int y=0;y<height;y++)put(world,root.offset(0,y,0),bamboo(age,"none",0));
        var top=root.offset(0,height-1,0);
        put(world,top.offset(1,1,0),GLOW);
        return top;
    }
    private static void compare(Columns disk,LivePlayWorld world,BlockPos pos)throws IOException{
        var doc=disk.read(new ChunkPos(pos.x()>>4,pos.z()>>4)).orElseThrow();
        var palette=doc.section(pos.y()>>4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow();
        check(palette.get(pos.x()&15,pos.y()&15,pos.z()&15)==world.state(pos).orElseThrow(),"physical save "+pos);
    }
    public static void main(String[] args)throws Exception{
        var dir=Files.createTempDirectory("live-bamboo");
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
                check(worldRef[0].updateFlags()==2||worldRef[0].updateFlags()==3,"native flags");
                var p=calcite.world.BlockPos.unpack(e.block().packedPosition());
                edits.add(new BlockPos(p.x(),p.y(),p.z()));flags.add(worldRef[0].updateFlags());
                blocksRef[0].changed(e,worldRef[0].updateFlags());
            });worldRef[0]=world;world.bind(sim);
            var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                public void destroyWithDrops(BlockPos p,int limit){throw new AssertionError("unexpected drop");}
                public void event(BlockPos p,int id,int data){throw new AssertionError("unexpected growth event");}
                public void sound(BlockPos p,String id){throw new AssertionError("unexpected sound");}
                public void blockChanged(BlockPos p){}
            },new Random(42),1,2,false,false,false);
            var blocks=new LiveBlockUpdates(world,R::blockTypeId,fluids,512);blocksRef[0]=blocks;
            var random=new LiveRandomBlockTicks(level,world,fluids,false);
            var sapling=new BlockPos(2,1,2);
            put(world,sapling.offset(0,-1,0),DIRT);put(world,sapling,SAPLING);put(world,sapling.offset(1,1,0),GLOW);
            check(level.light(sapling.offset(0,1,0),false)>=9,"sapling fixture brightness");
            edits.clear();flags.clear();grow(random,sapling);
            expected(world,sapling,STEM);expected(world,sapling.offset(0,1,0),bamboo(0,"small",0));
            check(edits.equals(List.of(sapling.offset(0,1,0),sapling))&&flags.equals(List.of(3,2)),"native sapling growth and shape conversion "+edits);
            compare(sink,world,sapling);compare(sink,world,sapling.offset(0,1,0));
            var branch=pillar(world,6,6,3,0);
            put(world,branch.offset(0,-1,0),bamboo(0,"large",0));
            put(world,branch.offset(0,-2,0),bamboo(0,"large",0));
            edits.clear();flags.clear();grow(random,branch);
            expected(world,branch.offset(0,1,0),bamboo(1,"large",0));
            expected(world,branch.offset(0,-1,0),bamboo(1,"small",0));
            expected(world,branch.offset(0,-2,0),bamboo(1,"none",0));
            expected(world,branch,bamboo(1,"none",0));
            check(edits.subList(0,3).equals(List.of(branch.offset(0,-1,0),branch.offset(0,-2,0),branch.offset(0,1,0))),
                    "native lower leaves before new top "+edits);
            check(flags.subList(0,3).equals(List.of(3,3,3))&&flags.subList(3,flags.size()).stream().allMatch(f->f==2),
                    "native growth flags and shape-only flags "+flags);
            for(int y=-2;y<=1;y++)compare(sink,world,branch.offset(0,y,0));
            var eleven=pillar(world,10,2,11,1);
            edits.clear();flags.clear();grow(random,eleven,.2F);
            expected(world,eleven.offset(0,1,0),bamboo(1,"small",1));
            compare(sink,world,eleven.offset(0,1,0));
            edits.clear();flags.clear();tick(random,eleven.offset(0,1,0),List.of());
            check(edits.isEmpty(),"stage one no draw");
            var fifteen=pillar(world,10,10,15,1);
            edits.clear();flags.clear();grow(random,fifteen,.9F);
            expected(world,fifteen.offset(0,1,0),bamboo(1,"small",1));
            compare(sink,world,fifteen.offset(0,1,0));
            // A stage-zero 16th stalk still takes nextInt(3), but no float or edit.
            put(world,fifteen.offset(0,1,0),bamboo(1,"small",0));
            put(world,fifteen.offset(1,2,0),GLOW);
            edits.clear();flags.clear();grow(random,fifteen.offset(0,1,0));
            expected(world,fifteen.offset(0,2,0),AIR);check(edits.isEmpty(),"height cap");
            var dark=new BlockPos(-8,1,-8);
            put(world,dark.offset(0,-1,0),DIRT);put(world,dark,SAPLING);
            edits.clear();flags.clear();grow(random,dark);expected(world,dark,SAPLING);
            check(edits.isEmpty(),"dark sapling");
            edits.clear();flags.clear();tick(random,branch.offset(0,1,0),List.of(new Draw(3,1)));
            check(edits.isEmpty(),"missed draw");
        } finally {
            try(var paths=Files.walk(dir)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}
        }
        System.out.println("live bamboo: sapling conversion, native lower leaves and thickness cascade, stage draws 11/15 and height16 cap, dark/missed no-op; physical Anvil edits");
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
