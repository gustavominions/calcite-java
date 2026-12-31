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

/** Actual dry local selected mushroom ticks against executed native walk cases. */
public final class StockMushroomWalkPhysicalTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final BlockPos AT=new BlockPos(8,8,8);
    private static final int AIR=0;
    private record Write(BlockPos pos,int state,int flags){}
    private static void check(boolean condition,String note){if(!condition)throw new AssertionError(note);}
    private static void eq(Object a,Object b){StockMushroomWalkNativeTest.eq(a,b);}
    private static List<Write> writes(StockMushroomWalkNativeTest.Row row){
        var out=new ArrayList<Write>();
        for(String line:row.trace())if(line.startsWith("W\t")){
            String[] p=line.split("\t");
            out.add(new Write(new BlockPos(Integer.parseInt(p[1]),Integer.parseInt(p[2]),Integer.parseInt(p[3])),
                    Integer.parseInt(p[4]),Integer.parseInt(p[5])));
        }return out;
    }
    public static void main(String[] args)throws Exception{
        var rows=StockMushroomWalkNativeTest.rows(args.length>1?args[1]:null);
        var facts=StockFluidFacts.open(Path.of(args[0]));
        var dir=Files.createTempDirectory("stock-mushroom-walk");
        int count=0,grew=0,cap=0,bright=0,overrides=0,fence=0,opposite=0;
        var selected=new HashMap<String,Integer>();
        try{
            for(var row:rows){
                String key=row.kind()+"/"+row.scene()+"/"+(row.grew()?"grown":row.missed()?"missed":"quiet");
                if(selected.merge(key,1,Integer::sum)>1)continue;
                var expected=writes(row);var trace=new ArrayList<Write>();
                var worldRef=new LivePlayWorld[1];var blockRef=new LiveBlockUpdates[1];
                var disk=new Columns(dir.resolve("case-"+count),row);count++;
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
                        trace.add(new Write(new BlockPos(p.x(),p.y(),p.z()),e.block().stateId(),worldRef[0].updateFlags()));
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
                    eq(row.plant(),world.state(AT).orElseThrow());
                    eq(StockMushroomWalkNativeTest.brightness(row),level.light(AT,false));
                    live.tick(AT,random);eq(row.random(),random.snapshot().seed());eq(expected,trace);
                    for(var w:expected)eq(w.state,world.state(w.pos).orElseThrow());
                    sim.checkpoint(0);
                }
                var cold=disk.read(CENTER).orElseThrow().section(0).orElseThrow()
                        .palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow();
                // Check every cell, not only the newly grown mushroom.
                for(int y=0;y<16;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++){
                    int want=StockMushroomWalkNativeTest.cell(row,x,y,z);
                    for(var w:expected)if(w.pos.x()==x&&w.pos.y()==y&&w.pos.z()==z)want=w.state;
                    eq(want,cold.get(x,y,z));
                }
                if(row.grew()){
                    grew++;
                    if(row.scene()==4)overrides++;
                    if(row.scene()==5)fence++;
                    if(row.scene()==2)opposite++;
                }else if(!row.missed()){
                    if(row.scene()==1)cap++;
                    if(row.scene()==3)bright++;
                }
            }
            check(grew>0&&cap==2&&bright==2&&overrides>0&&fence>0&&opposite>0,"missing native branches");
            System.out.println(count+" actual selected dry mushroom ticks, "+grew+" exact flag2 writes, "+cap+" full-density cap, "+bright+
                    " bright refusals, "+overrides+" override writes, "+fence+" center-only fence writes, "+opposite+
                    " opposite-species writes; "+(count*4096)+" exact cold Anvil cells");
        }finally{try(var files=Files.walk(dir)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    private static final class Columns implements TicketedStockChunks.Storage{
        final Path dir;final SavedChunkFeed.Dimension bounds=new SavedChunkFeed.Dimension(0,1,false);final StockMushroomWalkNativeTest.Row row;
        Columns(Path dir,StockMushroomWalkNativeTest.Row row){this.dir=dir;this.row=row;}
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
                if(p.equals(CENTER))for(int y=0;y<16;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++)
                    palette.set(x,y,z,StockMushroomWalkNativeTest.cell(row,x,y,z));
                doc=ChunkNbtDocument.createFull(p,0).withSection(ChunkSectionNbt.create(0)
                        .withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette).withLight(false,new NibbleLayer(p.equals(CENTER)?StockMushroomWalkNativeTest.brightness(row):0)));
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
