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

/** Manual stock doors through actual block use and opposite-half shape publications. */
public final class StockDoorTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final String DIM="minecraft:overworld";


    private static final int PLAYER=73,NEAR=86,IRON=1,COUNT=22,ORPHAN=22,UNSUPPORTED=23;
    private static final Map<BlockPos,Integer> INITIAL=new HashMap<>();
    private record Door(int block,String name,int close,int open){}
    private static final List<Door> DOORS=loadDoors();
    private static List<Door> loadDoors(){
        try(var in=StockDoorTest.class.getResourceAsStream("stock-door.tsv")){
            if(in==null)throw new AssertionError("source holder fixture");
            var rows=new ArrayList<Door>();
            for(var line:new String(in.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8).lines().toList()){
                var fields=line.split("\t");
                rows.add(new Door(Integer.parseInt(fields[0]),fields[1],Integer.parseInt(fields[2]),Integer.parseInt(fields[3])));
            }
            if(rows.size()!=COUNT)throw new AssertionError(rows);
            return List.copyOf(rows);
        }catch(IOException failure){throw new UncheckedIOException(failure);}
    }
    private static final String[] HORIZONTAL={"south","west","north","east"};
    private static final float[] DRAWS={0f,.25f,.5f,.75f,Math.nextDown(1f),.125f,.875f,.375f,.625f};
    private static final int STONE=R.blockStates().decode(new StringTag("minecraft:stone"));
    static {for(int i=0;i<COUNT;i++){
        var d=DOORS.get(i);check(R.blockName(d.block).equals("minecraft:"+d.name),"pinned block type");
        INITIAL.put(pos(i,false),door(i,initialOpen(i),false));INITIAL.put(pos(i,true),door(i,initialOpen(i),true));
        INITIAL.put(pos(i,false).offset(0,-1,0),STONE);
    }
    INITIAL.put(pos(ORPHAN,false),door(ORPHAN,false,false));
    INITIAL.put(pos(ORPHAN,false).offset(0,-1,0),STONE);
    INITIAL.put(pos(UNSUPPORTED,false),door(UNSUPPORTED,false,false));
    INITIAL.put(pos(UNSUPPORTED,true),door(UNSUPPORTED,false,true));
    }
    private static BlockPos pos(int i,boolean upper){return new BlockPos(2+(i%5)*3,upper?7:6,2+(i/5)*3);}
    private static int slot(BlockPos p){for(int i=0;i<=UNSUPPORTED;i++)if(pos(i,p.y()==7).equals(p))return i;return -1;}
    private static boolean initialOpen(int i){return i%3==1;}
    private static int door(int i,boolean open,boolean upper){
        var props=new CompoundTag(Map.of("facing",new StringTag(HORIZONTAL[i%4]),
                "hinge",new StringTag((i&1)==0?"left":"right"),
                "half",new StringTag(upper?"upper":"lower"),
                "powered",new StringTag(Boolean.toString(i%3!=0)),
                "open",new StringTag(Boolean.toString(open))));
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag(R.blockName(DOORS.get(i<COUNT?i:0).block)),"properties",props)));
    }
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static long nativeSeed(int n){
        long z=n*0x9e3779b97f4a7c15L;
        z=(z^(z>>>30))*0xbf58476d1ce4e5b9L;
        z=(z^(z>>>27))*0x94d049bb133111ebL;
        return z^(z>>>31);
    }
    private static byte[] reference(int i,boolean on,boolean upper,int n,float pitch)throws IOException{
        var bytes=new ByteArrayOutputStream();var out=new DataOutputStream(bytes);
        var d=DOORS.get(i);int v=(on?d.open:d.close)+1;out.writeByte(120);
        while((v&~127)!=0){out.writeByte(v|128);v>>>=7;}
        out.writeByte(v);out.writeByte(4);
        var p=pos(i,upper);out.writeInt(8*p.x()+4);out.writeInt(8*p.y()+4);out.writeInt(8*p.z()+4);
        out.writeFloat(1f);out.writeFloat(pitch);out.writeLong(nativeSeed(n));return bytes.toByteArray();
    }
    private record Expect(int slot,boolean on,boolean upper,float pitch){}
    private static void packets(List<LiveBlockPublications.Packet> rows,List<Expect> expected)throws IOException{
        check(rows.size()==expected.size(),"exact packet count "+rows.size());
        for(int j=0;j<rows.size();j++){
            var row=rows.get(j);var e=expected.get(j);
            check(row.radius()==16&&row.dimension().equals(DIM)&&row.column().equals(CENTER)&&row.except()==PLAYER,"audience");
            check(Arrays.equals(row.body(),reference(e.slot,e.on,e.upper,j+1,e.pitch)),"raw native-format body "+e.slot+" seed "+(j+1));
        }
        check(LiveBlockPublications.packetsFor(rows,PLAYER,(d,p,l)->true,(d,p,r)->true).isEmpty(),"actor audience");
        check(LiveBlockPublications.packetsFor(rows,NEAR,(d,p,l)->true,(d,p,r)->true).size()==rows.size(),"peer audience");
        check(LiveBlockPublications.packetsFor(rows,NEAR,(d,p,l)->true,(d,p,r)->false).isEmpty(),"radius audience");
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
    private record Edit(BlockPos pos,int flags,int state){}
    public static void main(String[] args)throws Exception{
        var dir=Files.createTempDirectory("stock-door");var disk=new Columns(dir);var age=new AtomicLong();
        try{
            for(int pass=0;pass<2;pass++){
                var bref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];
                var pubs=new LiveBlockPublications();var seeds=pubs.soundSeeds(DIM);
                var edits=new ArrayList<Edit>();var expected=new ArrayList<Edit>();var sounds=new ArrayList<Expect>();
                var draws=new AtomicInteger();var random=new RandomGenerator(){
                    public long nextLong(){throw new AssertionError("no gameplay long draw");}
                    public float nextFloat(){
                        int n=draws.getAndIncrement();check(n<sounds.size(),"unexpected level float");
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
                        edits.add(new Edit(new BlockPos(q.x(),q.y(),q.z()),wref[0].updateFlags(),e.block().stateId()));
                        bref[0].changed(e,wref[0].updateFlags());
                    });wref[0]=world;world.bind(sim);
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}
                        public void event(BlockPos p,int id,int data){throw new AssertionError();}
                        public void sound(BlockPos p,String id){throw new AssertionError("direct holder");}
                        public void blockChanged(BlockPos p){throw new AssertionError();}
                        public void stockSound(BlockPos p,String id,float volume,float pitch,int except){
                            check(edits.equals(expected),"both ordered physical edits before sound");
                            var e=sounds.getLast();check(p.equals(pos(e.slot,e.upper)),"clicked half sound center");
                            for(boolean upper:new boolean[]{false,true})
                                check(world.state(pos(e.slot,upper)).orElseThrow()==door(e.slot,e.on,upper),"both halves updated before sound");
                            pubs.stockBlockSound(DIM,p,id,volume,pitch,seeds.getAsLong(),except);
                        }
                    },random,1,2,false,false,false);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);
                    bref[0]=blocks;sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    for(int i=0;i<COUNT;i++)for(boolean upper:new boolean[]{false,true})
                        check(world.state(pos(i,upper)).orElseThrow()==door(i,pass==0||i==IRON?initialOpen(i):!initialOpen(i),upper),"physical reopen "+i+" "+upper);
                    var motion=new AtomicReference<>(motion(pos(0,false),Mode.SURVIVAL));var protectedAt=new AtomicBoolean(true);var sneaking=new AtomicBoolean();
                    var inventory=new StockPlayInventoryOwner(null,0,()->true);
                    var input=new LiveBlockUseIngress(world,blocks,inventory,motion::get,sneaking::get,0,32,
                            p->true,p->protectedAt.get(),box->true,hand->{},null,false,MovementShapeCatalog.builtin(),new UUID(0,PLAYER));
                    input.withPlayerEntity(PLAYER);int sequence=1;
                    use(input,pos(0,false),sequence++);protectedAt.set(false);
                    motion.set(motion(pos(0,false),Mode.SPECTATOR));use(input,pos(0,false),sequence++);
                    motion.set(motion(pos(0,false),Mode.SURVIVAL));var paper=new calcite.wire.ScalarItemStacks.Stack(StockItemData.id("minecraft:paper"),1,List.of());
                    inventory.inventory().setMenuSlot(36,paper);sneaking.set(true);use(input,pos(0,false),sequence++);sneaking.set(false);
                    check(paper.equals(inventory.held()),"suppression preserves item");
                    inventory.inventory().setMenuSlot(36,null);
                    for(int i:new int[]{IRON,ORPHAN,UNSUPPORTED}){
                        motion.set(motion(pos(i,false),Mode.SURVIVAL));use(input,pos(i,false),sequence++);
                    }
                    check(edits.isEmpty()&&pubs.drain().isEmpty()&&draws.get()==0,"gate refusals, iron, incomplete/unsupported pair");
                    for(int i=0;i<COUNT;i++){
                        if(i==IRON)continue;
                        boolean open=pass==0?!initialOpen(i):initialOpen(i),upper=((i+pass)&1)!=0;
                        var p=pos(i,upper);motion.set(motion(p,Mode.SURVIVAL));
                        if(i==3)inventory.inventory().setMenuSlot(36,paper);
                        expected.add(new Edit(p,10,door(i,open,upper)));
                        expected.add(new Edit(pos(i,!upper),2,door(i,open,!upper)));
                        sounds.add(new Expect(i,open,upper,DRAWS[sounds.size()%DRAWS.length]*.1f+.9f));
                        use(input,p,sequence++);
                        if(i==3){check(paper.equals(inventory.held()),"ordinary held item untouched");inventory.inventory().setMenuSlot(36,null);}
                        check(edits.equals(expected),"clicked then opposite half flags/order "+i+" "+edits);
                        for(boolean h:new boolean[]{false,true})
                            check(world.state(pos(i,h)).orElseThrow()==door(i,open,h),"both halves retained properties "+i);
                    }
                    check(draws.get()==21&&edits.size()==42,"one draw per door");
                    packets(pubs.drain(),sounds);
                }
                var doc=disk.read(CENTER).orElseThrow();var saved=TICKS.read(CENTER,doc.tag());
                check(saved.blocks().isEmpty()&&saved.fluids().isEmpty(),"no invented ticks");
            }
        }finally{try(var fs=Files.walk(dir)){for(var f:fs.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
        System.out.println("21 stock hand-openable doors: 84 physical half state/flag changes, 42 whole registered sound bodies and draws; 12 refusals; Anvil reopen");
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
