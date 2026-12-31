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

/** Actual selected local dry column-plant ticks with native age flags.
 * No player or feature placement path participates. */
public final class StockColumnPlantPhysicalOwnerTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final BlockPos AT=new BlockPos(8,8,8);
    private static final int FLOWER=s("cactus_flower"),ICE=s("frosted_ice"),AIR=s("air");
    private record Write(calcite.world.BlockPos pos,int state,int flags){}
    private static int s(String n){return StockColumnPlantNativeTest.s(n);}
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static Map<calcite.world.BlockPos,Integer> grid(StockColumnPlantNativeTest.Row row){
        var cells=new LinkedHashMap<calcite.world.BlockPos,Integer>();
        for(int x=7;x<=9;x++)for(int y=2;y<=11;y++)for(int z=7;z<=9;z++){
            var p=new calcite.world.BlockPos(x,y,z);cells.put(p,StockColumnPlantNativeTest.state(row,p));
        }
        // Existing ordinary frosted-ice adjacency supports this dry cane.
        // No water creation, fluid conversion or new support predicate.
        if(row.kind()==1)cells.put(new calcite.world.BlockPos(9,8-row.height(),8),ICE);
        return cells;
    }
    public static void main(String[] args)throws Exception{
        var facts=StockFluidFacts.open(Path.of(args[0]));
        var rows=StockColumnPlantNativeTest.rows(args.length>1?args[1]:null);
        var chosen=new LinkedHashMap<String,StockColumnPlantNativeTest.Row>();
        for(var row:rows){
            if(row.height()>3||!Set.of(0,8,14,15).contains(row.age()))continue;
            if(row.scene()==3||row.scene()==5)continue; // dry actual owner only
            if(row.scene()>1&&(row.kind()!=0||row.age()!=8||row.height()!=1))continue;
            boolean flower=row.writes().stream().anyMatch(e->e.state()==FLOWER);
            chosen.putIfAbsent(row.kind()+":"+row.height()+":"+row.age()+":"+row.scene()+":"+flower,row);
        }
        var dir=Files.createTempDirectory("stock-column-plant-physical");
        int count=0,changed=0,writes=0,hidden=0,flowers=0,heads=0,controls=0;
        try{
            for(var row:chosen.values()){
                var disk=new Columns(Files.createDirectory(dir.resolve(""+count++)),row);
                var trace=new ArrayList<Write>();var worldRef=new LivePlayWorld[1];var blockRef=new LiveBlockUpdates[1];
                var expected=new LinkedHashMap<>(grid(row));var expectedTrace=new ArrayList<Write>();
                for(var edit:row.writes())if(expected.put(edit.pos(),edit.state())!=edit.state())
                    expectedTrace.add(new Write(edit.pos(),edit.state(),edit.flags()));
                try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("unexpected generation");},
                            new Immediate(),false,TICKS,()->0L,disk.bounds);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),new TicketedStockSimulation.Hooks(){
                        public void block(ScheduledBlockTicks.Owned t){}
                        public void fluid(ScheduledBlockTicks.Owned t){}
                        public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long time)throws IOException{worldRef[0].saveTicks(p,q,time,TICKS);}
                    })){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new Ticket(Type.FORCED,31))));
                    for(var p:level.fullDemand()){level.startWork(p,true);level.startWork(p,false);}
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var world=new LivePlayWorld(level,false,e->{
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
                    var live=new LiveRandomBlockTicks(level,world,fluids,false);
                    sim.bindRandomTicks(()->0,random);sim.tickAt(false,0,0);trace.clear();
                    eq(row.before(),world.state(AT).orElseThrow());
                    if(count==1){
                        var before=random.snapshot();
                        check(!world.advanceStockColumnAge(AT,row.before(),s("stone")),"unrelated state admitted");
                        check(!world.advanceStockColumnAge(AT,s("stone"),row.before()),"stale source admitted");
                        check(!world.advanceStockColumnAge(new BlockPos(10_000,8,10_000),row.before(),s("cactus[age=1]")),"unheld source admitted");
                        try{world.replace(AT,s("cactus[age=1]"),260);throw new AssertionError("generic flags expanded");}
                        catch(IllegalArgumentException expectedRefusal){}
                        eq(before,random.snapshot());eq(List.of(),trace);controls+=4;
                    }
                    live.tick(AT,random);eq(row.random(),random.snapshot().seed());eq(expectedTrace,trace);
                    for(var cell:expected.entrySet()){
                        var p=cell.getKey();eq(cell.getValue(),world.state(new BlockPos(p.x(),p.y(),p.z())).orElseThrow());
                    }
                    sim.checkpoint(0);
                }
                var cold=disk.read(CENTER).orElseThrow().section(0).orElseThrow()
                        .palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow();
                for(var cell:expected.entrySet()){var p=cell.getKey();eq(cell.getValue(),cold.get(p.x(),p.y(),p.z()));}
                if(!trace.isEmpty())changed++;writes+=trace.size();
                for(var w:trace){if(w.flags==260)hidden++;else if(w.state==FLOWER)flowers++;else heads++;}
            }
            check(flowers>0&&heads>=4&&hidden>0,"missing positive dry plant branches");
            System.out.println(count+" actual local dry column-plant ticks, "+changed+" changed, "+writes+" exact physical flags/state writes ("+
                    hidden+" hidden ages, "+flowers+" flowers, "+heads+" new heads), "+controls+" unchanged local refusals, cold Anvil cells exact");
        }finally{try(var files=Files.walk(dir)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    private static final class Columns implements TicketedStockChunks.Storage{
        final Path dir;final SavedChunkFeed.Dimension bounds=new SavedChunkFeed.Dimension(0,1,false);final StockColumnPlantNativeTest.Row row;
        Columns(Path dir,StockColumnPlantNativeTest.Row row){this.dir=dir;this.row=row;}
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
                if(p.equals(CENTER))for(var cell:grid(row).entrySet()){
                    var pos=cell.getKey();palette.set(pos.x(),pos.y(),pos.z(),cell.getValue());
                }
                doc=ChunkNbtDocument.createFull(p,0).withSection(ChunkSectionNbt.create(0)
                        .withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette).withLight(false,new NibbleLayer(0)));
                var tags=new LinkedHashMap<>(doc.tag().children());tags.put("isLightOn",new ByteTag((byte)1));
                doc=doc.withTag(new CompoundTag(tags));write(doc);
            }
            var decoded=SavedChunkFeed.decodeStock(doc,bounds);
            return Optional.of(new FreshStockLighting.Full(decoded.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean ok)throws IOException{
            check(ok.get()&&Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()),"physical source compare-and-save");write(after);
        }
        public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated generated,AtomicBoolean ok){throw new AssertionError("unexpected generation");}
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
