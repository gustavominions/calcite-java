package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.AuthoritativeMovement;
import calcite.game.AuthoritativeMovement.Mode;
import calcite.game.PlayerBlockUse;
import calcite.game.PlayDiggingBinding;
import calcite.game.Vec3;
import calcite.wire.PlayBlockUsePackets;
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

/** Manual and power-driven stock gates, with native flags and physical save receipts. */
public final class StockFenceGateTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final String DIM="minecraft:overworld";

    private static final int PLAYER=73,NEAR=86,COUNT=13;
    private static final Map<BlockPos,Integer> INITIAL=new HashMap<>();
    // Native holder rows are extracted independently by stock_fence_gate_source.py.
    private record Gate(int block,String name,int close,int open){}
    private static final List<Gate> GATES=loadGates();
    private static List<Gate> loadGates(){
        try(var in=StockFenceGateTest.class.getResourceAsStream("stock-fence-gate.tsv")){
            if(in==null)throw new AssertionError("source holder fixture");
            var rows=new ArrayList<Gate>();
            for(var line:new String(in.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8).lines().toList()){
                var fields=line.split("\t");
                rows.add(new Gate(Integer.parseInt(fields[0]),fields[1],Integer.parseInt(fields[2]),Integer.parseInt(fields[3])));
            }
            if(rows.size()!=COUNT)throw new AssertionError(rows);
            return List.copyOf(rows);
        }catch(IOException failure){throw new UncheckedIOException(failure);}
    }
    private static final String[] HORIZONTAL={"south","west","north","east"};
    private static final float[] YAW={0,90,180,270,-45,-135,45,135,Math.nextDown(45f),
            Math.nextUp(-45f),-270,720,-720};
    // Direction.fromYRot f64 expected bins for the exact f32 inputs.
    private static final int[] LOOK={0,1,2,3,0,3,1,2,0,0,1,0,0};
    private static final float[] DRAWS={0f,.25f,.5f,.75f,Math.nextDown(1f),.125f,.875f,.375f,.625f};
    private static final int STONE=R.blockStates().decode(new StringTag("minecraft:stone"));
    private static final int POWER=R.blockStates().decode(new StringTag("minecraft:redstone_block"));
    static {for(int i=0;i<COUNT;i++){
        var g=GATES.get(i);
        check(R.blockName(g.block).equals("minecraft:"+g.name),"pinned block type");
        var p=pos(i);INITIAL.put(p,gate(i,initialOpen(i),false,initialFacing(i)));
        INITIAL.put(p.offset(0,-1,0),STONE);
        if(inWall(i)){
            var wall=initialFacing(i)%2==0?p.offset(1,0,0):p.offset(0,0,1);
            INITIAL.put(wall,R.blockStates().decode(new StringTag("minecraft:cobblestone_wall")));
        }
    }}
    private static BlockPos pos(int i){return new BlockPos(2+(i%5)*3,6,2+(i/5)*3);}
    private static int slot(BlockPos p){for(int i=0;i<COUNT;i++)if(pos(i).equals(p))return i;return -1;}
    private static boolean initialOpen(int i){return i%3==1;}
    private static int initialFacing(int i){return (LOOK[i]+2+(i%3==2?1:0))&3;}
    private static boolean inWall(int i){return (i&1)==0;}
    private static int gate(int i,boolean open,boolean powered,int facing){
        var props=new CompoundTag(Map.of("facing",new StringTag(HORIZONTAL[facing]),
                "in_wall",new StringTag(Boolean.toString(inWall(i))),
                "powered",new StringTag(Boolean.toString(powered)),
                "open",new StringTag(Boolean.toString(open))));
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag(R.blockName(GATES.get(i).block)),"properties",props)));
    }
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static long nativeSeed(int n){
        long z=n*0x9e3779b97f4a7c15L;
        z=(z^(z>>>30))*0xbf58476d1ce4e5b9L;
        z=(z^(z>>>27))*0x94d049bb133111ebL;
        return z^(z>>>31);
    }
    private static byte[] reference(int i,boolean on,int n,float pitch)throws IOException{
        var bytes=new ByteArrayOutputStream();var out=new DataOutputStream(bytes);
        var g=GATES.get(i);int v=(on?g.open:g.close)+1;out.writeByte(120);
        while((v&~127)!=0){out.writeByte(v|128);v>>>=7;}
        out.writeByte(v);out.writeByte(4);
        var p=pos(i);out.writeInt(8*p.x()+4);out.writeInt(8*p.y()+4);out.writeInt(8*p.z()+4);
        out.writeFloat(1f);out.writeFloat(pitch);out.writeLong(nativeSeed(n));return bytes.toByteArray();
    }
    private record Expect(int slot,boolean on,int except,float pitch){}
    private static void packets(List<LiveBlockPublications.Packet> rows,List<Expect> expected)throws IOException{
        check(rows.size()==expected.size(),"exact packet count "+rows.size()+" expected "+expected.size());
        for(int j=0;j<rows.size();j++){
            var row=rows.get(j);var e=expected.get(j);
            check(row.radius()==16&&row.dimension().equals(DIM)&&row.column().equals(CENTER)&&row.except()==e.except,"audience");
            check(Arrays.equals(row.body(),reference(e.slot,e.on,j+1,e.pitch)),"raw native-format body "+e.slot+" seed "+(j+1));
            check(LiveBlockPublications.packetsFor(List.of(row),PLAYER,(d,p,l)->true,(d,p,r)->true).size()==(e.except==PLAYER?0:1),"actor audience");
            check(LiveBlockPublications.packetsFor(List.of(row),NEAR,(d,p,l)->true,(d,p,r)->true).size()==1,"peer audience");
            check(LiveBlockPublications.packetsFor(List.of(row),NEAR,(d,p,l)->true,(d,p,r)->false).isEmpty(),"radius audience");
        }
    }
    private static AuthoritativeMovement.Snapshot motion(int i,Mode mode){
        var p=pos(i);var at=new Vec3(p.x()+.5,p.y(),p.z()-.5);var zero=new Vec3(0,0,0);
        var physics=new AuthoritativeMovement.Physics(at,zero,true,false,false,false,null,false);
        return new AuthoritativeMovement.Snapshot(physics,new AuthoritativeMovement.Angles(YAW[i],0),
                new AuthoritativeMovement.Profile(mode,AuthoritativeMovement.Abilities.SURVIVAL,
                        AuthoritativeMovement.Posture.ON_FOOT,AuthoritativeMovement.Body.PLAYER),
                at,at,zero,0,0,0,false,0,true,false);
    }
    private static void use(LiveBlockUseIngress input,int i,int seq)throws IOException{
        input.receive(PlayBlockUsePackets.write(new PlayBlockUsePackets.UseItemOn(0,pos(i).pack(),
                PlayerBlockUse.Face.UP.ordinal(),.5f,.125f,.5f,false,false,seq)),ignored->{},CENTER::equals);
        var acks=new ArrayList<byte[]>();input.beginTick(acks::add);
        check(acks.size()==1&&Arrays.equals(acks.getFirst(),PlayDiggingBinding.ack(seq)),"sequence acknowledged "+seq);
    }
    private record Edit(int slot,int flags,int state){}
    private static final class Witness {
        final List<Edit> gateEdits=new ArrayList<>(),wantEdits=new ArrayList<>();
        final List<Expect> sounds=new ArrayList<>();
        final LiveBlockPublications pubs=new LiveBlockPublications();
        final AtomicInteger draws=new AtomicInteger();
        final int[] facing=new int[COUNT];
        final boolean[] open=new boolean[COUNT],powered=new boolean[COUNT];
        Witness(int pass){
            for(int i=0;i<COUNT;i++){
                facing[i]=pass==0?initialFacing(i):
                        (initialFacing(i)==((LOOK[i]+2)&3)?LOOK[i]:initialFacing(i));
                open[i]=pass==0?initialOpen(i):true;
            }
        }
        void changed(int i,int flags){
            wantEdits.add(new Edit(i,flags,gate(i,open[i],powered[i],facing[i])));
        }
        void swing(int i,int except){
            float pitch=DRAWS[sounds.size()%DRAWS.length]*.1f+.9f;
            sounds.add(new Expect(i,open[i],except,pitch));
        }
        void verify(LivePlayWorld world,int i,int gateEditsBefore,int drawsBefore,boolean sound){
            check(world.state(pos(i)).orElseThrow()==gate(i,open[i],powered[i],facing[i]),"actual state "+i);
            check(gateEdits.equals(wantEdits),"physical flags/order "+gateEditsBefore+" got "+gateEdits);
            check(draws.get()==drawsBefore+(sound?1:0),"level float draw count");
        }
        void manual(LivePlayWorld world,LiveBlockUseIngress input,int i,int sequence)throws IOException{
            int e=wantEdits.size(),r=sounds.size();
            open[i]=!open[i];
            if(open[i]&&facing[i]==((LOOK[i]+2)&3))facing[i]=LOOK[i];
            changed(i,10);swing(i,PLAYER);
            use(input,i,sequence);
            verify(world,i,e,r,true);
        }
        void pulse(LivePlayWorld world,int i,boolean high)throws IOException{
            int e=wantEdits.size(),r=sounds.size();
            check(powered[i]!=high,"power edge");
            boolean swing=open[i]!=high;
            powered[i]=open[i]=high;
            changed(i,2);if(swing)swing(i,-1);
            check(world.replace(pos(i).offset(0,-1,0),high?POWER:STONE,3).isPresent(),"ordinary redstone edit");
            verify(world,i,e,r,swing);
        }
        void unchanged(LivePlayWorld world,int i)throws IOException{
            int e=wantEdits.size(),r=sounds.size();
            check(world.replace(pos(i).offset(0,1,0),STONE,3).isPresent(),"unrelated neighbor");
            verify(world,i,e,r,false);
            check(world.replace(pos(i).offset(0,1,0),0,3).isPresent(),"unrelated neighbor removed");
            verify(world,i,e,r,false);
        }
    }
    public static void main(String[] args)throws Exception{
        var dir=Files.createTempDirectory("stock-gate");var disk=new Columns(dir);var age=new AtomicLong();
        int totalEdits=0,totalSounds=0;
        try{
            for(int pass=0;pass<2;pass++){
                var w=new Witness(pass);var bref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];
                var seeds=w.pubs.soundSeeds(DIM);
                var random=new RandomGenerator(){
                    public long nextLong(){throw new AssertionError("no gameplay long draw");}
                    public float nextFloat(){
                        int n=w.draws.getAndIncrement();
                        check(n<w.sounds.size(),"unexpected level float");
                        return DRAWS[n%DRAWS.length];
                    }
                };
                try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                            new TicketedStockSimulation.Hooks(){
                                public void block(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError("block tick");}
                                public void fluid(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError("fluid tick");}
                                public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long t)throws IOException{wref[0].saveTicks(p,q,t,TICKS);}
                            },age::get)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new Ticket(Type.FORCED,31))));
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var world=new LivePlayWorld(level,false,e->{
                        if(e.block()==null)return;
                        var q=calcite.world.BlockPos.unpack(e.block().packedPosition());
                        int i=slot(new BlockPos(q.x(),q.y(),q.z()));
                        if(i>=0)w.gateEdits.add(new Edit(i,wref[0].updateFlags(),e.block().stateId()));
                        bref[0].changed(e,wref[0].updateFlags());
                    });wref[0]=world;world.bind(sim);
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}
                        public void event(BlockPos p,int id,int data){throw new AssertionError();}
                        public void sound(BlockPos p,String id){throw new AssertionError("direct holder");}
                        public void blockChanged(BlockPos p){throw new AssertionError();}
                        public void stockSound(BlockPos p,String id,float volume,float pitch,int except){
                            check(w.gateEdits.getLast().slot==slot(p),"edit before sound");
                            check(world.state(p).orElseThrow()==w.gateEdits.getLast().state,"durable state before sound");
                            w.pubs.stockBlockSound(DIM,p,id,volume,pitch,seeds.getAsLong(),except);
                        }
                    },random,1,2,false,false,false);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);
                    bref[0]=blocks;sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    for(int i=0;i<COUNT;i++)check(world.state(pos(i)).orElseThrow()==gate(i,w.open[i],false,w.facing[i]),"physical reopen "+i);
                    var motion=new AtomicReference<>(motion(0,Mode.SURVIVAL));var protectedAt=new AtomicBoolean(true);var sneaking=new AtomicBoolean();
                    var inventory=new StockPlayInventoryOwner(null,0,()->true);
                    var input=new LiveBlockUseIngress(world,blocks,inventory,motion::get,sneaking::get,0,32,
                            p->true,p->protectedAt.get(),box->true,hand->{},null,false,MovementShapeCatalog.builtin(),new UUID(0,PLAYER));
                    input.withPlayerEntity(PLAYER);int sequence=1;
                    use(input,0,sequence++);protectedAt.set(false);
                    motion.set(motion(0,Mode.SPECTATOR));use(input,0,sequence++);
                    motion.set(motion(0,Mode.SURVIVAL));var paper=new calcite.wire.ScalarItemStacks.Stack(StockItemData.id("minecraft:paper"),1,List.of());
                    inventory.inventory().setMenuSlot(36,paper);sneaking.set(true);use(input,0,sequence++);sneaking.set(false);
                    check(paper.equals(inventory.held()),"suppression preserves item");
                    inventory.inventory().setMenuSlot(36,null);
                    check(w.gateEdits.isEmpty()&&w.pubs.drain().isEmpty()&&w.draws.get()==0,"protected, spectator, held-sneaking refusal");
                    for(int i=0;i<COUNT;i++){
                        motion.set(motion(i,Mode.SURVIVAL));if(i==3)inventory.inventory().setMenuSlot(36,paper);
                        w.manual(world,input,i,sequence++);
                        if(i==3){check(paper.equals(inventory.held()),"ordinary held item untouched");inventory.inventory().setMenuSlot(36,null);}
                        w.pulse(world,i,true);
                        w.unchanged(world,i);
                        if(pass==1)w.manual(world,input,i,sequence++); // Manual close while power stays high.
                        w.pulse(world,i,false); // Already-closed on pass 1: silent power-only edge.
                        if(pass==0)w.manual(world,input,i,sequence++);
                    }
                    packets(w.pubs.drain(),w.sounds);
                    totalEdits+=w.wantEdits.size();totalSounds+=w.sounds.size();
                    check(w.draws.get()==w.sounds.size(),"one float per sound");
                }
                var doc=disk.read(CENTER).orElseThrow();var saved=TICKS.read(CENTER,doc.tag());
                check(saved.blocks().isEmpty()&&saved.fluids().isEmpty(),"no invented ticks");
            }
        }finally{try(var fs=Files.walk(dir)){for(var f:fs.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
        System.out.println("13 stock gates: "+totalEdits+" exact flag/state transitions, "+totalSounds+" registered packet bodies and draws; 6 refusals; Anvil reopen");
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
