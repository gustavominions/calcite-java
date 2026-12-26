package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.game.MovementShapeCatalog;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.random.RandomGenerator;

/** Stock floor and wall torch support, current drain guard, and burnout history. */
public final class StockTorchBurnoutTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final String DIM="minecraft:overworld";

    private static final BlockPos A=new BlockPos(4,6,4),B=new BlockPos(10,6,4),
            SOURCE_A=A.offset(0,-1,0),SOURCE_B=B.offset(-1,0,0),IRRELEVANT=B.offset(0,-1,0);
    private static int state(String id,String... kv){
        var props=new HashMap<String,Tag>();for(int i=0;i<kv.length;i+=2)props.put(kv[i],new StringTag(kv[i+1]));
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+id),"properties",new CompoundTag(props))));
    }
    private static int torch(boolean lit){return state("redstone_torch","lit",""+lit);}
    private static int wall(boolean lit){return state("redstone_wall_torch","facing","east","lit",""+lit);}
    private static final int TORCH_KIND=state("redstone_torch"),WALL_KIND=state("redstone_wall_torch"),
            STONE=state("stone"),POWER=state("redstone_block");
    private static final Map<BlockPos,Integer> INITIAL=Map.of(A,torch(true),B,wall(true),SOURCE_A,STONE,SOURCE_B,STONE,IRRELEVANT,STONE);
    private record Edit(BlockPos pos,int flags,int state,long when){}
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static void expect(LivePlayWorld w,BlockPos p,int s){
        check(w.state(p).orElseThrow()==s,"actual state "+p+": "+R.commandText(w.state(p).orElseThrow())+" expected "+R.commandText(s));
    }
    private static byte[] burnoutPacket()throws IOException{
        var bytes=new ByteArrayOutputStream();var out=new DataOutputStream(bytes);
        out.writeByte(48);out.writeInt(1502);
        out.writeLong(((long)A.x()<<38)|((long)A.z()<<12)|A.y());out.writeInt(0);out.writeBoolean(false);
        return bytes.toByteArray();
    }
    public static void main(String[] args)throws Exception{
        var dir=Files.createTempDirectory("stock-torch-burnout");var disk=new Columns(dir);var age=new AtomicLong();
        var edits=new ArrayList<Edit>();var dueChecks=new AtomicInteger();var events=new ArrayList<Long>();
        try{
            for(int pass=0;pass<2;pass++){
                var bref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];var sref=new TicketedStockSimulation[1];
                var pubs=new LiveBlockPublications();
                try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                            new TicketedStockSimulation.Hooks(){
                                public void block(calcite.game.ScheduledBlockTicks.Owned t){
                                    if(age.get()==2){
                                        var selected=t.tick().position();
                                        check(!sref[0].willBlockTickThisTick(t.tick().kind(),selected),"current removed from remaining set");
                                        if(selected.equals(A)){
                                            check(sref[0].willBlockTickThisTick(WALL_KIND,B),"later collected wall tick still due this turn");
                                            check(!sref[0].hasBlockTick(WALL_KIND,B),"already collected is not a future queued tick");
                                        }else{
                                            check(selected.equals(B)&&!sref[0].willBlockTickThisTick(TORCH_KIND,A),"earlier collected not remaining");
                                        }
                                        dueChecks.incrementAndGet();
                                    }
                                    bref[0].tick(t.tick().kind(),t.tick().position());
                                }
                                public void fluid(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError("fluid");}
                                public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long t)throws IOException{wref[0].saveTicks(p,q,t,TICKS);}
                            },age::get)){
                    sref[0]=sim;
                    level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new Ticket(Type.FORCED,31))));
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var world=new LivePlayWorld(level,false,e->{
                        if(e.block()==null)return;
                        var q=calcite.world.BlockPos.unpack(e.block().packedPosition());var pos=new BlockPos(q.x(),q.y(),q.z());
                        if(pos.equals(A)||pos.equals(B))edits.add(new Edit(pos,wref[0].updateFlags(),e.block().stateId(),age.get()));
                        bref[0].changed(e,wref[0].updateFlags());
                    });wref[0]=world;world.bind(sim);
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}
                        public void event(BlockPos p,int id,int data){
                            check(p.equals(A)&&id==1502&&data==0,"actual stock torch burnout only");
                            check(edits.getLast().equals(new Edit(A,3,torch(false),age.get())),"off state before burnout event");
                            events.add(age.get());pubs.levelEvent(DIM,p,id,data);
                        }
                        public void sound(BlockPos p,String id){throw new AssertionError("unexpected torch sound");}
                        public void blockChanged(BlockPos p){throw new AssertionError();}
                    },new RandomGenerator(){public long nextLong(){throw new AssertionError("no level draw");}},1,2,false,false,false);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);bref[0]=blocks;
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    if(pass==0){
                        expect(world,A,torch(true));expect(world,B,wall(true));
                        check(world.replace(IRRELEVANT,POWER,3).isPresent(),"below wall torch irrelevant");
                        check(!world.hasBlockTick(WALL_KIND,B),"wall torch does not sample below");
                        check(world.replace(IRRELEVANT,STONE,3).isPresent(),"stable neighbor removal");
                        check(!world.hasBlockTick(WALL_KIND,B),"stable neighbor not scheduled");
                        for(int cycle=0;cycle<7;cycle++){
                            int now=cycle*4;check(age.get()==now,"cycle time");
                            check(world.replace(SOURCE_A,POWER,3).isPresent()&&world.replace(SOURCE_B,POWER,3).isPresent(),"real support power");
                            check(world.hasBlockTick(TORCH_KIND,A)&&world.hasBlockTick(WALL_KIND,B),"native two-turn checks");
                            check(!world.willBlockTickThisTick(TORCH_KIND,A),"future scheduled not in current drain");
                            age.set(now+1);sim.tickAt(true,age.get(),0);expect(world,A,torch(true));expect(world,B,wall(true));
                            age.set(now+2);sim.tickAt(true,age.get(),0);expect(world,A,torch(false));expect(world,B,wall(false));
                            check(events.isEmpty(),"fewer than eight toggles");
                            check(world.replace(SOURCE_A,STONE,3).isPresent()&&world.replace(SOURCE_B,STONE,3).isPresent(),"remove actual support power");
                            age.set(now+4);sim.tickAt(true,age.get(),0);expect(world,A,torch(true));expect(world,B,wall(true));
                        }
                        check(dueChecks.get()==2,"native remaining-drain membership");
                        age.set(60);sim.tickAt(true,age.get(),0);
                        check(world.replace(SOURCE_A,POWER,3).isPresent(),"eighth floor support pulse");
                        age.set(61);sim.tickAt(true,age.get(),0);
                        check(world.replace(SOURCE_B,POWER,3).isPresent(),"eighth wall support pulse");
                        age.set(62);sim.tickAt(true,age.get(),0);
                        expect(world,A,torch(false));expect(world,B,wall(true));check(events.equals(List.of(62L)),"age 60 toggle retained");
                        check(world.hasBlockTick(TORCH_KIND,A),"160-tick burnout retry");
                        check(world.replace(SOURCE_A,STONE,3).isPresent(),"burned support release");
                        age.set(63);sim.tickAt(true,age.get(),0);
                        expect(world,B,wall(false));check(events.equals(List.of(62L)),"age 61 toggle discarded");
                        check(world.replace(SOURCE_B,STONE,3).isPresent(),"ordinary wall support release");
                        var rows=pubs.drain();
                        check(rows.size()==1&&rows.getFirst().radius()==64&&rows.getFirst().except()==-1
                                &&rows.getFirst().dimension().equals(DIM)&&Arrays.equals(rows.getFirst().body(),burnoutPacket()),"exact native burnout event");
                    }else{
                        expect(world,A,torch(false));expect(world,B,wall(false));
                        check(world.hasBlockTick(TORCH_KIND,A)&&world.hasBlockTick(WALL_KIND,B),"physical retry queues");
                        age.set(64);sim.tickAt(true,age.get(),0);expect(world,A,torch(false));expect(world,B,wall(false));
                        age.set(65);sim.tickAt(true,age.get(),0);expect(world,A,torch(false));expect(world,B,wall(true));
                        age.set(221);sim.tickAt(true,age.get(),0);expect(world,A,torch(false));
                        age.set(222);sim.tickAt(true,age.get(),0);expect(world,A,torch(true));
                        check(pubs.drain().isEmpty()&&events.equals(List.of(62L)),"ordinary relight silent");
                    }
                }
                var saved=TICKS.read(CENTER,disk.read(CENTER).orElseThrow().tag());
                var expected=pass==0?List.of(new calcite.game.ScheduledBlockTicks.Saved(TORCH_KIND,A,159,0),
                        new calcite.game.ScheduledBlockTicks.Saved(WALL_KIND,B,2,0)):List.of();
                check(saved.blocks().equals(expected)&&saved.fluids().isEmpty(),"physical scheduler delays "+saved);
            }
            var expected=new ArrayList<Edit>();
            for(int i=0;i<7;i++){
                expected.add(new Edit(A,3,torch(false),i*4+2));expected.add(new Edit(B,3,wall(false),i*4+2));
                expected.add(new Edit(A,3,torch(true),i*4+4));expected.add(new Edit(B,3,wall(true),i*4+4));
            }
            expected.add(new Edit(A,3,torch(false),62));expected.add(new Edit(B,3,wall(false),63));
            expected.add(new Edit(B,3,wall(true),65));expected.add(new Edit(A,3,torch(true),222));
            check(edits.equals(expected),"32 ordered native torch edits "+edits);
        }finally{try(var fs=Files.walk(dir)){for(var f:fs.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
        System.out.println("floor/wall torches: 32 exact flags3/time edges, stable wall support guard, actual remaining drain membership, strict age60/61 burnout, exact 1502 packet, physical 160/2-turn retries across Anvil reopen");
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
