package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.AuthoritativeMovement;
import calcite.game.AuthoritativeMovement.Mode;
import calcite.game.PlayerBlockUse;
import calcite.game.PlayDiggingBinding;
import calcite.game.ScheduledBlockTicks.Saved;
import calcite.game.Vec3;
import calcite.wire.PlayBlockUsePackets;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.wire.ScalarItemStacks.Change;
import calcite.wire.ScalarItemStacks.Component;
import calcite.wire.ScalarItemStacks.NumberValue;
import calcite.wire.ScalarItemStacks.BookText;
import calcite.wire.ScalarItemStacks.WritableBook;
import calcite.wire.ConfigurationPackets;
import calcite.wire.PinnedVanillaRegistrySnapshot;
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

/** Native CAL-143 pre-state analog notice, distinct from flags3. */
public final class StockLecternComparatorInsertionTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final String DIM="minecraft:overworld";
    private static final BlockPos[] POS={new BlockPos(4,6,4),new BlockPos(10,6,4),new BlockPos(4,6,11),new BlockPos(10,6,11)};
    private static final BlockPos[] COMP={POS[0].offset(0,0,-1),POS[0].offset(1,0,0),POS[1].offset(0,0,2),POS[1].offset(-1,0,0),POS[2].offset(0,0,-1),POS[3].offset(0,0,-1)};
    private static final String[] FACING={"south","west","north","east","east","south"};
    private static final int COUNT=2,TOTAL=4,BOOK=StockItemData.id("minecraft:writable_book"),KIND=R.blockStates().decode(new StringTag("minecraft:comparator"));
    private static final int STONE=R.blockStates().decode(new StringTag("minecraft:stone")),FENCE=R.blockStates().decode(new StringTag("minecraft:oak_fence"));
    private static final Map<BlockPos,Integer> INITIAL=new LinkedHashMap<>();
    static{
        for(var p:POS){INITIAL.put(p,state(false));INITIAL.put(p.offset(0,-1,0),STONE);}
        for(int i=0;i<COMP.length;i++){INITIAL.put(COMP[i],comparator(i,initialSignal(i)>0));INITIAL.put(COMP[i].offset(0,-1,0),i==5?FENCE:STONE);}
        INITIAL.put(POS[1].offset(0,0,1),STONE);
    }
    private static BlockPos pos(int i){return POS[i];}
    private static int slot(BlockPos pos){return Arrays.asList(POS).indexOf(pos);}
    private static int compSlot(BlockPos pos){return Arrays.asList(COMP).indexOf(pos);}
    private static int initialSignal(int i){return i<2?15:i==2?1:0;}
    private static int finalSignal(int i){return i<2?15:i<4?1:0;}
    private static int state(boolean hasBook){return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:lectern"),
            "properties",new CompoundTag(Map.of("has_book",new StringTag(Boolean.toString(hasBook)),"powered",new StringTag("false"),"facing",new StringTag("north"))))));}
    private static int comparator(int i,boolean powered){return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:comparator"),"properties",new CompoundTag(Map.of(
            "facing",new StringTag(FACING[i]),"powered",new StringTag(Boolean.toString(powered)),"mode",new StringTag("compare"))))));}
    private static Stack book(int i){return new Stack(BOOK,1,i==1?List.of(new Change(Component.WRITABLE_BOOK,new WritableBook(List.of(new BookText("first",null),new BookText("second",null))))):List.of());}
    private static CompoundTag root(BlockPos p,String kind){return new CompoundTag(Map.of("id",new StringTag("minecraft:"+kind),"x",new IntTag(p.x()),"y",new IntTag(p.y()),"z",new IntTag(p.z())));}
    private static CompoundTag row(int i,boolean hasBook){
        var f=new LinkedHashMap<>(root(pos(i),"lectern").children());if(hasBook){
            try{f.put("Book",StockItemData.toSavedPlay(book(i)));}catch(IOException failure){throw new UncheckedIOException(failure);}f.put("Page",new IntTag(0));
        }return new CompoundTag(f);
    }
    private static CompoundTag compRow(int i,int signal){var f=new LinkedHashMap<>(root(COMP[i],"comparator").children());f.put("OutputSignal",new IntTag(signal));return new CompoundTag(f);}
    private static CompoundTag saved(ChunkNbtDocument doc,BlockPos p){return ((ListTag)doc.tag().children().get("block_entities")).elements().stream().map(t->(CompoundTag)t)
            .filter(t->new IntTag(p.x()).equals(t.children().get("x"))&&new IntTag(p.y()).equals(t.children().get("y"))&&new IntTag(p.z()).equals(t.children().get("z"))).findFirst().orElseThrow();}
    private static int block(ChunkNbtDocument doc,BlockPos p)throws IOException{
        return SavedChunkFeed.decodeStock(doc,BOUNDS).world().block(p.x()&15,p.y(),p.z()&15);
    }
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static void expect(LivePlayWorld world,int i,int s){check(world.state(pos(i)).orElseThrow()==s,"sample state "+i);}
    private static AuthoritativeMovement.Snapshot motion(int i,Mode mode){
        var p=pos(i);var at=new Vec3(p.x()+.5,p.y(),p.z()-.5);var zero=new Vec3(0,0,0);
        var physics=new AuthoritativeMovement.Physics(at,zero,true,false,false,false,null,false);
        return new AuthoritativeMovement.Snapshot(physics,new AuthoritativeMovement.Angles(0,0),
                new AuthoritativeMovement.Profile(mode,AuthoritativeMovement.Abilities.SURVIVAL,
                        AuthoritativeMovement.Posture.ON_FOOT,AuthoritativeMovement.Body.PLAYER),
                at,at,zero,0,0,0,false,0,true,false);
    }
    private static void receive(LiveBlockUseIngress input,int i,int seq,int hand)throws IOException{
        input.receive(PlayBlockUsePackets.write(new PlayBlockUsePackets.UseItemOn(hand,pos(i).pack(),
                PlayerBlockUse.Face.UP.ordinal(),.5f,.5f,.5f,false,false,seq)),ignored->{},CENTER::equals);
    }
    private static void ack(LiveBlockUseIngress input,int seq)throws IOException{
        var acks=new ArrayList<byte[]>();input.beginTick(acks::add);
        check(acks.size()==1&&Arrays.equals(acks.getFirst(),PlayDiggingBinding.ack(seq)),"sequence acknowledged "+seq);
    }
    private static void use(LiveBlockUseIngress input,int i,int seq,int hand)throws IOException{receive(input,i,seq,hand);ack(input,seq);}
    private static long nativeSeed(int n){
        long z=n*0x9e3779b97f4a7c15L;z=(z^(z>>>30))*0xbf58476d1ce4e5b9L;
        z=(z^(z>>>27))*0x94d049bb133111ebL;return z^(z>>>31);
    }


    private static byte[] packet(int i)throws IOException{
        var bytes=new ByteArrayOutputStream();var out=new DataOutputStream(bytes);out.writeByte(120);out.writeByte((135+1)|128);out.writeByte((135+1)>>>7);out.writeByte(4);
        var p=pos(i);out.writeInt(8*p.x()+4);out.writeInt(8*p.y()+4);out.writeInt(8*p.z()+4);out.writeFloat(1f);out.writeFloat(1f);out.writeLong(nativeSeed(i+1));return bytes.toByteArray();
    }
    private static List<Saved> expectedQueue(){return List.of(new Saved(KIND,COMP[0],2,0),new Saved(KIND,COMP[1],2,0),new Saved(KIND,COMP[2],2,0),new Saved(KIND,COMP[3],2,0));}
    public static void main(String[] args)throws Exception{
        if(args.length!=1)throw new IllegalArgumentException("pinned stock feature facts");var facts=StockFluidFacts.open(Path.of(args[0]));
        check(facts.rigidSupport(STONE,1)&&!facts.rigidSupport(FENCE,1),"native rigid support gate");
        var dir=Files.createTempDirectory("stock-lectern-compare");var disk=new Columns(dir);var age=new AtomicLong();var player=new UUID(90,1);
        var order=new ArrayList<String>();var runTicks=new ArrayList<BlockPos>();int seq=1;
        try{
            for(int pass=0;pass<3;pass++){
                var bref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];var motion=new AtomicReference<>(motion(2,Mode.SURVIVAL));
                var inventory=new StockPlayInventoryOwner(null,0,()->true);var stats=new PlayerStatistics(true);inventory.bindStatistics(stats);
                var pubs=new LiveBlockPublications();var seeds=pubs.soundSeeds(DIM);
                try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                        new TicketedStockSimulation.Hooks(){
                            public void block(calcite.game.ScheduledBlockTicks.Owned t){runTicks.add(t.tick().position());bref[0].tick(t.tick().kind(),t.tick().position());}
                            public void fluid(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError("fluid");}
                            public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long t)throws IOException{wref[0].saveTicks(p,q,t,TICKS);}
                        },age::get)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new Ticket(Type.FORCED,31))));
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var world=new LivePlayWorld(level,false,e->{
                        if(e.block()==null)return;var q=calcite.world.BlockPos.unpack(e.block().packedPosition());var p=new BlockPos(q.x(),q.y(),q.z());int i=slot(p);
                        if(i>=0){
                            check(i<2&&e.block().stateId()==state(true)&&wref[0].updateFlags()==3,"actual flags3 lectern state");
                            try{var doc=disk.read(CENTER).orElseThrow();check(block(doc,p)==state(true)&&saved(doc,p).equals(row(i,true)),"physical combined row/state");}
                            catch(IOException failure){throw new UncheckedIOException(failure);}
                            // Source old empty analog notice has already requested
                            // the stale comparators' ticks, but not the newly rising one.
                            if(i==0)check(wref[0].hasBlockTick(KIND,COMP[0])&&wref[0].hasBlockTick(KIND,COMP[1]),"old-state pre-notice before outward flags3");
                            else check(wref[0].hasBlockTick(KIND,COMP[2])&&!wref[0].hasBlockTick(KIND,COMP[3]),"conductor stale pre-notice; rising still untouched");
                            order.add("lectern "+i);
                            bref[0].changed(e,wref[0].updateFlags());
                            if(i==1)check(wref[0].hasBlockTick(KIND,COMP[3]),"new-state normal notice schedules rising receiver");
                        }else{
                            int c=compSlot(p);check(c==3&&e.block().stateId()==comparator(3,true)&&wref[0].updateFlags()==2,"only rising physical comparator changed");
                            order.add("comparator "+c);bref[0].changed(e,wref[0].updateFlags());
                        }
                    });wref[0]=world;world.bind(sim);
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),facts,new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("no receiver removal");}
                        public void event(BlockPos p,int id,int data){throw new AssertionError("no level event");}
                        public void sound(BlockPos p,String id){throw new AssertionError("registered sound");}
                        public void blockChanged(BlockPos p){throw new AssertionError("fluid effect");}
                        public void stockSound(BlockPos p,String id,float volume,float pitch){
                            int i=slot(p);check(id.equals("minecraft:item.book.put")&&order.getLast().equals("lectern "+i)&&inventory.held().equals(book(i)),"sound after flags3 and before spend");
                            order.add("sound "+i);pubs.stockBlockSound(DIM,p,id,volume,pitch,seeds.getAsLong());
                        }
                    },new RandomGenerator(){public long nextLong(){throw new AssertionError("no level RNG");}},1,2,false,false,false);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);bref[0]=blocks;
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    if(pass==0){
                        var input=new LiveBlockUseIngress(world,blocks,inventory,motion::get,()->false,0,32,p->true,p->false,box->true,hand->{},null,false,MovementShapeCatalog.builtin(),player);
                        input.withPlayerEntity(1);blocks.bindStockCakeCandles();
                        for(int i=2;i<TOTAL;i++){motion.set(motion(i,Mode.SURVIVAL));inventory.inventory().setMenuSlot(36,book(i));use(input,i,seq++,0);expect(world,i,state(false));check(inventory.held().equals(book(i)),"unknown input direction/unsupported receiver stay unchanged");}
                        check(order.isEmpty()&&pubs.drain().isEmpty(),"guards silent");
                        for(int i=0;i<COUNT;i++){
                            motion.set(motion(i,Mode.SURVIVAL));inventory.inventory().setMenuSlot(36,book(i));
                            if(i==0){
                                disk.refuse=true;
                                try{receive(input,i,seq,0);throw new AssertionError("expected failure");}
                                catch(UncheckedIOException failure){check(failure.getCause().getMessage().contains("expected lectern comparator insertion refusal"),"specific failure");}
                                ack(input,seq++);check(order.isEmpty()&&pubs.drain().isEmpty()&&inventory.held().equals(book(i)),"no early action");
                                check(!world.hasBlockTick(KIND,COMP[0])&&!world.hasBlockTick(KIND,COMP[1]),"no early native pre-state schedules");
                                var doc=disk.read(CENTER).orElseThrow();check(saved(doc,pos(i)).equals(row(i,false))&&block(doc,pos(i))==state(false),"old physical empty lectern");
                                world.flush();world.flush();
                            }else use(input,i,seq++,0);
                            expect(world,i,state(true));check(world.blockEntity(pos(i)).orElseThrow().equals(row(i,true))&&inventory.held()==null&&stats.takeScored().isEmpty(),"source book spent no ITEM_USED");
                            var body=pubs.drain();check(body.size()==1&&Arrays.equals(body.getFirst().body(),packet(i)),"native registered sound");
                        }
                        check(order.equals(List.of("lectern 0","sound 0","lectern 1","sound 1")),"exact source ordered insertions");
                        sim.checkpoint(0);var ticks=TICKS.read(CENTER,disk.read(CENTER).orElseThrow().tag());
                        check(ticks.blocks().equals(expectedQueue())&&ticks.fluids().isEmpty(),"physical native pre/post ordered ticks");
                    }else if(pass==1){
                        for(int i=0;i<COUNT;i++){expect(world,i,state(true));check(world.blockEntity(pos(i)).orElseThrow().equals(row(i,true)),"cold book row");}
                        for(int i=0;i<4;i++)check(world.hasBlockTick(KIND,COMP[i])&&world.blockEntity(COMP[i]).orElseThrow().equals(compRow(i,initialSignal(i))),"cold receipt pre-tick");
                        age.set(2);sim.tickAt(true,age.get(),0);check(runTicks.equals(Arrays.asList(COMP).subList(0,4)),"all four real native scheduled comparator checks in source order");
                        for(int i=0;i<4;i++)check(world.state(COMP[i]).orElseThrow()==comparator(i,true)&&world.blockEntity(COMP[i]).orElseThrow().equals(compRow(i,finalSignal(i))),"actual comparator final strength");
                        check(order.getLast().equals("comparator 3"),"only new output changed state");
                        sim.checkpoint(2);check(TICKS.read(CENTER,disk.read(CENTER).orElseThrow().tag()).blocks().isEmpty(),"physical queues drained");
                    }else{
                        for(int i=0;i<4;i++)check(world.state(COMP[i]).orElseThrow()==comparator(i,true)&&world.blockEntity(COMP[i]).orElseThrow().equals(compRow(i,finalSignal(i)))&&!world.hasBlockTick(KIND,COMP[i]),"cold comparator final outputs/queue");
                        for(int i=2;i<TOTAL;i++)expect(world,i,state(false));
                    }
                }
            }
        }finally{try(var fs=Files.walk(dir)){for(var f:fs.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
        System.out.println("2 actual flags3 lectern inserts, 3 old-state stale comparator schedules (2 direct +1 conductor), 1 new-state rising direct schedule, exact physical order/priority/2-tick delay, one real flags2 comparator activation, 2 refusals, failed-write retry and two cold Anvil cuts");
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
                    int section=y;if(p.equals(CENTER))INITIAL.forEach((at,s)->{if((at.y()>>4)==section)palette.set(at.x(),at.y()&15,at.z(),s);});
                    doc=doc.withSection(ChunkSectionNbt.create(y).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette));
                }
                var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));
                if(p.equals(CENTER)){
                    var rows=new ArrayList<Tag>();for(int i=0;i<TOTAL;i++)rows.add(row(i,false));
                    for(int i=0;i<COMP.length;i++)rows.add(compRow(i,initialSignal(i)));
                    f.put("block_entities",new ListTag(10,rows));
                }
                doc=doc.withTag(new CompoundTag(f));write(doc);
            }
            var decoded=SavedChunkFeed.decodeStock(doc,BOUNDS);
            return Optional.of(new FreshStockLighting.Full(decoded.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean ok)throws IOException{
            check(ok.get()&&Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()),"physical owner compare and save");
            if(refuse&&p.equals(CENTER)&&block(after,pos(0))==state(true)&&block(before,pos(0))==state(false)){
                refuse=false;throw new IOException("expected lectern comparator insertion refusal");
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
