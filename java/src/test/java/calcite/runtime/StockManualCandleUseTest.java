package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.AuthoritativeMovement;
import calcite.game.AuthoritativeMovement.Mode;
import calcite.game.PlayerBlockUse;
import calcite.game.PlayDiggingBinding;
import calcite.game.Vec3;
import calcite.wire.PlayBlockUsePackets;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.Stack;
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

/** Actual empty-hand stock candle/candle cake extinguisher through ordinary ingress. */
public final class StockManualCandleUseTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final String DIM="minecraft:overworld";
    private static final String[] COLORS={"","white_","orange_","magenta_","light_blue_","yellow_","lime_","pink_","gray_","light_gray_","cyan_","purple_","blue_","brown_","green_","red_","black_"};
    private static final int CANDLES=17*4,COUNT=CANDLES+17,GUARD=COUNT;
    private static final int STONE=R.blockStates().decode(new StringTag("minecraft:stone"));
    private static final Map<BlockPos,Integer> INITIAL=new LinkedHashMap<>();
    static{
        for(int i=0;i<17;i++){
            check(R.blockName(1044+i).equals("minecraft:"+COLORS[i]+"candle"),"pinned candle type");
            check(R.blockName(1061+i).equals("minecraft:"+COLORS[i]+"candle_cake"),"pinned candle cake type");
        }
        for(int i=0;i<=GUARD;i++){
            INITIAL.put(pos(i),state(i,true));INITIAL.put(pos(i).offset(0,-1,0),STONE);
        }
    }
    private static BlockPos pos(int i){return new BlockPos(1+(i%13),6,2+(i/13));}
    private static int slot(BlockPos pos){for(int i=0;i<=GUARD;i++)if(pos(i).equals(pos))return i;throw new AssertionError("unexpected edit "+pos);}
    private static int state(int i,boolean lit){
        if(i==GUARD)i=0;
        String name=i<CANDLES?COLORS[i/4]+"candle":COLORS[i-CANDLES]+"candle_cake";
        var p=new LinkedHashMap<String,Tag>();p.put("lit",new StringTag(Boolean.toString(lit)));
        if(i<CANDLES){p.put("candles",new StringTag(Integer.toString(i%4+1)));p.put("waterlogged",new StringTag("false"));}
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),"properties",new CompoundTag(p))));
    }
    private static int block(ChunkNbtDocument doc,BlockPos p)throws IOException{
        return SavedChunkFeed.decodeStock(doc,BOUNDS).world().block(p.x()&15,p.y(),p.z()&15);
    }
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static void expect(LivePlayWorld world,int i,boolean lit){check(world.state(pos(i)).orElseThrow()==state(i,lit),"sample state "+i);}
    private static AuthoritativeMovement.Snapshot motion(int i,Mode mode){
        var p=pos(i);var at=new Vec3(p.x()+.5,p.y(),p.z()-.5);var zero=new Vec3(0,0,0);
        var physics=new AuthoritativeMovement.Physics(at,zero,true,false,false,false,null,false);
        return new AuthoritativeMovement.Snapshot(physics,new AuthoritativeMovement.Angles(0,0),
                new AuthoritativeMovement.Profile(mode,AuthoritativeMovement.Abilities.SURVIVAL,
                        AuthoritativeMovement.Posture.ON_FOOT,AuthoritativeMovement.Body.PLAYER),
                at,at,zero,0,0,0,false,0,true,false);
    }
    private static void receive(LiveBlockUseIngress input,int i,int seq,int hand,float hitY)throws IOException{
        input.receive(PlayBlockUsePackets.write(new PlayBlockUsePackets.UseItemOn(hand,pos(i).pack(),
                PlayerBlockUse.Face.UP.ordinal(),.5f,hitY,.5f,false,false,seq)),ignored->{},CENTER::equals);
    }
    private static void ack(LiveBlockUseIngress input,int seq)throws IOException{
        var acks=new ArrayList<byte[]>();input.beginTick(acks::add);
        check(acks.size()==1&&Arrays.equals(acks.getFirst(),PlayDiggingBinding.ack(seq)),"sequence acknowledged "+seq);
    }
    private static void use(LiveBlockUseIngress input,int i,int seq,int hand,float y)throws IOException{receive(input,i,seq,hand,y);ack(input,seq);}
    private static long nativeSeed(int n){
        long z=n*0x9e3779b97f4a7c15L;z=(z^(z>>>30))*0xbf58476d1ce4e5b9L;
        z=(z^(z>>>27))*0x94d049bb133111ebL;return z^(z>>>31);
    }
    private static byte[] sound(int i,int seed)throws IOException{
        var bytes=new ByteArrayOutputStream();var out=new DataOutputStream(bytes);int v=207+1;out.writeByte(120);
        while((v&~127)!=0){out.writeByte(v|128);v>>>=7;}
        out.writeByte(v);out.writeByte(4);var p=pos(i);
        out.writeInt(8*p.x()+4);out.writeInt(8*p.y()+4);out.writeInt(8*p.z()+4);
        out.writeFloat(1f);out.writeFloat(1f);out.writeLong(nativeSeed(seed));return bytes.toByteArray();
    }
    private static void packet(List<LiveBlockPublications.Packet> rows,int i)throws IOException{
        check(rows.size()==1&&Arrays.equals(rows.getFirst().body(),sound(i,i+1))&&rows.getFirst().radius()==16
                &&rows.getFirst().except()==-1&&rows.getFirst().dimension().equals(DIM),"source-format registered broadcast "+i);
        check(LiveBlockPublications.packetsFor(rows,1,(d,p,l)->true,(d,p,r)->true).size()==1,"actor gets native sound");
        check(LiveBlockPublications.packetsFor(rows,2,(d,p,l)->true,(d,p,r)->true).size()==1,"peer gets native sound");
        check(LiveBlockPublications.packetsFor(rows,2,(d,p,l)->true,(d,p,r)->false).isEmpty(),"outside sound radius");
    }
    private record Edit(int slot,int flags,int state){}
    public static void main(String[] args)throws Exception{
        check(ScalarItemStacks.builtin().stockSoundId("minecraft:block.candle.extinguish")==207,"pinned registered sound");
        var dir=Files.createTempDirectory("stock-manual-candle");var disk=new Columns(dir);var age=new AtomicLong();
        var edits=new ArrayList<Edit>();var expected=new ArrayList<Edit>();int seq=1;
        try{
            for(int pass=0;pass<2;pass++){
                var bref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];
                var pubs=new LiveBlockPublications();var seeds=pubs.soundSeeds(DIM);
                var inventory=new StockPlayInventoryOwner(null,0,()->true);var stats=new PlayerStatistics(true);inventory.bindStatistics(stats);
                try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                            new TicketedStockSimulation.Hooks(){
                                public void block(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError("block ticks");}
                                public void fluid(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError("fluid ticks");}
                                public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long t)throws IOException{wref[0].saveTicks(p,q,t,TICKS);}
                            },age::get)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new Ticket(Type.FORCED,31))));
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var world=new LivePlayWorld(level,false,e->{
                        if(e.block()==null)return;
                        var q=calcite.world.BlockPos.unpack(e.block().packedPosition());var at=new BlockPos(q.x(),q.y(),q.z());
                        edits.add(new Edit(slot(at),wref[0].updateFlags(),e.block().stateId()));
                        try{check(block(disk.read(CENTER).orElseThrow(),at)==e.block().stateId(),"durable candle publication");}
                        catch(IOException failure){throw new UncheckedIOException(failure);}
                        bref[0].changed(e,wref[0].updateFlags());
                    });wref[0]=world;world.bind(sim);
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("no drops");}
                        public void event(BlockPos p,int id,int data){throw new AssertionError("no level event");}
                        public void sound(BlockPos p,String id){throw new AssertionError("direct sound holder");}
                        public void blockChanged(BlockPos p){throw new AssertionError("fluid effect");}
                        public void stockSound(BlockPos p,String id,float volume,float pitch){
                            int i=slot(p);check(edits.getLast().equals(new Edit(i,11,state(i,false))),"native sound after durable flags11");
                            check(id.equals("minecraft:block.candle.extinguish"),"native registered candle sound");
                            pubs.stockBlockSound(DIM,p,id,volume,pitch,seeds.getAsLong());
                        }
                    },new RandomGenerator(){public long nextLong(){throw new AssertionError("no level RNG");}},1,2,false,false,false);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);bref[0]=blocks;
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    if(pass==1){for(int i=0;i<COUNT;i++)expect(world,i,false);expect(world,GUARD,true);continue;}
                    var motion=new AtomicReference<>(motion(GUARD,Mode.SURVIVAL));var protection=new AtomicBoolean();var sneaking=new AtomicBoolean();
                    var input=new LiveBlockUseIngress(world,blocks,inventory,motion::get,sneaking::get,0,32,
                            p->true,p->protection.get(),box->true,hand->{},null,false,MovementShapeCatalog.builtin(),new UUID(78,1));
                    input.withPlayerEntity(1);
                    protection.set(true);use(input,GUARD,seq++,0,.5f);protection.set(false);
                    motion.set(motion(GUARD,Mode.SPECTATOR));use(input,GUARD,seq++,0,.5f);
                    motion.set(motion(GUARD,Mode.ADVENTURE));use(input,GUARD,seq++,0,.5f);
                    motion.set(motion(GUARD,Mode.SURVIVAL));use(input,GUARD,seq++,1,.5f);
                    var paper=new Stack(StockItemData.id("minecraft:paper"),1,List.of());inventory.inventory().setMenuSlot(36,paper);
                    use(input,GUARD,seq++,0,.5f);check(inventory.held().equals(paper),"nonempty hand remains");
                    sneaking.set(true);use(input,GUARD,seq++,0,.5f);sneaking.set(false);inventory.inventory().setMenuSlot(36,null);
                    expect(world,GUARD,true);check(edits.isEmpty()&&pubs.drain().isEmpty(),"6 denied/quiet controls");
                    for(int i=0;i<COUNT;i++){
                        motion.set(motion(i,(i&1)==0?Mode.SURVIVAL:Mode.CREATIVE));
                        if(i>=CANDLES){
                            use(input,i,seq++,0,.5f);expect(world,i,true);check(edits.equals(expected)&&pubs.drain().isEmpty(),"strict cake half gate "+i);
                        }
                        expected.add(new Edit(i,11,state(i,false)));float hitY=i<CANDLES?.2f:.5001f;
                        if(i==0){
                            disk.refuse=true;
                            try{receive(input,i,seq,0,hitY);throw new AssertionError("expected candle storage refusal");}
                            catch(UncheckedIOException failure){check(failure.getCause().getMessage().contains("expected manual candle refusal"),"specific failure");}
                            ack(input,seq++);
                            check(!disk.refuse&&edits.isEmpty()&&pubs.drain().isEmpty(),"no early state or sound on failure");
                            check(block(disk.read(CENTER).orElseThrow(),pos(i))==state(i,true),"old physical candle");
                            world.flush();world.flush();
                        }else use(input,i,seq++,0,hitY);
                        expect(world,i,false);check(edits.equals(expected)&&inventory.held()==null,"native flags11 state "+i);packet(pubs.drain(),i);
                        use(input,i,seq++,0,hitY);check(edits.equals(expected)&&pubs.drain().isEmpty(),"no repeat extinguish "+i);
                    }
                    check(stats.takeScored().isEmpty(),"manual extinguish has no item/custom statistic");
                }
                var queues=TICKS.read(CENTER,disk.read(CENTER).orElseThrow().tag());check(queues.blocks().isEmpty()&&queues.fluids().isEmpty(),"no invented timers");
            }
            check(edits.equals(expected)&&edits.size()==COUNT,"exact extinguish edits");
        }finally{try(var fs=Files.walk(dir)){for(var f:fs.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
        System.out.println("68 stock dry candle count/color states + 17 candle cakes: 85 actual flags11 extinguishes and native-format registered sound bodies, 17 strict cake-half refusals, 85 repeat-silent checks, 6 controls, failed-write retry and cold Anvil reopen");
    }
    private static final class Columns implements TicketedStockChunks.Storage {
        private final Path dir;
        boolean refuse;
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
            if(refuse&&p.equals(CENTER)&&block(after,pos(0))==state(0,false)&&block(before,pos(0))==state(0,true)){
                refuse=false;throw new IOException("expected manual candle refusal");
            }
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
