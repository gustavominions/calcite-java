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
import java.util.concurrent.atomic.AtomicBoolean;
import static calcite.runtime.StockVineShapeNativeTest.eq;

/** Actual held support edits on retained stock vines; no new empty-face/loot behavior. */
public final class StockVineShapePhysicalTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,1,false);
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final int AIR=0,STONE=s("stone"),DIRT=s("dirt");
    private record Write(BlockPos pos,int state,int flags){}
    private record Spec(StockVineShapeNativeTest.Row before,StockVineShapeNativeTest.Row after,
                        BlockPos root,Direction edit,boolean inherited,boolean down){}
    private static int s(String name){return BlockStateSyntax.parse(R,name,false).state();}
    private static void check(boolean yes,String note){if(!yes)throw new AssertionError(note);}
    private static StockVineShapeNativeTest.Row row(List<StockVineShapeNativeTest.Row> rows,int mask,int upper,int sides,int dir){
        return rows.stream().filter(r->r.mask()==mask&&r.upper()==upper&&r.sides()==sides&&r.direction()==dir)
                .findFirst().orElseThrow();
    }
    private static int mask(Direction d){return 1<<(d.ordinal()-1);}
    private static int sideBit(Direction d){return 1<<Arrays.asList(StockVineShapeNativeTest.SIDES).indexOf(d);}
    private static List<Spec> specs(List<StockVineShapeNativeTest.Row> rows){
        var out=new ArrayList<Spec>();var at=new BlockPos(8,8,8);
        var dirs=StockVineShapeNativeTest.SIDES;
        for(int i=0;i<4;i++){
            var retained=dirs[i];var lost=dirs[(i+1)&3];int current=mask(retained)|mask(lost);
            var after=row(rows,current,mask(retained),0,1);
            var before=row(rows,current,mask(retained),sideBit(lost),1);
            out.add(new Spec(before,after,i==0?new BlockPos(15,8,8):at,lost,true,false));
            after=row(rows,current,35,sideBit(retained),1);
            before=row(rows,current,35,sideBit(lost)|sideBit(retained),1);
            out.add(new Spec(before,after,at,lost,false,false));
        }
        // Losing a side with stock top support leaves the up-only vine.
        int n=mask(Direction.NORTH),up=mask(Direction.UP);
        out.add(new Spec(row(rows,n|up,32,1,1),row(rows,n|up,32,0,1),at,Direction.NORTH,false,false));
        // Removing the upper solid support leaves the independently attached side.
        out.add(new Spec(row(rows,n|up,32,1,1),row(rows,n|up,35,1,1),at,Direction.UP,false,false));
        // DOWN update is ignored even if the lower block changes.
        out.add(new Spec(row(rows,n,35,1,1),row(rows,n,35,0,0),at,Direction.DOWN,false,true));
        return out;
    }
    private static Map<BlockPos,Integer> grid(Spec spec){
        var row=spec.before;var root=spec.root;
        var out=new LinkedHashMap<BlockPos,Integer>();out.put(root,row.state());
        for(var d:new Direction[]{Direction.UP,Direction.NORTH,Direction.EAST,Direction.SOUTH,Direction.WEST})
            out.put(d.move(root),row.support(d));
        if(row.upper()<32){
            var above=Direction.UP.move(root);
            // Ensure the already-present upper vine is attached at its own
            // height. Root updates from below must not mutate that vine.
            for(var d:StockVineShapeNativeTest.SIDES)
                if((row.upper()&mask(d))!=0)out.put(d.move(above),STONE);
            if((row.upper()&mask(Direction.UP))!=0)out.put(Direction.UP.move(above),STONE);
        }
        if(spec.down)out.put(Direction.DOWN.move(root),STONE);
        return out;
    }
    public static void main(String[] args)throws Exception{
        var facts=StockFluidFacts.open(Path.of(args[0]));var rows=StockVineShapeNativeTest.rows(args.length>1?args[1]:null);
        var rootDir=Files.createTempDirectory("stock-vine-shape");int total=0,retained=0,inherited=0,down=0,across=0,cold=0;
        try{
            for(var spec:specs(rows)){
                eq(spec.before.state(),spec.before.next()); // valid stock face topology before the edit
                var expected=grid(spec);var root=spec.root;var edited=spec.edit.move(root);
                int replacement=spec.down?DIRT:spec.after.support(spec.edit);
                check(expected.get(edited)!=replacement,"real support change");
                expected.put(edited,replacement);expected.put(root,spec.after.next());
                check(spec.after.next()!=0,"physical scope retains a vine");
                var want=new ArrayList<Write>();want.add(new Write(edited,replacement,3));
                if(spec.after.next()!=spec.before.state())want.add(new Write(root,spec.after.next(),2));
                var trace=new ArrayList<Write>();var worldRef=new LivePlayWorld[1];var blockRef=new LiveBlockUpdates[1];
                var disk=new Columns(rootDir.resolve("case-"+total),grid(spec));total++;
                try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("no generation");},
                            new Immediate(),false,TICKS,()->0L,BOUNDS);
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
                        trace.add(new Write(new BlockPos(p.x(),p.y(),p.z()),e.block().stateId(),worldRef[0].updateFlags()));
                        blockRef[0].changed(e,worldRef[0].updateFlags());
                    });worldRef[0]=world;world.bind(sim);
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),facts,new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int limit){throw new AssertionError("unexpected drop");}
                        public void event(BlockPos p,int id,int data){throw new AssertionError("unexpected event");}
                        public void sound(BlockPos p,String id){throw new AssertionError("unexpected sound");}
                        public void blockChanged(BlockPos p){}
                    },new Random(0),1,2,false,false,false);
                    var blocks=new LiveBlockUpdates(world,name->R.blockStates().decode(new StringTag(name)),fluids,512);blockRef[0]=blocks;
                    sim.bindRandomTicks(()->0,new StockLevelRandom(0));sim.tickAt(false,0,0);trace.clear();
                    eq(spec.before.state(),world.state(root).orElseThrow());
                    check(world.replace(edited,replacement,3).isPresent(),"actual held stock support edit");
                    eq(want,trace);eq(spec.after.next(),world.state(root).orElseThrow());
                    sim.checkpoint(0);
                }
                var chunks=new HashSet<ChunkPos>();
                for(var cell:expected.keySet())chunks.add(new ChunkPos(cell.x()>>4,cell.z()>>4));
                for(var chunk:chunks){
                    var palette=disk.read(chunk).orElseThrow().section(0).orElseThrow()
                            .palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow();
                    for(int y=0;y<16;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++){
                        var p=new BlockPos(chunk.x()*16+x,y,chunk.z()*16+z);
                        eq(expected.getOrDefault(p,AIR),palette.get(x,y,z));cold++;
                    }
                }
                if(want.size()==2)retained++;
                if(spec.inherited)inherited++;
                if(spec.down)down++;
                if(chunks.size()>1)across++;
            }
            check(retained==10&&inherited==4&&down==1&&across>0,"physical shape coverage");
            System.out.println(total+" actual dry support edits; "+retained+" exact retained-face writes, "+inherited+
                    " upper inheritance, "+down+" DOWN no-op, "+across+" cross-column, "+cold+" exact cold Anvil cells");
        }finally{try(var paths=Files.walk(rootDir)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    private static final class Columns implements TicketedStockChunks.Storage{
        final Path dir;final Map<BlockPos,Integer> initial;
        Columns(Path dir,Map<BlockPos,Integer> initial){this.dir=dir;this.initial=initial;}
        Optional<ChunkNbtDocument> read(ChunkPos p)throws IOException{
            try(var file=AnvilRegionFile.openReadOnly(dir,p.regionX(),p.regionZ())){return ChunkNbtDocument.readFrom(file,p);}
            catch(NoSuchFileException e){return Optional.empty();}
        }
        private void write(ChunkNbtDocument d)throws IOException{
            var p=d.position();
            try(var file=AnvilRegionFile.open(dir,p.regionX(),p.regionZ(),true)){d.writeTo(file,AnvilCompression.DEFLATE,1);}
        }
        public Optional<FreshStockLighting.Full> load(ChunkPos p)throws IOException{
            var d=read(p).orElse(null);
            if(d==null){
                var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),AIR);
                for(var entry:initial.entrySet()){
                    var q=entry.getKey();if((q.x()>>4)==p.x()&&(q.z()>>4)==p.z())palette.set(q.x()&15,q.y(),q.z()&15,entry.getValue());
                }
                d=ChunkNbtDocument.createFull(p,0).withSection(ChunkSectionNbt.create(0)
                        .withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette).withLight(false,new NibbleLayer(0)));
                var tags=new LinkedHashMap<>(d.tag().children());tags.put("isLightOn",new ByteTag((byte)1));d=d.withTag(new CompoundTag(tags));
                write(d);
            }
            var decoded=SavedChunkFeed.decodeStock(d,BOUNDS);
            return Optional.of(new FreshStockLighting.Full(decoded.packet(),TICKS.read(p,d.tag()),d));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean ok)throws IOException{
            check(ok.get()&&Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()),"held physical compare-and-save");write(after);
        }
        public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated g,AtomicBoolean ok){throw new AssertionError("generation");}
    }
    private static final class Immediate extends AbstractExecutorService{
        public void execute(Runnable job){job.run();}
        public void shutdown(){}
        public List<Runnable> shutdownNow(){return List.of();}
        public boolean isShutdown(){return false;}
        public boolean isTerminated(){return false;}
        public boolean awaitTermination(long t,TimeUnit unit){return true;}
    }
}
