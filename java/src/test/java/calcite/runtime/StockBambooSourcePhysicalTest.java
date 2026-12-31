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
import static calcite.runtime.StockBambooSourceNativeTest.eq;

/** Actual held dry bamboo source growth and cold native leaf/age/stage cells. */
public final class StockBambooSourcePhysicalTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final int AIR=0,Y=StockBambooSourceNativeTest.Y;
    private static final BlockPos AT=new BlockPos(8,Y,8);
    private record Write(BlockPos pos,int state,int flags){}
    private static void check(boolean condition,String note){if(!condition)throw new AssertionError(note);}
    private static int initial(StockBambooSourceNativeTest.Row row,int x,int y,int z){
        return x==8&&z==8?StockBambooSourceNativeTest.initial(row,y):AIR;
    }
    private static List<Write> expected(StockBambooSourceNativeTest.Row row){
        var out=new ArrayList<Write>();
        var cells=new HashMap<Integer,Integer>();
        for(String line:row.trace())if(line.startsWith("W\t")){
            String[] p=line.split("\t");int y=Integer.parseInt(p[2]),state=Integer.parseInt(p[4]);
            int before=cells.getOrDefault(y,StockBambooSourceNativeTest.initial(row,y));
            if(before!=state)out.add(new Write(new BlockPos(8,y,8),state,3));
            cells.put(y,state);
            if(y==Y+1&&row.index()==12)
                out.add(new Write(AT,LiveBambooGrowth.DEFAULT,2)); // existing native sapling shape conversion
        }
        return out;
    }
    public static void main(String[] args)throws Exception{
        var rows=StockBambooSourceNativeTest.rows(args.length>1?args[1]:null);
        var facts=StockFluidFacts.open(Path.of(args[0]));
        var dir=Files.createTempDirectory("stock-bamboo-source");
        int count=0,grown=0,quiet=0,writes=0,lower=0,terminal=0,caps=0,stopped=0,saplings=0;
        var known=new HashSet<Integer>();var selected=new HashSet<String>();
        try{
            for(var row:rows){
                // Stable source states for physical comparison. The existing
                // independent bamboo regression covers complex age cascades.
                if(row.index()<6&&row.height()>2&&row.grew())continue;
                boolean primary=row.height()==1&&row.scene()==0;
                boolean extended=row.index()==6&&row.scene()==1&&Arrays.asList(3,11,15,16).contains(row.height());
                boolean skySapling=row.index()==12&&row.scene()==4;
                if(!primary&&!extended&&!skySapling)continue;
                String key=row.index()+"/"+row.height()+"/"+row.scene()+"/"+(row.grew()?row.newTop():0);
                if(!selected.add(key))continue;
                known.add(row.top());
                var want=expected(row);var trace=new ArrayList<Write>();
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
                    var live=new LiveRandomBlockTicks(level,world,fluids,sky);
                    live.environment(p->false,()->12,p->{throw new AssertionError("unexpected push");});
                    sim.bindRandomTicks(()->0,random);sim.tickAt(false,0,0);trace.clear();
                    eq(row.top(),world.state(AT).orElseThrow());
                    eq(row.light(),level.light(AT.offset(0,1,0),false));eq(row.sky(),level.light(AT.offset(0,1,0),true));
                    live.tick(AT,random);eq(row.random(),random.snapshot().seed());
                    if(!want.equals(trace))throw new AssertionError(row+"\n"+want+"\n"+trace);
                    sim.checkpoint(0);
                }
                var doc=disk.read(CENTER).orElseThrow();var edited=new HashMap<BlockPos,Integer>();
                for(var w:want){edited.put(w.pos,w.state);writes++;if(w.pos.y()<Y)lower++;}
                for(int section=0;section<2;section++){
                    var palette=doc.section(section).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow();
                    for(int y=0;y<16;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++){
                        int actualY=y+section*16;var p=new BlockPos(x,actualY,z);
                        eq(edited.getOrDefault(p,initial(row,x,actualY,z)),palette.get(x,y,z));
                    }
                }
                if(row.grew()){
                    grown++;if(row.index()==12)saplings++;if(R.commandText(row.newTop()).contains("stage=1"))stopped++;
                }else{
                    quiet++;if(row.index()<12&&(row.index()&1)==1)terminal++;
                    if(row.height()>=16&&row.trace().size()>1)caps++;
                }
            }
            eq(13,known.size());
            check(grown>0&&lower>0&&terminal>0&&caps>0&&stopped>0&&saplings>0,"missing physical bamboo branch");
            System.out.println(count+" actual selected dry bamboo turns across "+known.size()+" states, "+grown+" growth, "+
                    quiet+" quiet, "+writes+" ordered writes incl "+lower+" lower leaves and existing sapling shape, "+saplings+
                    " saplings, "+stopped+" stopped stage, "+terminal+" terminal no-draw, "+caps+
                    " cap refusals, "+(count*8192)+" exact cold Anvil cells");
        }finally{try(var files=Files.walk(dir)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    private static final class Columns implements TicketedStockChunks.Storage{
        final Path dir;final SavedChunkFeed.Dimension bounds;final StockBambooSourceNativeTest.Row row;
        Columns(Path dir,StockBambooSourceNativeTest.Row row){
            this.dir=dir;this.row=row;this.bounds=new SavedChunkFeed.Dimension(0,2,row.sky()>0);
        }
        Optional<ChunkNbtDocument> read(ChunkPos p)throws IOException{
            try(var f=AnvilRegionFile.openReadOnly(dir,p.regionX(),p.regionZ())){return ChunkNbtDocument.readFrom(f,p);}
            catch(NoSuchFileException e){return Optional.empty();}
        }
        private void write(ChunkNbtDocument doc)throws IOException{
            var p=doc.position();try(var f=AnvilRegionFile.open(dir,p.regionX(),p.regionZ(),true)){doc.writeTo(f,AnvilCompression.DEFLATE,1);}
        }
        public Optional<FreshStockLighting.Full> load(ChunkPos p)throws IOException{
            var doc=read(p).orElse(null);
            if(doc==null){
                doc=ChunkNbtDocument.createFull(p,0);
                for(int y=0;y<2;y++){
                    var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),AIR);
                    if(p.equals(CENTER))for(int ly=0;ly<16;ly++)palette.set(8,ly,8,initial(row,8,y*16+ly,8));
                    var sec=ChunkSectionNbt.create(y).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette)
                            .withLight(false,new NibbleLayer(p.equals(CENTER)?row.light():0));
                    if(row.sky()>0)sec=sec.withLight(true,new NibbleLayer(p.equals(CENTER)?row.sky():15));
                    doc=doc.withSection(sec);
                }
                var tags=new LinkedHashMap<>(doc.tag().children());tags.put("isLightOn",new ByteTag((byte)1));
                doc=doc.withTag(new CompoundTag(tags));write(doc);
            }
            var decoded=SavedChunkFeed.decodeStock(doc,bounds);
            return Optional.of(new FreshStockLighting.Full(decoded.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean ok)throws IOException{
            check(ok.get()&&Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()),"physical compare-and-save");write(after);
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
