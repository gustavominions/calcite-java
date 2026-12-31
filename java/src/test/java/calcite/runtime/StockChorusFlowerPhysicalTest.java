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

/** Actual dry selected chorus growth and cold state/event proof; no generation feature. */
public final class StockChorusFlowerPhysicalTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final int AIR=0,STABLE_PLANT=StockChorusFlowerNativeTest.s("chorus_plant[down=true,up=true]");
    private static void check(boolean condition,String note){if(!condition)throw new AssertionError(note);}
    private static void eq(Object a,Object b){StockChorusFlowerNativeTest.eq(a,b);}
    private static int physicalCell(StockChorusFlowerNativeTest.Row row,int x,int y,int z){
        int state=StockChorusFlowerNativeTest.cell(row,x,y,z);
        // Initial pillar stems are already joined to their vertical neighbors.
        // The growth source only reads their block type; this avoids unrelated
        // normalization of pre-existing stem connection properties.
        return state==StockChorusFlowerNativeTest.PLANT?STABLE_PLANT:state;
    }
    private static List<String> expected(StockChorusFlowerNativeTest.Row row){
        var result=new ArrayList<String>();String root=null;
        var p=new BlockPos(8,row.y(),8);
        for(String line:row.trace()){
            if(line.startsWith("W\t")){
                result.add(line);
                if(StockChorusFlowerNativeTest.pos(line).equals(p))root=line;
                else if(row.outcome().equals("vertical")){
                    // The actual native shape owner on the root updates its UP
                    // property when the newly grown tip is placed.
                    check(root!=null,"native vertical root precedes tip");
                    int plant=Integer.parseInt(root.split("\t")[4]);
                    String text=R.commandText(plant);
                    check(text.contains("up=false"),"unconnected root before tip");
                    int joined=StockChorusFlowerNativeTest.s(text.replace("up=false","up=true"));
                    result.add(StockChorusFlowerNativeTest.at("W",p)+"\t"+joined+"\t2");
                }
            }else if(line.startsWith("E\t"))result.add(line);
        }
        return result;
    }
    public static void main(String[] args)throws Exception{
        var rows=StockChorusFlowerNativeTest.rows(args.length>1?args[1]:null);
        var facts=StockFluidFacts.open(Path.of(args[0]));
        var dir=Files.createTempDirectory("stock-chorus-flower");
        int count=0,writes=0,events=0,vertical=0,branches=0,dead=0,quiet=0;
        var selected=new HashMap<String,Integer>();
        try{
            for(var row:rows){
                // Stable ordinary end-stone pillars; exclude synthetic detached
                // or unsupported base scenes from the physical owner.
                if(row.scene()==6||row.scene()==7)continue;
                String key=row.scene()+"/"+row.outcome()+"/"+(row.age()==5?"mature":"other");
                if(selected.merge(key,1,Integer::sum)>1)continue;
                var expected=expected(row);var trace=new ArrayList<String>();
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
                        trace.add(StockChorusFlowerNativeTest.at("W",new BlockPos(p.x(),p.y(),p.z()))+
                                "\t"+e.block().stateId()+"\t"+worldRef[0].updateFlags());
                        blockRef[0].changed(e,worldRef[0].updateFlags());
                    });worldRef[0]=world;world.bind(sim);
                    var random=new StockLevelRandom(row.seed());
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),facts,new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int s){throw new AssertionError("unexpected drop");}
                        public void event(BlockPos p,int id,int data){trace.add(StockChorusFlowerNativeTest.at("E",p)+"\t"+id+"\t"+data);}
                        public void sound(BlockPos p,String id){throw new AssertionError("unexpected sound");}
                        public void blockChanged(BlockPos p){}
                    },random,1,2,false,false,false);
                    var blocks=new LiveBlockUpdates(world,name->R.blockStates().decode(new StringTag(name)),fluids,512);blockRef[0]=blocks;
                    var live=new LiveRandomBlockTicks(level,world,fluids,false);
                    sim.bindRandomTicks(()->0,random);sim.tickAt(false,0,0);trace.clear();
                    var at=new BlockPos(8,row.y(),8);
                    eq(row.flower(),world.state(at).orElseThrow());
                    live.tick(at,random);eq(row.random(),random.snapshot().seed());
                    if(!expected.equals(trace))throw new AssertionError(row+"\n"+expected+"\n"+trace);
                    sim.checkpoint(0);
                }
                var cold=disk.read(CENTER).orElseThrow().section(0).orElseThrow()
                        .palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow();
                var finalEdits=new HashMap<BlockPos,Integer>();
                for(String line:expected)if(line.startsWith("W\t")){
                    writes++;finalEdits.put(StockChorusFlowerNativeTest.pos(line),Integer.parseInt(line.split("\t")[4]));
                }else events++;
                for(int y=0;y<16;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++){
                    int want=finalEdits.getOrDefault(new BlockPos(x,y,z),physicalCell(row,x,y,z));
                    eq(want,cold.get(x,y,z));
                }
                switch(row.outcome()){
                    case "vertical"->vertical++;case "branch"->branches++;case "dead"->dead++;case "quiet"->quiet++;
                    default->throw new AssertionError(row);
                }
            }
            check(vertical>0&&branches>0&&dead>0&&quiet>0,"missing physical positive and quiet source branches");
            System.out.println(count+" actual selected dry chorus ticks, "+vertical+" vertical, "+branches+" branch, "+dead+
                    " dead, "+quiet+" quiet; "+writes+" ordered flags2 writes incl native root shape, "+events+" ordered level events and "+
                    (count*4096)+" exact cold Anvil cells");
        }finally{try(var files=Files.walk(dir)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    private static final class Columns implements TicketedStockChunks.Storage{
        final Path dir;final SavedChunkFeed.Dimension bounds=new SavedChunkFeed.Dimension(0,1,false);final StockChorusFlowerNativeTest.Row row;
        Columns(Path dir,StockChorusFlowerNativeTest.Row row){this.dir=dir;this.row=row;}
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
                    palette.set(x,y,z,physicalCell(row,x,y,z));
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
