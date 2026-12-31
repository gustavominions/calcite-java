package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.game.MovementShapeCatalog;
import calcite.game.ScheduledBlockTicks;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Selected ordinary local crop random ticks on actual saved FULL columns.
 * The native source fixture supplies the expected state/RNG, not a player
 * interaction or generated feature. */
public final class StockCropPhysicalOwnerTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final BlockPos AT=new BlockPos(8,4,8);
    private record Write(calcite.world.BlockPos pos,int state,int flags){}
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static void check(boolean yes,String context){if(!yes)throw new AssertionError(context);}

    public static void main(String[] args)throws Exception{
        var facts=StockFluidFacts.open(Path.of(args[0]));
        var rows=StockCropGrowthTest.ticks(args.length>1?args[1]:null);
        var representatives=new LinkedHashMap<String,StockCropGrowthTest.Tick>();
        for(var row:rows){
            String outcome=row.writes().isEmpty()?"miss":row.writes().size()==2?"pair":"age";
            if(row.scene()==0)representatives.putIfAbsent(row.kind()+":"+row.age()+":"+outcome,row);
            else if(row.scene()==1)representatives.putIfAbsent(row.kind()+":dark",row);
            else if((row.scene()==3||row.scene()==4)&&!row.writes().isEmpty())representatives.putIfAbsent(row.kind()+":crowd:"+row.scene(),row);
            else if(row.kind()==7&&row.scene()==5)representatives.putIfAbsent("pitcher:blocked:"+row.age(),row);
        }
        var dir=Files.createTempDirectory("stock-crop-physical");
        int n=0,changed=0,writes=0,fruits=0,pitchers=0;var kinds=new HashSet<Integer>();
        try{
            for(var row:representatives.values()){
                var disk=new Columns(Files.createDirectory(dir.resolve(""+n++)),row);var trace=new ArrayList<Write>();
                var initial=StockCropGrowthTest.grid(row);var expected=new LinkedHashMap<>(initial);var expectedTrace=new ArrayList<Write>();
                for(var edit:row.writes())if(expected.put(edit.pos(),edit.state())!=edit.state())
                    expectedTrace.add(new Write(edit.pos(),edit.state(),edit.flags()));
                var worldRef=new LivePlayWorld[1];var blockRef=new LiveBlockUpdates[1];
                try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},
                            new Immediate(),true,TICKS,()->0L,disk.bounds);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),new TicketedStockSimulation.Hooks(){
                        public void block(ScheduledBlockTicks.Owned t){}
                        public void fluid(ScheduledBlockTicks.Owned t){}
                        public void save(BlockPos.ChunkPos at,SavedChunkTicks.Queues q,long time)throws IOException{worldRef[0].saveTicks(at,q,time,TICKS);}
                    })){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new Ticket(Type.FORCED,31))));
                    for(var p:level.fullDemand()){level.startWork(p,true);level.startWork(p,false);}
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var world=new LivePlayWorld(level,true,e->{
                        var p=calcite.world.BlockPos.unpack(e.block().packedPosition());
                        trace.add(new Write(p,e.block().stateId(),worldRef[0].updateFlags()));
                        blockRef[0].changed(e,worldRef[0].updateFlags());
                    });worldRef[0]=world;world.bind(sim);
                    var random=new StockLevelRandom(row.seed());
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),facts,new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int s){throw new AssertionError("unexpected drop");}
                        public void event(BlockPos p,int id,int data){throw new AssertionError("unexpected event");}
                        public void sound(BlockPos p,String id){throw new AssertionError("unexpected sound");}
                        public void blockChanged(BlockPos p){}
                    },random,1,2,false,false,false);
                    var blocks=new LiveBlockUpdates(world,name->R.blockStates().decode(new StringTag(name)),fluids,512);blockRef[0]=blocks;
                    var live=new LiveRandomBlockTicks(level,world,fluids,true);
                    sim.bindRandomTicks(()->0,random);sim.tickAt(false,0,0);trace.clear();
                    eq(row.before(),world.state(AT).orElseThrow());
                    eq(StockCropGrowthTest.light(row),Math.max(world.light(AT,true),world.light(AT,false)));
                    live.tick(AT,random);
                    eq(row.random(),random.snapshot().seed());
                    for(var cell:expected.entrySet()){
                        var p=cell.getKey();
                        eq(cell.getValue(),world.state(new BlockPos(p.x(),p.y(),p.z())).orElseThrow());
                    }
                    // Native source fixture records the explicit setters.
                    // Stem fruit neighbor-shape publication can supply the
                    // same attached stem state before its later explicit set.
                    if(row.kind()==5||row.kind()==6)
                        eq(expectedTrace.stream().map(w->List.of(w.pos,w.state)).toList(),
                                trace.stream().map(w->List.of(w.pos,w.state)).toList());
                    else eq(expectedTrace,trace);
                    sim.checkpoint(0);
                }
                var cold=disk.read(CENTER).orElseThrow().section(0).orElseThrow()
                        .palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow();
                for(var cell:expected.entrySet()){
                    var p=cell.getKey();eq(cell.getValue(),cold.get(p.x(),p.y(),p.z()));
                }
                kinds.add(row.kind());if(!trace.isEmpty())changed++;writes+=trace.size();
                if(trace.size()==2){if(row.kind()<7)fruits++;else pitchers++;}
            }
            eq(8,kinds.size());check(fruits>=2&&pitchers>=2,"missing positive fruit/pitcher cases");
            System.out.println(n+" actual local selected crop turns, "+changed+" changed, "+writes+" ordered physical writes including "+fruits+" fruit pairs and "+pitchers+" pitcher pairs, all cold Anvil cells exact");
        }finally{try(var files=Files.walk(dir)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }

    private static final class Columns implements TicketedStockChunks.Storage{
        final Path dir;final SavedChunkFeed.Dimension bounds=new SavedChunkFeed.Dimension(0,1,true);
        final StockCropGrowthTest.Tick row;
        Columns(Path dir,StockCropGrowthTest.Tick row){this.dir=dir;this.row=row;}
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
                var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
                if(p.equals(CENTER))for(var cell:StockCropGrowthTest.grid(row).entrySet()){
                    var pos=cell.getKey();palette.set(pos.x(),pos.y(),pos.z(),cell.getValue());
                }
                doc=ChunkNbtDocument.createFull(p,0).withSection(ChunkSectionNbt.create(0)
                        .withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette)
                        .withLight(true,new NibbleLayer(StockCropGrowthTest.light(row))).withLight(false,new NibbleLayer(0)));
                var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));
                doc=doc.withTag(new CompoundTag(f));write(doc);
            }
            var decoded=SavedChunkFeed.decodeStock(doc,bounds);
            return Optional.of(new FreshStockLighting.Full(decoded.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean ok)throws IOException{
            check(ok.get()&&Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()),"physical source changed before save");write(after);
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
