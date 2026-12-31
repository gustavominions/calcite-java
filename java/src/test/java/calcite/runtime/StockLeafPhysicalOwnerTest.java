package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.game.FlowingFluid.Direction;
import calcite.game.MovementShapeCatalog;
import calcite.game.ScheduledBlockTicks;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Actual dry local scheduled leaf support propagation, including a seam,
 * stale due row, removal/re-addition and two mid-route cold reopens.
 * The decay callback here observes the selector only; it never creates loot. */
public final class StockLeafPhysicalOwnerTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final ChunkPos CENTER=new ChunkPos(0,0),EAST=new ChunkPos(1,0);
    private static final BlockPos SUPPORT=new BlockPos(14,4,8),STALE=new BlockPos(8,4,8),STALE_SUPPORT=STALE.offset(-1,0,0);
    private static final String[] KINDS={"oak_leaves","birch_leaves","spruce_leaves","dark_oak_leaves","acacia_leaves","azalea_leaves","cherry_leaves"};
    private static final int LOG=s("oak_log"),STONE=s("stone"),AIR=s("air");
    private static final Direction[] READ_ORDER=Direction.values();
    private static int s(String n){return BlockStateSyntax.parse(R,n,false).state();}
    private static int leaf(int index,int distance){return s(KINDS[index]+"[distance="+distance+",persistent="+(index==6)+",waterlogged=false]");}
    private static int leafDistance(int state){
        if(state==LOG)return 0;
        String text=R.commandText(state);
        int start=text.indexOf("distance=");
        return start<0||!R.blockName(R.blockType(state)).endsWith("_leaves")?7:
                Integer.parseInt(text.substring(start+9,start+10));
    }
    private static BlockPos cell(int i){return new BlockPos(15+i,4,8);}
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static void check(boolean yes,String context){if(!yes)throw new AssertionError(context);}
    private record Write(BlockPos pos,int state,int flags){}
    private static final class Counts {int due,changes,stale,quiet,reads,decayReceipts;final List<BlockPos> firstDue=new ArrayList<>();}
    private static final class Local implements AutoCloseable{
        final Columns disk;final AtomicLong now;final Counts counts;
        final TicketedStockLevel level;final TicketedStockSimulation sim;final LivePlayWorld world;
        final LiveBlockUpdates blocks;final LiveRandomBlockTicks randomTicks;final StockLevelRandom random=new StockLevelRandom(177);
        final List<Write> trace=new ArrayList<>();
        Local(Columns disk,long at,Counts counts)throws Exception{
            this.disk=disk;this.now=new AtomicLong(at);this.counts=counts;
            var worldRef=new LivePlayWorld[1];var blockRef=new LiveBlockUpdates[1];
            level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,now::get,disk.bounds);
            sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                    new TicketedStockSimulation.Hooks(){
                        public void block(ScheduledBlockTicks.Owned row){onBlock(blockRef[0],worldRef[0],row);}
                        public void fluid(ScheduledBlockTicks.Owned row){throw new AssertionError("dry fixture fluid tick");}
                        public void save(BlockPos.ChunkPos pos,SavedChunkTicks.Queues queues,long time)throws IOException{worldRef[0].saveTicks(pos,queues,time,TICKS);}
                    },now::get);
            level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new Ticket(Type.FORCED,31))));
            for(var p:level.fullDemand()){level.startWork(p,true);level.startWork(p,false);}
            level.promoteWaitingBodies();level.settleBetweenTicks();
            world=new LivePlayWorld(level,false,e->{
                var p=calcite.world.BlockPos.unpack(e.block().packedPosition());
                trace.add(new Write(new BlockPos(p.x(),p.y(),p.z()),e.block().stateId(),worldRef[0].updateFlags()));
                blockRef[0].changed(e,worldRef[0].updateFlags());
            });worldRef[0]=world;world.bind(sim);
            var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                public void destroyWithDrops(BlockPos p,int state){throw new AssertionError("unexpected drop");}
                public void event(BlockPos p,int id,int data){throw new AssertionError("unexpected event");}
                public void sound(BlockPos p,String id){throw new AssertionError("unexpected sound");}
                public void blockChanged(BlockPos p){}
            },random,1,2,false,false,false);
            blocks=new LiveBlockUpdates(world,name->R.blockStates().decode(new StringTag(name)),fluids,512);blockRef[0]=blocks;
            randomTicks=new LiveRandomBlockTicks(level,world,fluids,false);
            sim.bindRandomTicks(()->0,random);sim.tickAt(false,now.get(),0);trace.clear();
        }
        private void onBlock(LiveBlockUpdates block,LivePlayWorld view,ScheduledBlockTicks.Owned row){
            var tick=row.tick();var pos=tick.position();int before=view.state(pos).orElseThrow();
            counts.due++;counts.firstDue.add(pos);
            int expected=before;
            boolean leaf=R.blockName(R.blockType(before)).endsWith("_leaves");
            if(leaf&&block.blockKind(before)==tick.kind()){
                int distance=7;
                for(var d:READ_ORDER){
                    distance=Math.min(distance,leafDistance(view.state(d.move(pos)).orElseThrow())+1);
                    counts.reads++;if(distance==1)break;
                }
                String text=R.commandText(before);
                expected=s(text.replace("distance="+leafDistance(before),"distance="+distance));
            }else counts.stale++;
            int at=trace.size();
            block.tick(tick.kind(),pos);
            eq(expected,view.state(pos).orElseThrow());
            if(expected!=before){
                eq(List.of(new Write(pos,expected,3)),trace.subList(at,trace.size()));counts.changes++;
            }else{
                eq(at,trace.size());counts.quiet++;
            }
        }
        void tick(long time)throws IOException{
            now.set(time);counts.firstDue.clear();sim.tickAt(true,time,0);
        }
        void until(long end)throws IOException{for(long t=now.get()+1;t<=end;t++)tick(t);}
        void support(boolean present)throws IOException{world.replace(SUPPORT,present?LOG:AIR,3);}
        void assertDistances(boolean supported){
            for(int i=0;i<KINDS.length;i++)eq(leaf(i,supported?Math.min(i+1,7):7),world.state(cell(i)).orElseThrow());
        }
        void observeDecaySelection(){
            var selected=new ArrayList<BlockPos>();var cut=random.snapshot();
            randomTicks.leafDecay((pos,before,replacement,source)->{
                eq(AIR,replacement);eq(7,leafDistance(before));selected.add(pos);
            });
            for(int i=0;i<KINDS.length;i++)randomTicks.tick(cell(i),random);
            var expected=new ArrayList<BlockPos>();for(int i=0;i<6;i++)expected.add(cell(i));
            eq(expected,selected);eq(cut,random.snapshot());counts.decayReceipts+=selected.size();
            assertDistances(false);
        }
        @Override public void close()throws IOException{try{sim.close();}finally{level.close();}}
    }
    private record Pending(int kind,BlockPos pos,int delay,int priority){}
    private static List<Pending> pending(Columns disk)throws Exception{
        var result=new ArrayList<Pending>();
        for(var col:List.of(CENTER,EAST)){
            var doc=disk.read(col).orElseThrow();
            for(var t:TICKS.read(col,doc.tag()).blocks()){
                check(t.priority()==0&&t.delay()>=0&&t.delay()<=1,"native leaf tick queue");
                result.add(new Pending(t.kind(),t.position(),t.delay(),t.priority()));
            }
        }
        return result;
    }
    private static void sameDue(Local local,List<Pending> frozen,long next)throws IOException{
        var actual=frozen.stream().map(Pending::pos).collect(java.util.stream.Collectors.toSet());
        local.tick(next);
        eq(actual,new HashSet<>(local.counts.firstDue));
    }
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("stock-leaf-lifecycle");
        try{
            var disk=new Columns(root);var counts=new Counts();List<Pending> first,second;
            try(var live=new Local(disk,0,counts)){
                live.support(true);
                live.world.replace(STALE_SUPPORT,LOG,3);live.world.replace(STALE,STONE,3);
                live.until(3);
                for(int i=0;i<7;i++)eq(leaf(i,i<3?i+1:7),live.world.state(cell(i)).orElseThrow());
                eq(STONE,live.world.state(STALE).orElseThrow());
                live.sim.checkpoint(3);first=pending(disk);check(!first.isEmpty(),"mid-wave queue missing");
            }
            try(var live=new Local(disk,3,counts)){
                eq(first,pending(disk));sameDue(live,first,4);live.until(10);
                live.assertDistances(true);live.support(false);live.until(13);
                live.sim.checkpoint(13);second=pending(disk);check(!second.isEmpty(),"removal wave queue missing");
            }
            try(var live=new Local(disk,13,counts)){
                eq(second,pending(disk));sameDue(live,second,14);live.until(32);
                live.assertDistances(false);live.observeDecaySelection();
                live.support(true);live.until(42);live.assertDistances(true);
                live.sim.checkpoint(42);eq(List.of(),pending(disk));
                eq(STONE,live.world.state(STALE).orElseThrow());
            }
            for(int i=0;i<7;i++){
                var p=cell(i);var cold=disk.read(new ChunkPos(p.x()>>4,p.z()>>4)).orElseThrow()
                        .section(0).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow();
                eq(leaf(i,Math.min(i+1,7)),cold.get(p.x()&15,p.y(),p.z()&15));
            }
            check(counts.stale>0&&counts.changes>0&&counts.quiet>0,"missing real stale/change/no-change branches");
            eq(6,counts.decayReceipts);
            System.out.println("dry leaf support seam: "+counts.due+" actual due ticks, "+counts.changes+" physical distance writes, "+counts.reads+
                    " source-order expected reads, "+counts.quiet+" quiet including "+counts.stale+" stale, "+(first.size()+second.size())+
                    " cold pending rows, "+counts.decayReceipts+" local decay selector receipts, two mid-wave cold reopens and exact final palettes");
        }finally{try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    private static final class Columns implements TicketedStockChunks.Storage{
        final Path dir;final SavedChunkFeed.Dimension bounds=new SavedChunkFeed.Dimension(0,1,false);
        Columns(Path dir){this.dir=dir;}
        Optional<ChunkNbtDocument> read(ChunkPos p)throws IOException{
            try(var f=AnvilRegionFile.openReadOnly(dir,p.regionX(),p.regionZ())){return ChunkNbtDocument.readFrom(f,p);}
            catch(NoSuchFileException missing){return Optional.empty();}
        }
        private void write(ChunkNbtDocument doc)throws IOException{
            var p=doc.position();try(var f=AnvilRegionFile.open(dir,p.regionX(),p.regionZ(),true)){doc.writeTo(f,AnvilCompression.DEFLATE,1);}
        }
        public Optional<FreshStockLighting.Full> load(ChunkPos p)throws IOException{
            var doc=read(p).orElse(null);
            if(doc==null){
                var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),AIR);
                for(int i=0;i<7;i++){var at=cell(i);if(p.equals(new ChunkPos(at.x()>>4,at.z()>>4)))palette.set(at.x()&15,at.y(),at.z()&15,leaf(i,7));}
                if(p.equals(CENTER))palette.set(STALE.x(),STALE.y(),STALE.z(),s("oak_leaves[distance=7,persistent=true,waterlogged=false]"));
                doc=ChunkNbtDocument.createFull(p,0).withSection(ChunkSectionNbt.create(0)
                        .withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette).withLight(false,new NibbleLayer(0)));
                var tags=new LinkedHashMap<>(doc.tag().children());tags.put("isLightOn",new ByteTag((byte)1));
                doc=doc.withTag(new CompoundTag(tags));write(doc);
            }
            var decoded=SavedChunkFeed.decodeStock(doc,bounds);
            return Optional.of(new FreshStockLighting.Full(decoded.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean ok)throws IOException{
            check(ok.get()&&Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()),"physical compare and save");write(after);
        }
        public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated g,AtomicBoolean ok){throw new AssertionError("generation");}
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
