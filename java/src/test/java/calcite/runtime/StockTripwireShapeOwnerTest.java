package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.game.FlowingFluid.Direction;
import calcite.game.MovementShapeCatalog;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Actual held Anvil chunks, neighbor notifications, shape-only publications and cold reopen. */
public final class StockTripwireShapeOwnerTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final String[] SIDES={"north","south","west","east"};
    private static final int[] WIRE=new int[128],HOOK=new int[16];
    private static final Map<BlockPos,Integer> INITIAL=new HashMap<>();
    private static final int STONE=state("stone"),AIR=state("air");
    static {
        for(int n=0;n<128;n++)
            WIRE[n]=state("tripwire","north",bit(n,0),"south",bit(n,1),"west",bit(n,2),"east",bit(n,3),
                "attached",bit(n,4),"powered",bit(n,5),"disarmed",bit(n,6));
        for(int n=0;n<16;n++)HOOK[n]=state("tripwire_hook","facing",SIDES[n&3],"attached",bit(n,2),"powered",bit(n,3));
        for(int i=0;i<8;i++)INITIAL.put(pos(i),WIRE[i<<4]);
    }
    private static String bit(int n,int bit){return Boolean.toString((n&(1<<bit))!=0);}
    private static int state(String id,String... kv){
        var props=new HashMap<String,Tag>();for(int i=0;i<kv.length;i+=2)props.put(kv[i],new StringTag(kv[i+1]));
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+id),"properties",new CompoundTag(props))));
    }
    private static BlockPos pos(int i){return new BlockPos(3+6*(i%2),6,2+3*(i/2));}
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private record Edit(BlockPos pos,int state,int flags){}
    private static void expect(LivePlayWorld w,BlockPos p,int s){check(w.state(p).orElseThrow()==s,"state "+p);}
    private static int matrix(){
        check(Arrays.stream(WIRE).distinct().count()==128&&Arrays.stream(HOOK).distinct().count()==16,"pinned state domains");
        int cases=0;
        for(int w=0;w<128;w++){
            check(StockTripwireShape.handles(WIRE[w]),"known wire");
            for(int d=0;d<6;d++)for(int b=0;b<146;b++){
                int neighbor=b<128?WIRE[b]:b<144?HOOK[b-128]:b==144?STONE:AIR;
                int index=w;
                if(d>=2){
                    int mask=1<<(d-2);
                    boolean connect=b<128||(b<144&&((b-128)&3)==((d-2)^1));
                    index=connect?w|mask:w&~mask;
                }
                check(StockTripwireShape.updated(WIRE[w],d,neighbor)==WIRE[index],"wire "+w+" direction "+d+" neighbor "+b);
                cases++;
            }
            check(StockTripwireShape.updated(WIRE[w],2,-1)==WIRE[w],"unavailable neighbor retained");
        }
        for(int s:HOOK)check(!StockTripwireShape.handles(s),"hook not a wire");
        return cases;
    }
    public static void main(String[] args)throws Exception{
        int cases=matrix();var dir=Files.createTempDirectory("stock-tripwire-shape");var disk=new Columns(dir);
        var savedNeighbors=new int[8];var seed=new java.util.Random(0);
        try{
            for(int pass=0;pass<2;pass++){
                var bref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];var edits=new ArrayList<Edit>();
                try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,()->0L,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                            new TicketedStockSimulation.Hooks(){
                                public void block(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError("block tick");}
                                public void fluid(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError("fluid tick");}
                                public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long t)throws IOException{wref[0].saveTicks(p,q,t,TICKS);}
                            },()->0L)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new Ticket(Type.FORCED,31))));
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var world=new LivePlayWorld(level,false,e->{
                        if(e.block()==null)return;
                        var p=calcite.world.BlockPos.unpack(e.block().packedPosition());
                        edits.add(new Edit(new BlockPos(p.x(),p.y(),p.z()),e.block().stateId(),wref[0].updateFlags()));
                        bref[0].changed(e,wref[0].updateFlags());
                    });wref[0]=world;world.bind(sim);
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("drops");}
                        public void event(BlockPos p,int id,int data){throw new AssertionError("event");}
                        public void sound(BlockPos p,String id){throw new AssertionError("sound");}
                        public void blockChanged(BlockPos p){throw new AssertionError("fluid edit");}
                    },seed,1,2,false,false,false);
                    bref[0]=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,128);
                    sim.bindRandomTicks(()->0,seed);sim.tickAt(false,0,0);
                    for(int i=0;i<8;i++){
                        var center=pos(i);int side=i%4,base=i<<4,unlinked=WIRE[base],linked=WIRE[base|1<<side];
                        var neighbor=Direction.values()[2+side].move(center);
                        if(pass==1){expect(world,center,linked);expect(world,neighbor,savedNeighbors[i]);continue;}
                        expect(world,center,unlinked);
                        for(int d:new int[]{1,-1}){var vertical=center.offset(0,d,0);edits.clear();world.replace(vertical,STONE,3);
                            check(edits.equals(List.of(new Edit(vertical,STONE,3))),"vertical untouched");}
                        int wrong=HOOK[side],right=HOOK[(side^1)|12];
                        edits.clear();world.replace(neighbor,wrong,3);
                        check(edits.equals(List.of(new Edit(neighbor,wrong,3))),"hook pointing away");
                        edits.clear();world.replace(neighbor,right,3);
                        check(edits.equals(List.of(new Edit(neighbor,right,3),new Edit(center,linked,2))),"hook facing back");
                        edits.clear();world.replace(neighbor,STONE,3);
                        check(edits.equals(List.of(new Edit(neighbor,STONE,3),new Edit(center,unlinked,2))),"disconnect");
                        edits.clear();
                        if(i<4){
                            int opposite=1<<(side^1);savedNeighbors[i]=WIRE[opposite];
                            world.replace(neighbor,WIRE[0],3);
                            check(edits.equals(List.of(new Edit(neighbor,WIRE[0],3),new Edit(center,linked,2),
                                    new Edit(neighbor,WIRE[opposite],2))),"reciprocal shape order "+edits);
                        }else{
                            savedNeighbors[i]=right;world.replace(neighbor,right,3);
                            check(edits.equals(List.of(new Edit(neighbor,right,3),new Edit(center,linked,2))),"restored hook");
                        }
                        expect(world,center,linked);expect(world,neighbor,savedNeighbors[i]);
                    }
                }
                var saved=TICKS.read(CENTER,disk.read(CENTER).orElseThrow().tag());
                check(saved.blocks().isEmpty()&&saved.fluids().isEmpty(),"no pending tick from geometry");
            }
        }finally{try(var fs=Files.walk(dir)){for(var f:fs.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
        System.out.println(cases+" source-rule rows; eight live wires across all four sides, reciprocal flags2 updates and cold Anvil reopen");
    }
    private static final class Columns implements TicketedStockChunks.Storage {
        private final Path dir;
        Columns(Path dir){this.dir=dir;}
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
                doc=ChunkNbtDocument.createFull(p,0);
                for(int y=0;y<2;y++){
                    var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
                    if(p.equals(CENTER)&&y==0)INITIAL.forEach((at,s)->palette.set(at.x(),at.y(),at.z(),s));
                    doc=doc.withSection(ChunkSectionNbt.create(y).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette));
                }
                var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));
                doc=doc.withTag(new CompoundTag(f));write(doc);
            }
            var decoded=SavedChunkFeed.decodeStock(doc,BOUNDS);
            return Optional.of(new FreshStockLighting.Full(decoded.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean ok)throws IOException{
            check(ok.get()&&Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()),"physical owner compare and save");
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
