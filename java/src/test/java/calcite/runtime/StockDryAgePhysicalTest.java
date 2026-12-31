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
import static calcite.runtime.StockDryAgeNativeTest.eq;

/** Actual stock held ordinary age projections and berry feedback, with cold cells. */
public final class StockDryAgePhysicalTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final BlockPos AT=new BlockPos(8,8,8);
    private static final int AIR=0,DIRT=StockDryAgeNativeTest.s("dirt"),
            SOUL=StockDryAgeNativeTest.s("soul_sand"),JUNGLE=StockDryAgeNativeTest.s("jungle_log");
    private static final int[] X={8,9,8,7},Z={7,8,9,8};
    private static void check(boolean condition,String note){if(!condition)throw new AssertionError(note);}
    private static int initial(StockDryAgeNativeTest.Row row,int x,int y,int z){
        if(x==8&&y==8&&z==8)return row.state();
        if(x==8&&y==7&&z==8&&row.kind()!=2)return row.kind()==0?DIRT:SOUL;
        if(row.kind()==2&&x==X[row.side()]&&z==Z[row.side()]&&y==8)return JUNGLE;
        return AIR;
    }
    public static void main(String[] args)throws Exception{
        var rows=StockDryAgeNativeTest.rows(args.length>1?args[1]:null);
        var facts=StockFluidFacts.open(Path.of(args[0]));
        var dir=Files.createTempDirectory("stock-dry-age");
        int count=0,grown=0,events=0,quiet=0,draws=0;
        var known=new HashSet<Integer>();var selected=new HashSet<String>();
        int[] writes=new int[3];
        try{
            for(var row:rows){
                // Select all dry age states, both real outcomes when present,
                // and actual saved no-sky, block-bright and undarkened sky for berries.
                if(row.kind()==0){
                    if(row.sky()!=0&&row.sky()!=15||row.light()!=0&&row.light()!=9||row.sky()==15&&row.light()!=0)continue;
                }else if(row.sky()!=0||row.light()!=0)continue;
                String key=row.state()+"/"+row.grown()+"/"+row.sky()+"/"+row.light();
                if(!selected.add(key))continue;
                known.add(row.state());
                var wanted=row.trace().stream().filter(line->line.startsWith("W\t")||line.startsWith("E\t")).toList();
                var trace=new ArrayList<String>();
                var worldRef=new LivePlayWorld[1];var blockRef=new LiveBlockUpdates[1];
                var disk=new Columns(dir.resolve("case-"+count),row);count++;
                boolean sky=row.sky()>0;
                try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("unexpected generation");},
                            new Immediate(),sky,TICKS,()->0L,disk.bounds);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),new TicketedStockSimulation.Hooks(){
                        public void block(ScheduledBlockTicks.Owned t){}
                        public void fluid(ScheduledBlockTicks.Owned t){}
                        public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long time)throws IOException{worldRef[0].saveTicks(p,q,time,TICKS);}
                    })){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new Ticket(Type.FORCED,31))));
                    for(var p:level.fullDemand()){level.startWork(p,true);level.startWork(p,false);}
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var world=new LivePlayWorld(level,sky,e->{
                        var p=calcite.world.BlockPos.unpack(e.block().packedPosition());
                        trace.add("W\t"+p.x()+"\t"+p.y()+"\t"+p.z()+"\t"+e.block().stateId()+"\t"+worldRef[0].updateFlags());
                        blockRef[0].changed(e,worldRef[0].updateFlags());
                    });worldRef[0]=world;world.bind(sim);
                    var random=new StockLevelRandom(row.seed());
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),facts,new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int s){throw new AssertionError("unexpected drop");}
                        public void event(BlockPos p,int id,int data){throw new AssertionError("unexpected event");}
                        public void sound(BlockPos p,String id){throw new AssertionError("unexpected sound");}
                        public void blockChanged(BlockPos p){}
                        public void gameEvent(BlockPos p,String event,int state){trace.add("E\t"+p.x()+"\t"+p.y()+"\t"+p.z()+"\t"+event+"\t"+state);}
                    },random,1,2,false,false,false);
                    var blocks=new LiveBlockUpdates(world,name->R.blockStates().decode(new StringTag(name)),fluids,512);blockRef[0]=blocks;
                    var live=new LiveRandomBlockTicks(level,world,fluids,sky);
                    live.environment(p->false,()->12,p->{throw new AssertionError("unexpected push");});
                    sim.bindRandomTicks(()->0,random);sim.tickAt(false,0,0);trace.clear();
                    eq(row.state(),world.state(AT).orElseThrow());
                    eq(row.light(),level.light(AT.offset(0,1,0),false));
                    eq(row.sky(),level.light(AT.offset(0,1,0),true));
                    live.tick(AT,random);eq(row.random(),random.snapshot().seed());eq(wanted,trace);
                    eq(row.grown(),world.state(AT).orElseThrow());
                    sim.checkpoint(0);
                }
                var cold=disk.read(CENTER).orElseThrow().section(0).orElseThrow()
                        .palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow();
                for(int y=0;y<16;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++)
                    eq(x==8&&y==8&&z==8?row.grown():initial(row,x,y,z),cold.get(x,y,z));
                if(row.grown()!=row.state()){grown++;writes[row.kind()]++;if(row.kind()==0)events++;}else quiet++;
                draws+=row.trace().stream().filter(line->line.startsWith("D\t")).count();
            }
            eq(20,known.size());check(Arrays.stream(writes).allMatch(n->n>0)&&events>0,"missing dry age physical branch");
            System.out.println(count+" actual selected dry stock age ticks across "+known.size()+" states, "+grown+
                    " exact flags2 writes "+Arrays.toString(writes)+", "+events+" ordered berry events, "+quiet+" quiet turns, "+
                    draws+" exact RNG draws and "+(count*4096)+" cold Anvil cells");
        }finally{try(var files=Files.walk(dir)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    private static final class Columns implements TicketedStockChunks.Storage{
        final Path dir;final SavedChunkFeed.Dimension bounds;final StockDryAgeNativeTest.Row row;
        Columns(Path dir,StockDryAgeNativeTest.Row row){this.dir=dir;this.row=row;this.bounds=new SavedChunkFeed.Dimension(0,1,row.sky()>0);}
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
                    palette.set(x,y,z,initial(row,x,y,z));
                var section=ChunkSectionNbt.create(0)
                        .withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette).withLight(false,new NibbleLayer(p.equals(CENTER)?row.light():0));
                if(row.sky()>0)section=section.withLight(true,new NibbleLayer(p.equals(CENTER)?row.sky():15));
                doc=ChunkNbtDocument.createFull(p,0).withSection(section);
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
