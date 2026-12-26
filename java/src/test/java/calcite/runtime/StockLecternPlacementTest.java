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

/** Native empty, unpowered stock lectern insertion with writable content. */
public final class StockLecternPlacementTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final String DIM="minecraft:overworld";
    private static final String[] FACING={"north","east","south","west"};
    private static final int COUNT=24,GUARD=COUNT,COMPARATOR=COUNT+1,POWERED=COUNT+2,MISSING=COUNT+3,MALFORMED=COUNT+4,OCCUPIED=COUNT+5,TOTAL=COUNT+6;
    private static final int BOOK=StockItemData.id("minecraft:writable_book"),WRITTEN=StockItemData.id("minecraft:written_book");
    private static final Stack PAPER=new Stack(StockItemData.id("minecraft:paper"),1,List.of());
    private static final int STONE=R.blockStates().decode(new StringTag("minecraft:stone")),
        COMP=R.blockStates().decode(new StringTag("minecraft:comparator"));
    private static final Map<BlockPos,Integer> INITIAL=new LinkedHashMap<>();
    static{
        for(int i=0;i<TOTAL;i++){
            INITIAL.put(pos(i),initial(i));INITIAL.put(pos(i).offset(0,-1,0),STONE);
            if(i<COUNT)INITIAL.put(hopper(i),hopperState(false));
        }
        INITIAL.put(pos(COMPARATOR).offset(1,0,0),STONE);INITIAL.put(pos(COMPARATOR).offset(2,0,0),COMP);
        INITIAL.put(pos(COMPARATOR).offset(2,-1,0),STONE);
    }
    private static BlockPos pos(int i){int k=i%16;return new BlockPos(2+4*(k%4),6+16*(i/16),2+4*(k/4));}
    private static BlockPos hopper(int i){return pos(i).offset(1,-1,0);}
    private static int slot(BlockPos p){for(int i=0;i<TOTAL;i++)if(pos(i).equals(p))return i;return -1;}
    private static int hopperSlot(BlockPos p){for(int i=0;i<COUNT;i++)if(hopper(i).equals(p))return i;return -1;}
    private static int state(int i,boolean hasBook,boolean powered){return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:lectern"),"properties",new CompoundTag(Map.of(
        "has_book",new StringTag(Boolean.toString(hasBook)),"powered",new StringTag(Boolean.toString(powered)),"facing",new StringTag(FACING[i%4]))))));}
    private static int initial(int i){return state(i,i==OCCUPIED,i==POWERED);}
    private static int hopperState(boolean enabled){return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:hopper"),"properties",new CompoundTag(Map.of(
        "facing",new StringTag("down"),"enabled",new StringTag(Boolean.toString(enabled)))))));}
    private static int variant(int i){return i/4%3;}
    private static Mode mode(int i){return i<12?Mode.SURVIVAL:Mode.CREATIVE;}
    private static Stack book(int i){
        List<BookText> pages=switch(variant(i)){case 0->List.of();case 1->List.of(new BookText("plain page π",null));default->List.of(new BookText("raw α","filtered"),new BookText("second",null));};
        return new Stack(BOOK,1,pages.isEmpty()?List.of():List.of(new Change(Component.WRITABLE_BOOK,new WritableBook(pages))));
    }
    private static CompoundTag bookTag(int i){
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:writable_book"));f.put("count",new IntTag(1));
        if(variant(i)!=0){
            List<Tag> pages=variant(i)==1?List.of(new CompoundTag(Map.of("raw",new StringTag("plain page π")))):
                List.of(new CompoundTag(Map.of("raw",new StringTag("raw α"),"filtered",new StringTag("filtered"))),
                        new CompoundTag(Map.of("raw",new StringTag("second"))));
            f.put("components",new CompoundTag(Map.of("minecraft:writable_book_content",new CompoundTag(Map.of("pages",new ListTag(10,pages))))));
        }
        return new CompoundTag(f);
    }
    private static CompoundTag root(BlockPos p,String kind){
        return new CompoundTag(Map.of("id",new StringTag("minecraft:"+kind),"x",new IntTag(p.x()),"y",new IntTag(p.y()),"z",new IntTag(p.z())));
    }
    private static CompoundTag row(int i){
        var f=new LinkedHashMap<>(root(pos(i),"lectern").children());
        if(i<COUNT&&i%2==0)f.put("keepPacked",new ByteTag((byte)0));
        if(i==MALFORMED)f.put("Page",new StringTag("opaque"));
        if(i==OCCUPIED){f.put("Book",bookTag(0));f.put("Page",new IntTag(0));}
        return new CompoundTag(f);
    }
    private static CompoundTag updated(int i){
        var f=new LinkedHashMap<>(row(i).children());f.put("Book",bookTag(i));f.put("Page",new IntTag(0));return new CompoundTag(f);
    }
    private static CompoundTag hopperRow(int i){
        var f=new LinkedHashMap<>(root(hopper(i),"hopper").children());f.put("Items",new ListTag(0,List.of()));f.put("TransferCooldown",new IntTag(0));return new CompoundTag(f);
    }
    private static CompoundTag saved(ChunkNbtDocument doc,BlockPos p){
        return ((ListTag)doc.tag().children().get("block_entities")).elements().stream().map(t->(CompoundTag)t)
                .filter(t->new IntTag(p.x()).equals(t.children().get("x"))&&new IntTag(p.y()).equals(t.children().get("y"))
                        &&new IntTag(p.z()).equals(t.children().get("z"))).findFirst().orElseThrow();
    }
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

    private static byte[] packet(int i,int id)throws IOException{
        var bytes=new ByteArrayOutputStream();var out=new DataOutputStream(bytes);int v=id+1;out.writeByte(120);
        while((v&~127)!=0){out.writeByte(v|128);v>>>=7;}
        out.writeByte(v);out.writeByte(4);var p=pos(i);
        out.writeInt(8*p.x()+4);out.writeInt(8*p.y()+4);out.writeInt(8*p.z()+4);out.writeFloat(1f);out.writeFloat(1f);out.writeLong(nativeSeed(i+1));return bytes.toByteArray();
    }
    public static void main(String[] args)throws Exception{
        if(args.length!=1)throw new IllegalArgumentException("pinned stock registry snapshot");
        var registry=PinnedVanillaRegistrySnapshot.load(Path.of(args[0]));
        var tag=ConfigurationPackets.readTags(registry.tagPacket()).stream().filter(t->t.registry().equals("minecraft:item"))
                .flatMap(t->t.tags().stream()).filter(t->t.name().equals("minecraft:lectern_books")).findFirst().orElseThrow();
        check(Set.copyOf(tag.ids()).equals(Set.of(BOOK,WRITTEN)),"pinned lectern_books tag");
        int sound=ScalarItemStacks.builtin().stockSoundId("minecraft:item.book.put");
        check(sound==135,"pinned registered book sound");
        var dir=Files.createTempDirectory("stock-lectern-insertion");var disk=new Columns(dir);var age=new AtomicLong();
        var player=new UUID(87,1);var order=new ArrayList<String>();var expected=new ArrayList<String>();int seq=1;
        try{
            for(int pass=0;pass<2;pass++){
                var bref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];
                var motion=new AtomicReference<>(motion(GUARD,Mode.SURVIVAL));var pubs=new LiveBlockPublications();var seeds=pubs.soundSeeds(DIM);
                var inventory=new StockPlayInventoryOwner(null,0,()->true);var stats=new PlayerStatistics(true);inventory.bindStatistics(stats);
                try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                            new TicketedStockSimulation.Hooks(){
                                public void block(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError("unexpected tick");}
                                public void fluid(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError("fluid tick");}
                                public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long t)throws IOException{wref[0].saveTicks(p,q,t,TICKS);}
                            },age::get)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new Ticket(Type.FORCED,31))));
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var world=new LivePlayWorld(level,false,e->{
                        if(e.block()==null)return;
                        var q=calcite.world.BlockPos.unpack(e.block().packedPosition());var p=new BlockPos(q.x(),q.y(),q.z());int i=slot(p);
                        var block=e.block().stateId();
                        if(i>=0){
                            check(i<COUNT&&wref[0].updateFlags()==3&&block==state(i,true,false),"source flags3 receipt");
                            order.add("lectern "+i);
                            try{var doc=disk.read(CENTER).orElseThrow();
                                check(block(doc,p)==block&&saved(doc,p).equals(updated(i)),"physical block+Book/Page atomic receipt");
                            }catch(IOException failure){throw new UncheckedIOException(failure);}
                            var projected=level.full(CENTER).orElseThrow().packet().blockEntities().stream().filter(t->t.x()==p.x()&&t.y()==p.y()&&t.z()==p.z()).findFirst().orElseThrow();
                            check(projected.data()==null&&projected.kind()==R.blockEntityType("minecraft:lectern"),"native private book is absent in public chunk tag");
                            check(inventory.held().equals(book(i))&&stats.takeScored().isEmpty(),"no early handover/stat");
                        }else{
                            i=hopperSlot(p);check(i>=0&&wref[0].updateFlags()==2&&block==hopperState(true),"below neighbor source wake");
                            order.add("hopper "+i);
                        }
                        bref[0].changed(e,wref[0].updateFlags());
                    });wref[0]=world;world.bind(sim);
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("no drop");}
                        public void event(BlockPos p,int id,int data){throw new AssertionError("no event");}
                        public void sound(BlockPos p,String id){throw new AssertionError("registered sound only");}
                        public void blockChanged(BlockPos p){throw new AssertionError("fluid effect");}
                        public void stockSound(BlockPos p,String id,float volume,float pitch){
                            int i=slot(p);check(id.equals("minecraft:item.book.put")&&order.getLast().equals("hopper "+i)&&inventory.held().equals(book(i)),"native flags3 then below notice then sound before handover");
                            order.add("sound "+i);pubs.stockBlockSound(DIM,p,id,volume,pitch,seeds.getAsLong());
                        }
                    },new RandomGenerator(){public long nextLong(){throw new AssertionError("no ordinary level RNG");}},1,2,false,false,false);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);bref[0]=blocks;
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    if(pass==1){
                        for(int i=0;i<COUNT;i++){
                            expect(world,i,state(i,true,false));check(world.blockEntity(pos(i)).orElseThrow().equals(updated(i)),"cold private book row");
                            check(world.state(hopper(i)).orElseThrow()==hopperState(true)&&world.blockEntity(hopper(i)).orElseThrow().equals(hopperRow(i)),"cold actual below receiver");
                        }
                        for(int i=COUNT;i<TOTAL;i++){expect(world,i,initial(i));if(i!=MISSING)check(world.blockEntity(pos(i)).orElseThrow().equals(row(i)),"cold unchanged control");}
                        continue;
                    }
                    var protect=new AtomicBoolean();var input=new LiveBlockUseIngress(world,blocks,inventory,motion::get,()->false,0,32,p->true,p->protect.get(),box->true,hand->{},null,false,MovementShapeCatalog.builtin(),player);input.withPlayerEntity(1);
                    inventory.inventory().setMenuSlot(36,book(0));use(input,GUARD,seq++,0);blocks.bindStockCakeCandles();
                    protect.set(true);use(input,GUARD,seq++,0);protect.set(false);
                    motion.set(motion(GUARD,Mode.ADVENTURE));use(input,GUARD,seq++,0);
                    motion.set(motion(GUARD,Mode.SPECTATOR));use(input,GUARD,seq++,0);
                    motion.set(motion(GUARD,Mode.SURVIVAL));use(input,GUARD,seq++,1);
                    inventory.inventory().setMenuSlot(36,PAPER);use(input,GUARD,seq++,0);
                    inventory.inventory().setMenuSlot(36,book(0));
                    for(int i=COMPARATOR;i<TOTAL;i++){
                        motion.set(motion(i,Mode.SURVIVAL));use(input,i,seq++,0);expect(world,i,initial(i));
                    }
                    check(order.isEmpty()&&pubs.drain().isEmpty()&&inventory.held().equals(book(0))&&stats.takeScored().isEmpty(),"11 controls no early state/held/stat");
                    for(int i=0;i<COUNT;i++){
                        motion.set(motion(i,mode(i)));inventory.inventory().setMenuSlot(36,book(i));
                        expected.add("lectern "+i);expected.add("hopper "+i);expected.add("sound "+i);
                        if(i==0){
                            disk.refuse=true;
                            try{receive(input,i,seq,0);throw new AssertionError("expected write refusal");}
                            catch(UncheckedIOException failure){check(failure.getCause().getMessage().contains("expected lectern insertion refusal"),"specific physical failure");}
                            ack(input,seq++);check(order.isEmpty()&&inventory.held().equals(book(i))&&pubs.drain().isEmpty(),"no early state/held/sound");
                            var doc=disk.read(CENTER).orElseThrow();check(saved(doc,pos(i)).equals(row(i))&&block(doc,pos(i))==initial(i),"no early Book/Page");
                            world.flush();world.flush();
                        }else use(input,i,seq++,0);
                        expect(world,i,state(i,true,false));check(world.blockEntity(pos(i)).orElseThrow().equals(updated(i)),"native saved Book/Page");
                        check(LiveAnalogOutputs.lecternSignal(true,updated(i).children())==(variant(i)==2?1:15),"post-insertion comparator strength");
                        check(order.equals(expected)&&world.state(hopper(i)).orElseThrow()==hopperState(true),"exact native order");
                        var packets=pubs.drain();check(packets.size()==1&&Arrays.equals(packets.getFirst().body(),packet(i,sound))&&packets.getFirst().except()==-1&&packets.getFirst().radius()==16,"registered source sound packet");
                        check(Objects.equals(inventory.held(),mode(i)==Mode.CREATIVE?book(i):null)&&stats.takeScored().isEmpty(),"native held spent only survival and no ITEM_USED");
                    }
                }
            }
            check(order.equals(expected),"all 24 physical lectern/24 below/sound order");
        }finally{try(var fs=Files.walk(dir)){for(var f:fs.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
        System.out.println("24 actual flags3 stock lectern insertions, 24 flags2 below hopper receipts, 24 exact registered book sound packets id "+sound+", default/plain/filtered writable page data, 12 survival spend and 12 creative retain, 11 controls, failed-write retry and cold Anvil reopen");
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
                    var rows=new ArrayList<Tag>();for(int i=0;i<TOTAL;i++)if(i!=MISSING)rows.add(row(i));
                    for(int i=0;i<COUNT;i++)rows.add(hopperRow(i));
                    f.put("block_entities",new ListTag(10,rows));
                }
                doc=doc.withTag(new CompoundTag(f));write(doc);
            }
            var decoded=SavedChunkFeed.decodeStock(doc,BOUNDS);
            return Optional.of(new FreshStockLighting.Full(decoded.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean ok)throws IOException{
            check(ok.get()&&Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()),"physical owner compare and save");
            if(refuse&&p.equals(CENTER)&&block(after,pos(0))==state(0,true,false)&&block(before,pos(0))==state(0,false,false)){
                refuse=false;throw new IOException("expected lectern insertion refusal");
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
