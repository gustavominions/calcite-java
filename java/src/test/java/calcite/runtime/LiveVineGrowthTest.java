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

public final class LiveVineGrowthTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,1,false);
    private static final SavedChunkTicks.Queues EMPTY=new SavedChunkTicks.Queues(List.of(),List.of());
    private static final int STONE=state("stone"),GLASS=state("glass"),AIR=state("air");
    private record Draw(int bound,int value){}
    private static final class Draws implements RandomGenerator {
        final ArrayDeque<Draw> draws;
        final ArrayDeque<Boolean> bools;
        final ArrayDeque<Float> floats;
        Draws(List<Draw> rows,List<Boolean> bools,List<Float> floats){
            draws=new ArrayDeque<>(rows);this.bools=new ArrayDeque<>(bools);this.floats=new ArrayDeque<>(floats);
        }
        public long nextLong(){throw new AssertionError("unexpected random draw");}
        public int nextInt(int bound){
            var draw=draws.removeFirst();
            check(draw.bound==bound,"native RNG bound "+bound+" != "+draw.bound);
            return draw.value;
        }
        public boolean nextBoolean(){return bools.removeFirst();}
        public float nextFloat(){return floats.removeFirst();}
        void done(){check(draws.isEmpty()&&bools.isEmpty()&&floats.isEmpty(),"unconsumed native draw");}
    }
    private static int state(String name){return R.blockStates().decode(new StringTag("minecraft:"+name));}
    private static int vine(String... faces){
        var active=Set.of(faces);var props=new HashMap<String,Tag>();
        for(var face:List.of("up","north","east","south","west"))props.put(face,new StringTag(Boolean.toString(active.contains(face))));
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:vine"),"properties",new CompoundTag(props))));
    }
    private static void check(boolean ok,String what){if(!ok)throw new AssertionError(what);}
    private static void put(LivePlayWorld world,BlockPos p,int s)throws Exception{
        if(world.state(p).orElseThrow()!=s)check(world.replace(p,s,2).isPresent(),"edit "+p);
    }
    private static void expected(LivePlayWorld world,BlockPos p,int s){check(world.state(p).orElseThrow()==s,"state at "+p);}
    private static void tick(LiveRandomBlockTicks live,BlockPos p,List<Draw> ints,List<Boolean> bools,List<Float> floats){
        var random=new Draws(ints,bools,floats);live.tick(p,random);random.done();
    }
    private static void spread(LiveRandomBlockTicks live,BlockPos p,int direction,Boolean... bools){
        tick(live,p,List.of(new Draw(4,0),new Draw(6,direction)),List.of(bools),List.of());
    }
    private static void root(LivePlayWorld world,BlockPos p)throws Exception{
        put(world,p.offset(0,0,-1),STONE);put(world,p,vine("north"));
    }
    private static void compare(Columns disk,LivePlayWorld world,BlockPos pos)throws IOException{
        var doc=disk.read(new ChunkPos(pos.x()>>4,pos.z()>>4)).orElseThrow();
        var palette=doc.section(pos.y()>>4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow();
        check(palette.get(pos.x()&15,pos.y()&15,pos.z()&15)==world.state(pos).orElseThrow(),"physical save "+pos);
    }
    public static void main(String[] args)throws Exception{
        var dir=Files.createTempDirectory("live-vine");
        var sink=new Columns(dir);var edits=new ArrayList<BlockPos>();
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
            var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),
                    StockFluidFacts.open(Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_FEATURE_FACTS")))),new LiveFluidWorld.Effects(){
                public void destroyWithDrops(BlockPos p,int limit){throw new AssertionError("unexpected drop");}
                public void event(BlockPos p,int id,int data){throw new AssertionError("unexpected event");}
                public void sound(BlockPos p,String id){throw new AssertionError("unexpected sound");}
                public void blockChanged(BlockPos p){}
            },new Random(42),1,2,false,false,false);
            var blocks=new LiveBlockUpdates(world,R::blockTypeId,fluids,512);blocksRef[0]=blocks;
            var random=new LiveRandomBlockTicks(level,world,fluids,false);
            var side=new BlockPos(2,4,2);
            var adjacent=side.offset(1,0,0);
            root(world,side);put(world,adjacent.offset(0,0,-1),GLASS);edits.clear();
            // Glass supplies a full collision face even when its support shape is not sturdy.
            spread(random,side,5);expected(world,adjacent,vine("north"));
            check(edits.equals(List.of(adjacent)),"side spread native order");compare(sink,world,adjacent);
            var around=new BlockPos(12,4,2);
            var corner=around.offset(1,0,-1);root(world,around);edits.clear();
            spread(random,around,5);
            expected(world,corner,vine("west"));expected(world,around.offset(1,0,0),AIR);
            check(edits.equals(List.of(corner)),"corner spread");compare(sink,world,corner);
            var attach=new BlockPos(2,4,12);
            root(world,attach);put(world,attach.offset(1,0,0),STONE);edits.clear();
            var rules=new StockGameRules(new CompoundTag(Map.of()),false);
            random.vineSpread(()->rules.flag("spread_vines"));
            rules.set("spread_vines",0);
            tick(random,attach,List.of(),List.of(),List.of());check(edits.isEmpty(),"disabled rule no RNG/writes");
            rules.set("spread_vines",1);spread(random,attach,5);
            expected(world,attach,vine("north","east"));compare(sink,world,attach);
            edits.clear();put(world,attach.offset(1,0,0),AIR);expected(world,attach,vine("north"));
            check(edits.equals(List.of(attach.offset(1,0,0),attach)),"shape removes only the unsupported face");
            compare(sink,world,attach);
            var up=new BlockPos(12,4,12);root(world,up);put(world,up.offset(0,1,-1),STONE);edits.clear();
            spread(random,up,1,false,true,false,false);
            expected(world,up.offset(0,1,0),vine("north"));
            check(edits.equals(List.of(up.offset(0,1,0))),"above face selection");
            compare(sink,world,up.offset(0,1,0));
            var down=new BlockPos(-8,4,2);root(world,down);edits.clear();
            spread(random,down,0,true,false,false,false);
            expected(world,down.offset(0,-1,0),vine("north"));
            check(edits.equals(List.of(down.offset(0,-1,0))),"inherited face below");
            compare(sink,world,down.offset(0,-1,0));
            var roof=new BlockPos(22,4,2);put(world,roof.offset(0,1,0),STONE);put(world,roof,vine("up"));
            put(world,roof.offset(1,1,0),STONE);edits.clear();
            tick(random,roof,List.of(new Draw(4,0),new Draw(6,5)),List.of(),List.of(.01F));
            expected(world,roof.offset(1,0,0),vine("up"));compare(sink,world,roof.offset(1,0,0));
            var crowded=new BlockPos(22,4,12);
            for(int i=-2;i<=2;i++)root(world,crowded.offset(i,0,0));
            edits.clear();spread(random,crowded,5);
            check(edits.isEmpty(),"density cap");
            var blocked=new BlockPos(-8,4,12);root(world,blocked);
            edits.clear();tick(random,blocked,List.of(new Draw(4,1)),List.of(),List.of());
            check(edits.isEmpty(),"miss no extra draw");
            // A partial slab side isn't a full attachment face.
            put(world,blocked.offset(1,0,0),state("stone_slab"));edits.clear();
            spread(random,blocked,5);expected(world,blocked,vine("north"));
            check(edits.isEmpty(),"partial support refused");
            var ceiling=new BlockPos(-8,4,-8);root(world,ceiling);put(world,ceiling.offset(0,1,0),STONE);edits.clear();
            spread(random,ceiling,1);
            expected(world,ceiling,vine("north","up"));compare(sink,world,ceiling);
            var cross=new BlockPos(15,4,-8);var target=cross.offset(1,0,0);
            put(world,cross.offset(0,0,-1),STONE);put(world,cross.offset(0,0,1),STONE);
            put(world,cross,vine("north","south"));
            put(world,target.offset(0,0,-1),STONE);put(world,target.offset(0,0,1),STONE);edits.clear();
            spread(random,cross,5);expected(world,target,vine("south"));compare(sink,world,target);
            check(edits.equals(List.of(target)),"cross-chunk clockwise priority");
            var noRoof=new BlockPos(-8,4,-12);put(world,noRoof.offset(0,1,0),STONE);put(world,noRoof,vine("up"));
            put(world,noRoof.offset(1,1,0),STONE);edits.clear();
            tick(random,noRoof,List.of(new Draw(4,0),new Draw(6,5)),List.of(),List.of(.05F));
            check(edits.isEmpty(),"strict double float threshold");
        } finally {
            try(var paths=Files.walk(dir)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}
        }
        System.out.println("live vines: collision-face side, around corner, attached face/shape removal, up/down selection, strict roof fallback, cross-chunk clockwise priority, density cap, partial support, world-rule toggle and native RNG/flags; physical Anvil edits");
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
