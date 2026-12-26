package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.AuthoritativeMovement;
import calcite.game.AuthoritativeMovement.Mode;
import calcite.game.Vec3;
import calcite.game.PlayDiggingBinding;
import calcite.game.PlayerBlockUse;
import calcite.wire.PlayBlockUsePackets;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.game.FlowingFluid.Direction;
import calcite.game.MovementShapeCatalog;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.random.RandomGenerator;


/** Manual daylight inversion using the already bound stock clock and actual sky light. */
public final class StockDaylightInversionTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,true);
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final BlockPos A=new BlockPos(4,6,4),B=new BlockPos(10,6,4),C=new BlockPos(4,6,10),
            LAMP_A=A.offset(1,0,0),LAMP_B=B.offset(1,0,0),NO_ENTITY=new BlockPos(13,6,10);
    private static int state(String id,String... kv){
        var props=new HashMap<String,Tag>();for(int i=0;i<kv.length;i+=2)props.put(kv[i],new StringTag(kv[i+1]));
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+id),"properties",new CompoundTag(props))));
    }
    private static int detector(int signal,boolean inverted){return state("daylight_detector","power",""+signal,"inverted",""+inverted);}
    private static int lamp(boolean on){return state("redstone_lamp","lit",""+on);}
    private static final int LAMP_KIND=state("redstone_lamp");
    private static final Map<BlockPos,Integer> INITIAL=Map.of(A,detector(15,false),B,detector(0,true),C,detector(0,false),
            LAMP_A,lamp(true),LAMP_B,lamp(false),NO_ENTITY,detector(5,false));
    private static CompoundTag row(BlockPos p){
        return new CompoundTag(Map.of("id",new StringTag("minecraft:daylight_detector"),
                "x",new IntTag(p.x()),"y",new IntTag(p.y()),"z",new IntTag(p.z())));
    }
    private static final ListTag ROWS=new ListTag(10,List.of(row(A),row(B),row(C)));
    private record Edit(BlockPos pos,int flags,int state){}
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static void expect(LivePlayWorld w,BlockPos p,int s){
        check(w.state(p).orElseThrow()==s,"state "+p+": "+w.state(p).orElseThrow()+" expected "+s);
    }
    private static AuthoritativeMovement.Snapshot motion(BlockPos p,Mode mode){
        var at=new Vec3(p.x()+.5,p.y(),p.z()-.5);var zero=new Vec3(0,0,0);
        var physics=new AuthoritativeMovement.Physics(at,zero,true,false,false,false,null,false);
        return new AuthoritativeMovement.Snapshot(physics,new AuthoritativeMovement.Angles(0,0),
                new AuthoritativeMovement.Profile(mode,AuthoritativeMovement.Abilities.SURVIVAL,
                        AuthoritativeMovement.Posture.ON_FOOT,AuthoritativeMovement.Body.PLAYER),
                at,at,zero,0,0,0,false,0,true,false);
    }
    private static void use(LiveBlockUseIngress input,BlockPos p,int seq)throws IOException{
        input.receive(PlayBlockUsePackets.write(new PlayBlockUsePackets.UseItemOn(0,p.pack(),
                PlayerBlockUse.Face.UP.ordinal(),.5f,.125f,.5f,false,false,seq)),ignored->{},CENTER::equals);
        var acks=new ArrayList<byte[]>();input.beginTick(acks::add);
        check(acks.size()==1&&Arrays.equals(acks.getFirst(),PlayDiggingBinding.ack(seq)),"sequence acknowledged "+seq);
    }
    public static void main(String[] args)throws Exception{
        var dir=Files.createTempDirectory("stock-daylight-inversion");var disk=new Columns(dir);var age=new AtomicLong(19);
        var darkness=new AtomicInteger();var darkReads=new AtomicInteger();var angleReads=new AtomicInteger();
        var angle=new AtomicReference<Float>(0f);var edits=new ArrayList<Edit>();
        try{
            for(int pass=0;pass<2;pass++){
                var bref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];
                try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),true,TICKS,age::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                            new TicketedStockSimulation.Hooks(){
                                public void block(calcite.game.ScheduledBlockTicks.Owned t){bref[0].tick(t.tick().kind(),t.tick().position());}
                                public void fluid(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError("fluid");}
                                public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long t)throws IOException{wref[0].saveTicks(p,q,t,TICKS);}
                            },age::get)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new Ticket(Type.FORCED,31))));
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var world=new LivePlayWorld(level,true,e->{
                        if(e.block()==null)return;
                        var q=calcite.world.BlockPos.unpack(e.block().packedPosition());
                        edits.add(new Edit(new BlockPos(q.x(),q.y(),q.z()),wref[0].updateFlags(),e.block().stateId()));
                        bref[0].changed(e,wref[0].updateFlags());
                    });wref[0]=world;world.bind(sim);
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}
                        public void event(BlockPos p,int id,int data){throw new AssertionError("unsupported generic event");}
                        public void sound(BlockPos p,String id){throw new AssertionError("no switch sound");}
                        public void blockChanged(BlockPos p){throw new AssertionError();}
                    },new RandomGenerator(){public long nextLong(){throw new AssertionError("daylight needs no RNG");}},1,2,false,false,false);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);bref[0]=blocks;
                    var daylight=new LiveDaylightDetectors(level,world,blocks,()->{
                        check(edits.getLast().flags==2,"first persisted inversion before clock read");
                        darkReads.incrementAndGet();return darkness.get();
                    },()->{
                        check(edits.getLast().flags==2,"inversion before sun sample");
                        angleReads.incrementAndGet();return angle.get();
                    });
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    check(level.blocksTicking(CENTER),"held ticking owner");
                    for(var p:List.of(A,B,C))check(level.light(p,true)==15,"actual sky nibble "+p);
                    var protection=new AtomicBoolean(true);var sneaking=new AtomicBoolean();var motion=new AtomicReference<>(motion(A,Mode.SURVIVAL));
                    var inventory=new StockPlayInventoryOwner(null,0,()->true);
                    var input=new LiveBlockUseIngress(world,blocks,inventory,motion::get,sneaking::get,0,32,
                            p->true,p->protection.get(),box->true,hand->{},null,false,MovementShapeCatalog.builtin(),new UUID(0,73));
                    input.withPlayerEntity(73);int seq=1;
                    if(pass==0){
                        // Even an otherwise legitimate click cannot invent a clock source.
                        protection.set(false);use(input,A,seq++);
                        blocks.daylight(daylight);protection.set(true);use(input,A,seq++);protection.set(false);
                        motion.set(motion(A,Mode.ADVENTURE));use(input,A,seq++);
                        motion.set(motion(A,Mode.SPECTATOR));use(input,A,seq++);
                        motion.set(motion(A,Mode.SURVIVAL));
                        var paper=new Stack(StockItemData.id("minecraft:paper"),1,List.of());inventory.inventory().setMenuSlot(36,paper);
                        sneaking.set(true);use(input,A,seq++);sneaking.set(false);
                        check(paper.equals(inventory.held()),"suppressed item kept");inventory.inventory().setMenuSlot(36,null);
                        motion.set(motion(NO_ENTITY,Mode.SURVIVAL));use(input,NO_ENTITY,seq++);
                        check(edits.isEmpty()&&darkReads.get()==0&&angleReads.get()==0,"six real refusals without samples");
                        motion.set(motion(A,Mode.SURVIVAL));use(input,A,seq++);
                        expect(world,A,detector(0,true));expect(world,LAMP_A,lamp(true));
                        check(world.hasBlockTick(LAMP_KIND,LAMP_A),"weak redstone release scheduled");
                        motion.set(motion(B,Mode.CREATIVE));use(input,B,seq++);
                        expect(world,B,detector(15,false));expect(world,LAMP_B,lamp(true));
                        motion.set(motion(C,Mode.SURVIVAL));use(input,C,seq++);
                        expect(world,C,detector(0,true)); // Equal signal: only flags 2.
                        check(darkReads.get()==3&&angleReads.get()==3,"fresh observation per operation");
                        age.set(22);sim.tickAt(true,age.get(),0);expect(world,LAMP_A,lamp(true));
                        age.set(23);sim.tickAt(true,age.get(),0);expect(world,LAMP_A,lamp(false));
                    }else{
                        blocks.daylight(daylight);protection.set(false);
                        expect(world,A,detector(0,true));expect(world,B,detector(15,false));expect(world,C,detector(0,true));
                        expect(world,LAMP_A,lamp(false));expect(world,LAMP_B,lamp(true));
                        darkness.set(4);angle.set(90f);
                        use(input,A,seq++);expect(world,A,detector(3,false));expect(world,LAMP_A,lamp(true));
                        motion.set(motion(B,Mode.SURVIVAL));use(input,B,seq++);
                        expect(world,B,detector(4,true));expect(world,LAMP_B,lamp(true));
                        motion.set(motion(C,Mode.SURVIVAL));use(input,C,seq++);expect(world,C,detector(3,false));
                        check(darkReads.get()==6&&angleReads.get()==6,"fresh second pass samples");
                    }
                    expect(world,NO_ENTITY,detector(5,false));
                }
                var saved=disk.read(CENTER).orElseThrow();
                check(saved.tag().children().get("block_entities").equals(ROWS),"physical BE rows retained");
                check(TICKS.read(CENTER,saved.tag()).blocks().isEmpty(),"release queue drained");
            }
            check(edits.equals(List.of(
                    new Edit(A,2,detector(15,true)),new Edit(A,3,detector(0,true)),
                    new Edit(B,2,detector(0,false)),new Edit(B,3,detector(15,false)),new Edit(LAMP_B,3,lamp(true)),
                    new Edit(C,2,detector(0,true)),new Edit(LAMP_A,3,lamp(false)),
                    new Edit(A,2,detector(0,false)),new Edit(A,3,detector(3,false)),new Edit(LAMP_A,3,lamp(true)),
                    new Edit(B,2,detector(15,true)),new Edit(B,3,detector(4,true)),
                    new Edit(C,2,detector(0,false)),new Edit(C,3,detector(3,false)))),"ordered inversion/strength/receiver publications "+edits);
        }finally{try(var fs=Files.walk(dir)){for(var f:fs.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
        System.out.println("6 stock daylight interactions: 11 exact flag/state detector edits, 3 real lamp publications, 6 fresh clock samples, 6 refusals, physical rows and Anvil reopen");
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
                    var light=new NibbleLayer(15);
                    doc=doc.withSection(ChunkSectionNbt.create(y).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette).withLight(true,light));
                }
                var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));
                if(p.equals(CENTER))f.put("block_entities",ROWS);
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
