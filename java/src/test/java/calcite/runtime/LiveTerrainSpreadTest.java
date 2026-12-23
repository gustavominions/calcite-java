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

public final class LiveTerrainSpreadTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,1,false);
    private static final SavedChunkTicks.Queues EMPTY=new SavedChunkTicks.Queues(List.of(),List.of());
    private static final int STONE=state("stone"),AIR=state("air"),GLOW=state("glowstone"),
            DIRT=state("dirt"),GRASS=state("grass_block"),MYCELIUM=state("mycelium"),SNOW=state("snow"),
            CRIMSON=state("crimson_nylium"),WARPED=state("warped_nylium"),NETHERRACK=state("netherrack");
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
    private static int property(String name,String key,String value){
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),
                "properties",new CompoundTag(Map.of(key,new StringTag(value))))));
    }
    private static void check(boolean ok,String what){if(!ok)throw new AssertionError(what);}
    private static void put(LivePlayWorld world,BlockPos p,int s)throws Exception{
        if(world.state(p).orElseThrow()!=s)check(world.replace(p,s,3).isPresent(),"edit "+p);
    }
    private static void expected(LivePlayWorld world,BlockPos p,int s){check(world.state(p).orElseThrow()==s,"state at "+p);}
    private static void tick(LiveRandomBlockTicks live,BlockPos p,List<Draw> ints){
        var random=new Draws(ints);live.tick(p,random);random.done();
    }
    private static List<Draw> draws(int... values){
        check(values.length==12,"four native attempts");
        var out=new ArrayList<Draw>();for(int i=0;i<values.length;i++)out.add(new Draw(i%3==1?5:3,values[i]));
        return out;
    }
    private static void compare(Columns disk,LivePlayWorld world,BlockPos pos)throws IOException{
        var doc=disk.read(new ChunkPos(pos.x()>>4,pos.z()>>4)).orElseThrow();
        var palette=doc.section(pos.y()>>4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow();
        check(palette.get(pos.x()&15,pos.y()&15,pos.z()&15)==world.state(pos).orElseThrow(),"physical save "+pos);
    }
    public static void main(String[] args)throws Exception{
        var dir=Files.createTempDirectory("live-terrain-spread");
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
                check(worldRef[0].updateFlags()==3||worldRef[0].updateFlags()==2,"native flags");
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
            var grass=new BlockPos(4,6,4);
            var snowy=grass.offset(1,0,0);var wet=grass.offset(0,0,-1);
            var lower=grass.offset(-1,-2,0);var elevated=grass.offset(1,1,1);
            put(world,grass,GRASS);put(world,grass.offset(-1,1,0),GLOW);
            put(world,snowy,DIRT);put(world,snowy.offset(0,1,0),SNOW);
            put(world,wet,DIRT);put(world,wet.offset(0,1,0),property("water","level","3"));
            put(world,lower,DIRT);put(world,elevated,DIRT);edits.clear();flags.clear();
            check(level.light(grass.offset(0,1,0),false)>=9,"bright source fixture");
            tick(random,grass,draws(2,3,1, 1,3,0, 0,1,1, 2,4,2));
            expected(world,snowy,property("grass_block","snowy","true"));expected(world,wet,DIRT);
            expected(world,lower,GRASS);expected(world,elevated,GRASS);
            check(edits.equals(List.of(snowy,lower,elevated))&&flags.equals(List.of(3,3,3)),"native ordered spread and wet rejection "+edits);
            for(var p:List.of(snowy,wet,lower,elevated))compare(sink,world,p);
            edits.clear();flags.clear();tick(random,grass,draws(2,3,1, 0,1,1, 1,3,0, 2,4,2));
            check(edits.isEmpty(),"already spread/non-dirt retains four draws");
            var mushroom=new BlockPos(12,6,4);var moss=mushroom.offset(1,0,0);
            put(world,mushroom,MYCELIUM);put(world,mushroom.offset(0,1,0),SNOW);
            put(world,mushroom.offset(-1,1,0),GLOW);put(world,moss,DIRT);edits.clear();flags.clear();
            check(level.light(mushroom.offset(0,1,0),false)>=9,"snow source brightness");
            tick(random,mushroom,draws(2,3,1, 2,3,1, 2,3,1, 2,3,1));
            expected(world,moss,MYCELIUM);check(edits.equals(List.of(moss)),"mycelium under layer-one snow, four tries");compare(sink,world,moss);
            var covered=new BlockPos(4,6,12);
            put(world,covered,GRASS);put(world,covered.offset(0,1,0),STONE);edits.clear();flags.clear();
            tick(random,covered,List.of());expected(world,covered,DIRT);
            check(edits.equals(List.of(covered)),"opaque-above decay draws none");compare(sink,world,covered);
            var flooded=new BlockPos(12,6,12);
            put(world,flooded,MYCELIUM);put(world,flooded.offset(0,1,0),state("water"));edits.clear();flags.clear();
            tick(random,flooded,List.of());expected(world,flooded,DIRT);compare(sink,world,flooded);
            var shaded=new BlockPos(-8,6,-8);put(world,shaded,GRASS);edits.clear();flags.clear();
            check(level.light(shaded.offset(0,1,0),false)<9,"dark source fixture");
            tick(random,shaded,List.of());expected(world,shaded,GRASS);check(edits.isEmpty(),"dark source no draws/writes");
            var crimson=new BlockPos(-8,6,4);put(world,crimson,CRIMSON);put(world,crimson.offset(0,1,0),STONE);edits.clear();flags.clear();
            tick(random,crimson,List.of());expected(world,crimson,NETHERRACK);compare(sink,world,crimson);
            var warped=new BlockPos(-8,6,12);put(world,warped,WARPED);edits.clear();flags.clear();
            tick(random,warped,List.of());expected(world,warped,WARPED);check(edits.isEmpty(),"nylium visible no decay");
            // Fully occluded face of a top slab is LIGHT-independent, unlike its porous orientation.
            put(world,warped.offset(0,1,0),property("stone_slab","type","top"));edits.clear();flags.clear();
            tick(random,warped,List.of());expected(world,warped,WARPED);
            put(world,warped.offset(0,1,0),property("stone_slab","type","bottom"));edits.clear();flags.clear();
            tick(random,warped,List.of());expected(world,warped,NETHERRACK);compare(sink,world,warped);
            var cross=new BlockPos(15,6,-8);var across=cross.offset(1,0,0);
            put(world,cross,GRASS);put(world,cross.offset(-1,1,0),GLOW);put(world,across,DIRT);edits.clear();flags.clear();
            tick(random,cross,draws(2,3,1, 2,3,1, 2,3,1, 2,3,1));
            expected(world,across,GRASS);check(edits.equals(List.of(across))&&flags.equals(List.of(3)),"cross-column write");
            compare(sink,world,across);
        } finally {
            try(var paths=Files.walk(dir)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}
        }
        System.out.println("live grass/mycelium: four ordered native attempts, cross-column, snowy/flowing-water/light/decay; stock crimson/warped nylium occlusion; physical Anvil edits");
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
