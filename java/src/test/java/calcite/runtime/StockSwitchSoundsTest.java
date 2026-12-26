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

/** Real held stock switches and scheduled releases: packet bytes and audiences. */
public final class StockSwitchSoundsTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final String DIM="minecraft:overworld";
    // Separate Calx builtin registry ordinals: block (registry 5), click_off (registry 1); click_on follows it.
    private static final int[] TYPES={324,499,500,501,502,503,504,505,506,507,508,509,997,998,1039,306};
    private static final int[] OFF={1100,1305,1305,1305,1305,1305,240,1305,1305,1305,1305,91,779,779,1100,661};
    private static final int LEVER=15,PLAYER=73,NEAR=86;
    private static final Map<BlockPos,Integer> INITIAL=new HashMap<>();
    static {for(int i=0;i<TYPES.length;i++){
        var p=pos(i);INITIAL.put(p,switchState(i,false));INITIAL.put(p.offset(0,-1,0),R.blockStates().decode(new StringTag("minecraft:stone")));
    }}
    private static BlockPos pos(int i){return new BlockPos(2+(i%5)*3,6,2+(i/5)*3);}
    private static int slot(BlockPos pos){for(int i=0;i<TYPES.length;i++)if(pos(i).equals(pos))return i;throw new AssertionError(pos);}
    private static int delay(int i){return i==0||i==14?20:30;}
    private static int switchState(int i,boolean on){
        var props=new CompoundTag(Map.of("face",new StringTag("floor"),"facing",new StringTag("north"),"powered",new StringTag(Boolean.toString(on))));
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
    private static byte[] reference(int i,boolean on,int n)throws IOException{
        var bytes=new ByteArrayOutputStream();var out=new DataOutputStream(bytes);
        int v=OFF[i]+(i==LEVER?1:on?2:1);out.writeByte(120);
        while((v&~127)!=0){out.writeByte(v|128);v>>>=7;}
        out.writeByte(v);out.writeByte(4);
        var p=pos(i);out.writeInt(8*p.x()+4);out.writeInt(8*p.y()+4);out.writeInt(8*p.z()+4);
        out.writeFloat(i==LEVER?.3f:1f);out.writeFloat(i==LEVER?(on?.6f:.5f):1f);out.writeLong(nativeSeed(n));return bytes.toByteArray();
    }
    private record Expect(int slot,boolean on,int except){}
    private static void packets(List<LiveBlockPublications.Packet> rows,List<Expect> expected,int start)throws IOException{
        check(rows.size()==expected.size(),"exact packet count "+rows.size());
        for(int j=0;j<rows.size();j++){
            var row=rows.get(j);var e=expected.get(j);int i=e.slot;
            check(row.radius()==16&&row.dimension().equals(DIM)&&row.column().equals(CENTER)&&row.except()==e.except,"audience");
            check(Arrays.equals(row.body(),reference(i,e.on,start+j)),"raw native-format body "+i+" seed "+(start+j));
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
        var dir=Files.createTempDirectory("stock-switch-sounds");var disk=new Columns(dir);var age=new AtomicLong();
        try{
            for(int pass=0;pass<2;pass++){
                var bref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];
                var pubs=new LiveBlockPublications();var seeds=pubs.soundSeeds(DIM);var edited=new ArrayList<Integer>();
                try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                            new TicketedStockSimulation.Hooks(){
                                public void block(calcite.game.ScheduledBlockTicks.Owned t){bref[0].tick(t.tick().kind(),t.tick().position());}
                                public void fluid(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError("fluid tick");}
                                public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long t)throws IOException{wref[0].saveTicks(p,q,t,TICKS);}
                            },age::get)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new Ticket(Type.FORCED,31))));
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var world=new LivePlayWorld(level,false,e->{
                        if(e.block()==null)return;
                        var q=calcite.world.BlockPos.unpack(e.block().packedPosition());
                        edited.add(slot(new BlockPos(q.x(),q.y(),q.z())));
                        check(wref[0].updateFlags()==3,"switch set flags");
                        bref[0].changed(e,wref[0].updateFlags());
                    });wref[0]=world;world.bind(sim);
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}
                        public void event(BlockPos p,int id,int data){throw new AssertionError();}
                        public void sound(BlockPos p,String id){throw new AssertionError("direct holder");}
                        public void blockChanged(BlockPos p){throw new AssertionError();}
                        public void stockSound(BlockPos p,String id,float volume,float pitch){stockSound(p,id,volume,pitch,-1);}
                        public void stockSound(BlockPos p,String id,float volume,float pitch,int except){
                            check(edited.getLast()==slot(p),"state before sound");
                            if(slot(p)!=LEVER&&except>=0)check(world.hasBlockTick(bref[0].blockKind(world.state(p).orElseThrow()),p),"recheck queued before press");
                            pubs.stockBlockSound(DIM,p,id,volume,pitch,seeds.getAsLong(),except);
                        }
                    },new RandomGenerator(){public long nextLong(){throw new AssertionError("no level draw");}},1,2,false,false,false);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);
                    bref[0]=blocks;sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    if(pass==0){
                        var expect=new ArrayList<Expect>();
                        check(!blocks.useLever(pos(0))&&!blocks.useButton(pos(LEVER),PLAYER),"other family rejected");
                        check(!blocks.useButton(pos(LEVER).offset(0,8,0),PLAYER),"empty rejected");
                        var motion=new AtomicReference<>(motion(pos(0),Mode.SURVIVAL));var protectedAt=new AtomicBoolean(true);
                        var inventory=new StockPlayInventoryOwner(null,0,()->true);
                        var input=new LiveBlockUseIngress(world,blocks,inventory,motion::get,()->false,0,32,
                                p->true,p->protectedAt.get(),box->true,hand->{},null,false,MovementShapeCatalog.builtin(),new UUID(0,PLAYER));
                        input.withPlayerEntity(PLAYER);int sequence=1;
                        use(input,pos(0),sequence++);check(edited.isEmpty()&&pubs.drain().isEmpty(),"protected use corrected without sound");
                        protectedAt.set(false);motion.set(motion(pos(0),Mode.SPECTATOR));
                        use(input,pos(0),sequence++);check(edited.isEmpty()&&pubs.drain().isEmpty(),"spectator use has no sound");
                        motion.set(motion(pos(LEVER),Mode.SURVIVAL));use(input,pos(LEVER),sequence++);
                        check(world.state(pos(LEVER)).orElseThrow()==switchState(LEVER,true),"pull on");
                        expect.add(new Expect(LEVER,true,-1));
                        use(input,pos(LEVER),sequence++);
                        check(world.state(pos(LEVER)).orElseThrow()==switchState(LEVER,false),"pull off");
                        expect.add(new Expect(LEVER,false,-1));
                        for(int i=0;i<LEVER;i++){
                            check(world.state(pos(i)).orElseThrow()==switchState(i,false),"initial unpowered");
                            motion.set(motion(pos(i),Mode.SURVIVAL));use(input,pos(i),sequence++);use(input,pos(i),sequence++);
                            check(world.state(pos(i)).orElseThrow()==switchState(i,true),"button pressed");
                            expect.add(new Expect(i,true,PLAYER));
                        }
                        check(edited.equals(expect.stream().map(Expect::slot).toList()),"each edit exactly once");
                        var rows=pubs.drain();packets(rows,expect,1);
                        check(audience(rows,PLAYER,true)==2&&audience(rows,NEAR,true)==17&&audience(rows,NEAR,false)==0,"native press excl initiator, lever includes player, no far/cross-dimension sound");
                        age.set(19);sim.tickAt(true,age.get(),0);check(pubs.drain().isEmpty(),"no early button tick");
                        age.set(20);sim.tickAt(true,age.get(),0);
                        rows=pubs.drain();packets(rows,List.of(new Expect(0,false,-1),new Expect(14,false,-1)),18);
                        check(audience(rows,PLAYER,true)==2&&audience(rows,NEAR,true)==2,"release includes initiator");
                    }else{
                        age.set(29);sim.tickAt(true,age.get(),0);check(edited.isEmpty()&&pubs.drain().isEmpty(),"no early wood release");
                        age.set(30);sim.tickAt(true,age.get(),0);
                        var expect=new ArrayList<Expect>();
                        for(int i=1;i<14;i++)expect.add(new Expect(i,false,-1));
                        check(edited.equals(expect.stream().map(Expect::slot).toList()),"queued wood release order");
                        var rows=pubs.drain();packets(rows,expect,1);
                        for(int i=0;i<TYPES.length;i++)check(world.state(pos(i)).orElseThrow()==switchState(i,false),"released");
                        check(audience(rows,PLAYER,true)==13&&audience(rows,NEAR,true)==13&&audience(rows,NEAR,false)==0,"both resumed release audiences");
                    }
                }
                var saved=TICKS.read(CENTER,disk.read(CENTER).orElseThrow().tag());
                check(saved.fluids().isEmpty()&&saved.blocks().size()==(pass==0?13:0),"durable wood pending count");
                if(pass==0)for(var tick:saved.blocks())check(tick.delay()==10&&tick.priority()==0&&
                        tick.kind()==R.blockStates().decode(new StringTag(R.blockName(TYPES[slot(tick.position())]))),"saved delay/kind");
            }
        }finally{try(var fs=Files.walk(dir)){for(var f:fs.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
        System.out.println("15 stock buttons and lever, 32 exact native-format sound bodies, actor exclusion and all release audiences, durable 20/30 tick turns");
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
