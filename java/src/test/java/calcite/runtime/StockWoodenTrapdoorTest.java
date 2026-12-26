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

/** Stock wood trapdoor toggle through UseItemOn, wet ticks and wire receipts. */
public final class StockWoodenTrapdoorTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final String DIM="minecraft:overworld";
    // Separate Calx builtin registry ordinals: block (registry 5), click_off (registry 1); click_on follows it.
    private static final int[] TYPES={369,370,371,372,373,374,375,376,377,378,379,991,992,584,1198};
    private static final int[] OFF={1303,1303,1303,1303,1303,238,1303,1303,1303,1303,89,777,777,646,312};
    private static final int WOOD=13,PLAYER=73,NEAR=86;
    private static final float[] DRAWS={0f,.25f,.5f,.75f,Math.nextDown(1f),.125f,.875f,.375f,.625f};
    private static final Map<BlockPos,Integer> INITIAL=new HashMap<>();
    static {for(int i=0;i<TYPES.length;i++){
        var p=pos(i);INITIAL.put(p,trapdoor(i,initial(i)));INITIAL.put(p.offset(0,-1,0),R.blockStates().decode(new StringTag("minecraft:stone")));
    }}
    private static BlockPos pos(int i){return new BlockPos(2+(i%5)*3,6,2+(i/5)*3);}
    private static int slot(BlockPos pos){for(int i=0;i<TYPES.length;i++)if(pos(i).equals(pos))return i;throw new AssertionError(pos);}
    private static boolean initial(int i){return (i&1)!=0;}
    private static boolean wet(int i){return (i&1)==0;}
    private static int trapdoor(int i,boolean on){
        var props=new CompoundTag(Map.of("half",new StringTag((i&2)==0?"bottom":"top"),
                "facing",new StringTag(List.of("north","south","west","east").get(i%4)),
                "powered",new StringTag(Boolean.toString(i%3!=0)),
                "waterlogged",new StringTag(Boolean.toString(wet(i))),
                "open",new StringTag(Boolean.toString(on))));
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag(R.blockName(TYPES[i])),"properties",props)));
    }
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static long nativeSeed(int n){
        long z=n*0x9e3779b97f4a7c15L;
        z=(z^(z>>>30))*0xbf58476d1ce4e5b9L;
        z=(z^(z>>>27))*0x94d049bb133111ebL;
        return z^(z>>>31);
    }
    // Independent of the Java packet writer and its registry/seed helpers.
    private static byte[] reference(int i,boolean on,int n,float pitch)throws IOException{
        var bytes=new ByteArrayOutputStream();var out=new DataOutputStream(bytes);
        int v=OFF[i]+(on?2:1);out.writeByte(120);
        while((v&~127)!=0){out.writeByte(v|128);v>>>=7;}
        out.writeByte(v);out.writeByte(4);
        var p=pos(i);out.writeInt(8*p.x()+4);out.writeInt(8*p.y()+4);out.writeInt(8*p.z()+4);
        out.writeFloat(1f);out.writeFloat(pitch);out.writeLong(nativeSeed(n));return bytes.toByteArray();
    }
    private record Expect(int slot,boolean on,int except,float pitch){}
    private static void packets(List<LiveBlockPublications.Packet> rows,List<Expect> expected,int start)throws IOException{
        check(rows.size()==expected.size(),"exact packet count "+rows.size());
        for(int j=0;j<rows.size();j++){
            var row=rows.get(j);var e=expected.get(j);int i=e.slot;
            check(row.radius()==16&&row.dimension().equals(DIM)&&row.column().equals(CENTER)&&row.except()==e.except,"audience");
            check(Arrays.equals(row.body(),reference(i,e.on,start+j,e.pitch)),"raw native-format body "+i+" seed "+(start+j));
        }
    }
    private static int audience(List<LiveBlockPublications.Packet> rows,int entity,boolean canHear){
        return LiveBlockPublications.packetsFor(rows,entity,(d,p,l)->true,(d,p,r)->canHear).size();
    }
    private static AuthoritativeMovement.Snapshot motion(BlockPos p,Mode mode){
        var at=new Vec3(p.x()+.5,p.y(),p.z()-.5);var zero=new Vec3(0,0,0);
        var physics=new AuthoritativeMovement.Physics(at,zero,true,false,false,false,null,false);
        return new AuthoritativeMovement.Snapshot(physics,new AuthoritativeMovement.Angles(0,0),
                new AuthoritativeMovement.Profile(mode,AuthoritativeMovement.Abilities.SURVIVAL,
                        AuthoritativeMovement.Posture.ON_FOOT,AuthoritativeMovement.Body.PLAYER),
                at,at,zero,0,0,0,false,0,true,false);
    }
    private static void use(LiveBlockUseIngress input,BlockPos p,int sequence)throws IOException{
        input.receive(PlayBlockUsePackets.write(new PlayBlockUsePackets.UseItemOn(0,p.pack(),
                PlayerBlockUse.Face.UP.ordinal(),.5f,.125f,.5f,false,false,sequence)),ignored->{},CENTER::equals);
        var acks=new ArrayList<byte[]>();input.beginTick(acks::add);
        check(acks.size()==1&&Arrays.equals(acks.getFirst(),PlayDiggingBinding.ack(sequence)),"accepted/corrected sequence acknowledged");
    }
    public static void main(String[] args)throws Exception{
        var dir=Files.createTempDirectory("stock-wood-trapdoor");var disk=new Columns(dir);var age=new AtomicLong();var draws=new AtomicInteger();
        // Precomputed known f32 draws terminate the random stream on any accidental use.
        var random=new RandomGenerator(){
            public long nextLong(){throw new AssertionError("no gameplay long draw");}
            public float nextFloat(){int n=draws.getAndIncrement();check(n<WOOD*2,"extra level float");return DRAWS[n%DRAWS.length];}
        };
        try{
            for(int pass=0;pass<2;pass++){
                var bref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];
                var pubs=new LiveBlockPublications();var seeds=pubs.soundSeeds(DIM);var edited=new ArrayList<Integer>();var drained=new ArrayList<Integer>();
                try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                            new TicketedStockSimulation.Hooks(){
                                public void block(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError("block tick");}
                                public void fluid(calcite.game.ScheduledBlockTicks.Owned t){
                                    check(t.tick().kind()==1&&t.tick().trigger()==5&&t.tick().priority()==0,"ordinary water queue");
                                    drained.add(slot(t.tick().position()));
                                }
                                public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long t)throws IOException{wref[0].saveTicks(p,q,t,TICKS);}
                            },age::get)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new Ticket(Type.FORCED,31))));
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var world=new LivePlayWorld(level,false,e->{
                        if(e.block()==null)return;
                        var q=calcite.world.BlockPos.unpack(e.block().packedPosition());
                        edited.add(slot(new BlockPos(q.x(),q.y(),q.z())));
                        check(wref[0].updateFlags()==2,"manual trapdoor flags");
                        bref[0].changed(e,wref[0].updateFlags());
                    });wref[0]=world;world.bind(sim);
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}
                        public void event(BlockPos p,int id,int data){throw new AssertionError();}
                        public void sound(BlockPos p,String id){throw new AssertionError("direct holder");}
                        public void blockChanged(BlockPos p){throw new AssertionError();}
                        public void stockSound(BlockPos p,String id,float volume,float pitch,int except){
                            check(edited.getLast()==slot(p),"edit before sound");
                            pubs.stockBlockSound(DIM,p,id,volume,pitch,seeds.getAsLong(),except);
                        }
                    },random,1,2,false,false,false);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);
                    bref[0]=blocks;sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    for(int i=0;i<TYPES.length;i++)check(world.state(pos(i)).orElseThrow()==trapdoor(i,
                            pass==0||i>=WOOD?initial(i):!initial(i)),"saved state and all retained properties "+i);
                    var motion=new AtomicReference<>(motion(pos(0),Mode.SURVIVAL));var protectedAt=new AtomicBoolean(true);var sneaking=new AtomicBoolean();
                    var inventory=new StockPlayInventoryOwner(null,0,()->true);
                    var input=new LiveBlockUseIngress(world,blocks,inventory,motion::get,sneaking::get,0,32,
                            p->true,p->protectedAt.get(),box->true,hand->{},null,false,MovementShapeCatalog.builtin(),new UUID(0,PLAYER));
                    input.withPlayerEntity(PLAYER);int sequence=1;
                    use(input,pos(0),sequence++);protectedAt.set(false);
                    motion.set(motion(pos(0),Mode.SPECTATOR));use(input,pos(0),sequence++);
                    motion.set(motion(pos(0),Mode.SURVIVAL));var paper=new calcite.wire.ScalarItemStacks.Stack(StockItemData.id("minecraft:paper"),1,List.of());
                    inventory.inventory().setMenuSlot(36,paper);sneaking.set(true);use(input,pos(0),sequence++);sneaking.set(false);
                    check(paper.equals(inventory.held()),"suppression preserves item");
                    inventory.inventory().setMenuSlot(36,null);
                    for(int i=WOOD;i<TYPES.length;i++){motion.set(motion(pos(i),Mode.SURVIVAL));use(input,pos(i),sequence++);}
                    check(edited.isEmpty()&&pubs.drain().isEmpty()&&draws.get()==pass*WOOD,"protected, spectator, sneaking with held stack, iron/copper refusal");
                    var expect=new ArrayList<Expect>();
                    for(int i=0;i<WOOD;i++){
                        motion.set(motion(pos(i),Mode.SURVIVAL));
                        if(i==3)inventory.inventory().setMenuSlot(36,paper); // ordinary item use must still reach wooden toggle
                        use(input,pos(i),sequence++);
                        if(i==3){check(paper.equals(inventory.held()),"wooden use with item leaves item");inventory.inventory().setMenuSlot(36,null);}
                        boolean open=pass==0?!initial(i):initial(i);
                        check(world.state(pos(i)).orElseThrow()==trapdoor(i,open),"toggle keeps half, facing, powered, waterlogged");
                        expect.add(new Expect(i,open,PLAYER,DRAWS[(pass*WOOD+i)%DRAWS.length]*.1f+.9f));
                    }
                    check(edited.equals(expect.stream().map(Expect::slot).toList()),"one edit per accepted toggle");
                    var rows=pubs.drain();packets(rows,expect,1);
                    check(audience(rows,PLAYER,true)==0&&audience(rows,NEAR,true)==WOOD&&audience(rows,NEAR,false)==0,"actor and range filter");
                    check(draws.get()==(pass+1)*WOOD,"one draw per accepted toggle");
                    if(pass==0){
                        age.set(2);sim.tickAt(true,age.get(),0);check(drained.isEmpty(),"no early water");
                    }else{
                        age.set(4);sim.tickAt(true,age.get(),0);check(drained.isEmpty(),"reloaded checks not early");
                        age.set(5);sim.tickAt(true,age.get(),0);
                        check(drained.equals(List.of(0,2,4,6,8,10,12)),"dedup wet-only release at 5 in queue order");
                    }
                    check(pubs.drain().isEmpty(),"no invented tick sounds");
                }
                var doc=disk.read(CENTER).orElseThrow();var saved=TICKS.read(CENTER,doc.tag());
                check(saved.blocks().isEmpty()&&saved.fluids().equals(pass==0?
                        List.of(0,2,4,6,8,10,12).stream().map(i->new calcite.game.ScheduledBlockTicks.Saved(1,pos(i),3,0)).toList():List.of()),"physical wet-only queue "+saved);
            }
        }finally{try(var fs=Files.walk(dir)){for(var f:fs.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
        System.out.println("13 wooden/nether types: 26 gated edits, exact registered packet bodies/level float draws; 10 gated refusals; 7 deduplicated water ticks across Anvil reopen");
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
