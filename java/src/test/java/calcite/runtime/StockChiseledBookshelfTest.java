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
import calcite.wire.ScalarItemStacks.WrittenBook;
import calcite.wire.StockItemEnchantments;
import calcite.wire.StockEnchantmentRegistry;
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

/** Native stock chiseled bookshelf actual face-slot insertion/removal. */
public final class StockChiseledBookshelfTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final String DIM="minecraft:overworld";
    private static final PlayerBlockUse.Face[] FACES={PlayerBlockUse.Face.NORTH,PlayerBlockUse.Face.EAST,PlayerBlockUse.Face.SOUTH,PlayerBlockUse.Face.WEST};
    private static final int COUNT=24,GUARD=COUNT,FULL=COUNT+1,MALFORMED=COUNT+2,TOTAL=COUNT+3;
    private static final String[] BOOKS={"book","writable_book","written_book","enchanted_book","knowledge_book"};
    private static final int BOOK=StockItemData.id("minecraft:book"),STONE_ITEM=StockItemData.id("minecraft:stone");
    private static final Stack PAPER=new Stack(StockItemData.id("minecraft:paper"),1,List.of());
    private static final int STONE=R.blockStates().decode(new StringTag("minecraft:stone"));
    private static final Map<BlockPos,Integer> INITIAL=new LinkedHashMap<>();
    private static final BlockPos COMP=pos(0).offset(-1,0,0);
    static{
        for(int i=0;i<TOTAL;i++){INITIAL.put(pos(i),state(i,false));INITIAL.put(pos(i).offset(0,-1,0),STONE);}
        INITIAL.put(COMP,comparator(false));INITIAL.put(COMP.offset(0,-1,0),STONE);
    }
    private static BlockPos pos(int i){int k=i%16;return new BlockPos(2+4*(k%4),6+16*(i/16),2+4*(k/4));}
    private static int slot(BlockPos p){for(int i=0;i<TOTAL;i++)if(pos(i).equals(p))return i;return -1;}
    private static int target(int i){return i<COUNT?i/4:i==FULL?0:1;}
    private static int keep(int i){return (target(i)+3)%6;}
    private static int state(int i,boolean inserted){
        var props=new LinkedHashMap<String,Tag>();props.put("facing",new StringTag(FACES[i%4].name().toLowerCase(Locale.ROOT)));
        for(int slot=0;slot<6;slot++)props.put("slot_"+slot+"_occupied",new StringTag(Boolean.toString(slot==keep(i)||slot==target(i)&&(inserted||i==FULL||i==MALFORMED))));
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:chiseled_bookshelf"),"properties",new CompoundTag(props))));
    }
    private static int comparator(boolean powered){return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:comparator"),"properties",new CompoundTag(Map.of("facing",new StringTag("east"),"mode",new StringTag("compare"),"powered",new StringTag(Boolean.toString(powered)))))));}
    private static CompoundTag base(BlockPos p,String kind){return new CompoundTag(Map.of("id",new StringTag("minecraft:"+kind),"x",new IntTag(p.x()),"y",new IntTag(p.y()),"z",new IntTag(p.z())));}
    private static CompoundTag comparatorRow(int signal){var f=new LinkedHashMap<>(base(COMP,"comparator").children());f.put("OutputSignal",new IntTag(signal));return new CompoundTag(f);}
    private static Mode mode(int i){return i<12?Mode.SURVIVAL:Mode.CREATIVE;}
    private static Stack book(int i){
        int type=i%BOOKS.length;
        var patch=switch(type){
            case 1->List.of(new Change(Component.WRITABLE_BOOK,new WritableBook(List.of(new BookText("shelf π","filter")))));
            case 2->List.of(new Change(Component.WRITTEN_BOOK,new WrittenBook(new BookText("title",null),"author",0,List.of(new BookText("page",null)),false)));
            case 3->List.of(new Change(Component.STORED_ENCHANTMENTS,new ScalarItemStacks.EnchantmentValue(StockEnchantmentRegistry.builtin().index("minecraft:unbreaking"),1)));
            default->List.<Change>of();
        };
        return new Stack(StockItemData.id("minecraft:"+BOOKS[type]),1,patch);
    }
    private static Stack held(int i){var b=book(i);return b.item()==BOOK?new Stack(BOOK,3,List.of()):b;}
    private static CompoundTag entry(int slot,Stack stack){
        try{var f=new LinkedHashMap<>(StockItemData.toSavedPlay(stack).children());f.put("Slot",new ByteTag((byte)slot));return new CompoundTag(f);}
        catch(IOException failure){throw new UncheckedIOException(failure);}
    }
    private static CompoundTag row(int i,boolean inserted,int last){
        var rows=new ArrayList<Tag>();
        for(int slot=0;slot<6;slot++){
            if(slot==keep(i))rows.add(entry(slot,new Stack(BOOK,1,List.of())));
            if(slot==target(i)&&(inserted||i==FULL))rows.add(entry(slot,book(i)));
        }
        var f=new LinkedHashMap<>(base(pos(i),"chiseled_bookshelf").children());
        f.put("Items",new ListTag(10,rows));f.put("last_interacted_slot",new IntTag(last));
        return new CompoundTag(f);
    }
    private static CompoundTag saved(ChunkNbtDocument doc,BlockPos p){return ((ListTag)doc.tag().children().get("block_entities")).elements().stream().map(t->(CompoundTag)t)
                .filter(t->new IntTag(p.x()).equals(t.children().get("x"))&&new IntTag(p.y()).equals(t.children().get("y"))&&new IntTag(p.z()).equals(t.children().get("z"))).findFirst().orElseThrow();}
    private static String sound(int i,boolean remove){return "minecraft:block.chiseled_bookshelf."+(remove?"pickup":"insert")+(i%BOOKS.length==3?".enchanted":"");}
    private static int block(ChunkNbtDocument doc,BlockPos p)throws IOException{
        return SavedChunkFeed.decodeStock(doc,BOUNDS).world().block(p.x()&15,p.y(),p.z()&15);
    }
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static void expect(LivePlayWorld world,int i,int s){check(world.state(pos(i)).orElseThrow()==s,"sample state "+i);}
    private static AuthoritativeMovement.Snapshot motion(int i,Mode mode){
        var p=pos(i);var face=FACES[i%4];var front=face.neighbor(p);var at=new Vec3(front.x()+.5,p.y(),front.z()+.5);var zero=new Vec3(0,0,0);
        var physics=new AuthoritativeMovement.Physics(at,zero,true,false,false,false,null,false);
        return new AuthoritativeMovement.Snapshot(physics,new AuthoritativeMovement.Angles(0,0),
                new AuthoritativeMovement.Profile(mode,AuthoritativeMovement.Abilities.SURVIVAL,
                        AuthoritativeMovement.Posture.ON_FOOT,AuthoritativeMovement.Body.PLAYER),
                at,at,zero,0,0,0,false,0,true,false);
    }
    private static void receive(LiveBlockUseIngress input,int i,int seq,int hand,boolean wrongFace)throws IOException{
        int slot=target(i),row=slot/3,col=slot%3;float across=(col+.5f)/3f,y=1f-(row+.5f)/2f;
        var face=FACES[i%4];float x=.5f,z=.5f;
        switch(face){
            case NORTH->{x=1f-across;z=0f;}
            case SOUTH->{x=across;z=1f;}
            case WEST->{x=0f;z=across;}
            case EAST->{x=1f;z=1f-across;}
            default->throw new AssertionError(face);
        }
        input.receive(PlayBlockUsePackets.write(new PlayBlockUsePackets.UseItemOn(hand,pos(i).pack(),
                (wrongFace?PlayerBlockUse.Face.UP:face).ordinal(),x,wrongFace?1f:y,z,false,false,seq)),ignored->{},CENTER::equals);
    }
    private static void ack(LiveBlockUseIngress input,int seq)throws IOException{
        var acks=new ArrayList<byte[]>();input.beginTick(acks::add);
        check(acks.size()==1&&Arrays.equals(acks.getFirst(),PlayDiggingBinding.ack(seq)),"sequence acknowledged "+seq);
    }
    private static void use(LiveBlockUseIngress input,int i,int seq,int hand)throws IOException{receive(input,i,seq,hand,false);ack(input,seq);}
    private static long nativeSeed(int n){
        long z=n*0x9e3779b97f4a7c15L;z=(z^(z>>>30))*0xbf58476d1ce4e5b9L;
        z=(z^(z>>>27))*0x94d049bb133111ebL;return z^(z>>>31);
    }


    private static byte[] packet(int i,int order,boolean remove)throws IOException{
        var bytes=new ByteArrayOutputStream();var out=new DataOutputStream(bytes);int id=(remove?264:262)+(i%BOOKS.length==3?1:0);check(ScalarItemStacks.builtin().stockSoundId(sound(i,remove))==id,"pinned four shelf sounds");int v=id+1;out.writeByte(120);
        while((v&~127)!=0){out.writeByte(v|128);v>>>=7;}
        out.writeByte(v);out.writeByte(4);var p=pos(i);out.writeInt(8*p.x()+4);out.writeInt(8*p.y()+4);out.writeInt(8*p.z()+4);
        out.writeFloat(1f);out.writeFloat(1f);out.writeLong(nativeSeed(order));return bytes.toByteArray();
    }
    private static int stat(PlayerStatistics s,int i){return s.value("minecraft:used",StockItemData.name(book(i).item()));}
    private static int inventoryCount(StockPlayInventoryOwner inventory,Stack book){
        int total=0;for(int n=0;n<36;n++){
            var s=inventory.inventory().menuSlot(n+9);
            if(s!=null&&s.item()==book.item()&&s.patch().equals(book.patch()))total+=s.count();
        }
        return total;
    }
    private record Edit(int i,boolean inserted){}
    public static void main(String[] args)throws Exception{
        if(args.length!=2)throw new IllegalArgumentException("pinned registry snapshot and feature facts");
        var facts=StockFluidFacts.open(Path.of(args[1]));
        var registry=PinnedVanillaRegistrySnapshot.load(Path.of(args[0]));var tag=ConfigurationPackets.readTags(registry.tagPacket()).stream()
                .filter(t->t.registry().equals("minecraft:item")).flatMap(t->t.tags().stream()).filter(t->t.name().equals("minecraft:bookshelf_books")).findFirst().orElseThrow();
        check(Set.copyOf(tag.ids()).equals(Arrays.stream(BOOKS).map(n->StockItemData.id("minecraft:"+n)).collect(java.util.stream.Collectors.toSet())),"pinned five book types");
        var dir=Files.createTempDirectory("stock-bookshelf-use");var disk=new Columns(dir);var age=new AtomicLong();
        var player=new UUID(88,1);var edits=new ArrayList<Edit>();var expected=new ArrayList<Edit>();int seq=1;
        var stats=new PlayerStatistics(true);var comparatorUpdates=new AtomicInteger();
        try{
            for(int pass=0;pass<2;pass++){
                var bref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];var motion=new AtomicReference<>(motion(GUARD,Mode.SURVIVAL));
                var inventory=new StockPlayInventoryOwner(null,0,()->true);inventory.bindStatistics(stats);
                var pubs=new LiveBlockPublications();var seeds=pubs.soundSeeds(DIM);var sounds=new AtomicInteger();
                try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                            new TicketedStockSimulation.Hooks(){
                                public void block(calcite.game.ScheduledBlockTicks.Owned t){check(t.tick().position().equals(COMP),"only actual comparator");bref[0].tick(t.tick().kind(),t.tick().position());}
                                public void fluid(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError("fluid tick");}
                                public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long t)throws IOException{wref[0].saveTicks(p,q,t,TICKS);}
                            },age::get)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new Ticket(Type.FORCED,31))));
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var world=new LivePlayWorld(level,false,e->{
                        if(e.block()==null)return;var q=calcite.world.BlockPos.unpack(e.block().packedPosition());var p=new BlockPos(q.x(),q.y(),q.z());int i=slot(p);
                        if(p.equals(COMP)){check(e.block().stateId()==comparator(true),"native actual powered comparator");comparatorUpdates.incrementAndGet();}
                        else{
                            check(i>=0&&i<COUNT&&wref[0].updateFlags()==3,"source flags3 shelf receipt");
                            boolean inserted=e.block().stateId()==state(i,true);edits.add(new Edit(i,inserted));
                            try{var doc=disk.read(CENTER).orElseThrow();check(block(doc,p)==state(i,inserted)&&saved(doc,p).equals(row(i,inserted,target(i))),"atomic exact Items+last_interacted_slot+state");}
                            catch(IOException failure){throw new UncheckedIOException(failure);}
                            var projected=level.full(CENTER).orElseThrow().packet().blockEntities().stream().filter(t->t.x()==p.x()&&t.y()==p.y()&&t.z()==p.z()).findFirst().orElseThrow();
                            check(projected.data()==null&&projected.kind()==R.blockEntityType("minecraft:chiseled_bookshelf"),"ordinary public BE hides book content");
                            check(Objects.equals(inventory.held(),inserted?held(i):null),"no early handover");
                        }
                        bref[0].changed(e,wref[0].updateFlags());
                    });wref[0]=world;world.bind(sim);
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),facts,new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("no drop");}
                        public void event(BlockPos p,int id,int data){throw new AssertionError("no event");}
                        public void sound(BlockPos p,String id){throw new AssertionError("registered holder only");}
                        public void blockChanged(BlockPos p){throw new AssertionError("fluid effect");}
                        public void stockSound(BlockPos p,String id,float volume,float pitch){
                            int i=slot(p);boolean remove=!edits.getLast().inserted;
                            check(edits.size()==sounds.incrementAndGet()&&edits.getLast().i==i&&id.equals(StockChiseledBookshelfTest.sound(i,remove)),"native state then sound");
                            check(Objects.equals(inventory.held(),remove?null:held(i)),"sound before handover");
                            pubs.stockBlockSound(DIM,p,id,volume,pitch,seeds.getAsLong());
                        }
                    },new RandomGenerator(){public long nextLong(){throw new AssertionError("no level RNG");}},1,2,false,false,false);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);bref[0]=blocks;
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    if(pass==1){for(int i=0;i<COUNT;i++){expect(world,i,state(i,false));check(world.blockEntity(pos(i)).orElseThrow().equals(row(i,false,target(i))),"cold book row");}
                        for(int i=COUNT;i<TOTAL;i++){expect(world,i,state(i,false));check(world.blockEntity(pos(i)).orElseThrow().equals(row(i,false,-1)),"cold unchanged control");}
                        check(world.state(COMP).orElseThrow()==comparator(true)&&world.blockEntity(COMP).orElseThrow().equals(comparatorRow(1)),"cold physical comparator");
                        continue;
                    }
                    var protect=new AtomicBoolean();var input=new LiveBlockUseIngress(world,blocks,inventory,motion::get,()->false,0,32,p->true,p->protect.get(),box->true,hand->{},null,false,MovementShapeCatalog.builtin(),player);input.withPlayerEntity(1);
                    inventory.inventory().setMenuSlot(36,held(0));use(input,GUARD,seq++,0);blocks.bindStockCakeCandles();
                    protect.set(true);use(input,GUARD,seq++,0);protect.set(false);
                    motion.set(motion(GUARD,Mode.SPECTATOR));use(input,GUARD,seq++,0);
                    motion.set(motion(GUARD,Mode.ADVENTURE));use(input,GUARD,seq++,0);
                    motion.set(motion(GUARD,Mode.SURVIVAL));use(input,GUARD,seq++,1);
                    receive(input,GUARD,seq,0,true);ack(input,seq++);
                    inventory.inventory().setMenuSlot(36,PAPER);use(input,GUARD,seq++,0);
                    motion.set(motion(MALFORMED,Mode.SURVIVAL));use(input,MALFORMED,seq++,0);
                    motion.set(motion(FULL,Mode.SURVIVAL));for(int n=9;n<=44;n++)inventory.inventory().setMenuSlot(n,new Stack(STONE_ITEM,64,List.of()));use(input,FULL,seq++,0);
                    check(edits.isEmpty()&&pubs.drain().isEmpty()&&stats.takeScored().isEmpty(),"9 controls no early updates");
                    for(int n=9;n<=44;n++)inventory.inventory().setMenuSlot(n,null);
                    for(int i=0;i<COUNT;i++){
                        motion.set(motion(i,mode(i)));inventory.inventory().setMenuSlot(36,held(i));int prior=stat(stats,i);expected.add(new Edit(i,true));
                        if(i==0){
                            disk.refuse=true;
                            try{receive(input,i,seq,0,false);throw new AssertionError("expected write refusal");}
                            catch(UncheckedIOException failure){check(failure.getCause().getMessage().contains("expected bookshelf insertion refusal"),"specific failure");}
                            ack(input,seq++);check(edits.isEmpty()&&stats.takeScored().isEmpty()&&inventory.held().equals(held(i))&&pubs.drain().isEmpty(),"no early state/sound/spend/stat");
                            var doc=disk.read(CENTER).orElseThrow();check(block(doc,pos(i))==state(i,false)&&saved(doc,pos(i)).equals(row(i,false,-1)),"no early book row");
                            world.flush();world.flush();
                        }else use(input,i,seq++,0);
                        expect(world,i,state(i,true));check(edits.equals(expected)&&stat(stats,i)==prior+1,"exact stat/state");
                        int count=held(i).count()-(mode(i)==Mode.CREATIVE?0:1);
                        check(count==0?inventory.held()==null:inventory.held().count()==count,"native spend/retain");
                        var packets=pubs.drain();check(packets.size()==1&&Arrays.equals(packets.getFirst().body(),packet(i,2*i+1,false)),"native insert registered packet");
                        if(i==0){check(world.hasBlockTick(R.blockStates().decode(new StringTag("minecraft:comparator")),COMP),"actual comparator wake");age.set(2);sim.tickAt(true,age.get(),0);
                            check(world.blockEntity(COMP).orElseThrow().equals(comparatorRow(1))&&comparatorUpdates.get()==1,"actual last_interacted_slot comparator output");}
                        inventory.inventory().setMenuSlot(36,null);int before=inventoryCount(inventory,book(i));expected.add(new Edit(i,false));
                        use(input,i,seq++,0);expect(world,i,state(i,false));check(edits.equals(expected)&&stat(stats,i)==prior+1&&inventoryCount(inventory,book(i))==before+1,"native remove give no extra stat");
                        packets=pubs.drain();check(packets.size()==1&&Arrays.equals(packets.getFirst().body(),packet(i,2*i+2,true)),"native pickup registered packet");
                        inventory.inventory().setMenuSlot(36,null);use(input,i,seq++,0);check(edits.equals(expected)&&pubs.drain().isEmpty(),"repeat quiet empty slot");
                    }
                }
            }
            check(edits.equals(expected)&&edits.size()==48&&comparatorUpdates.get()==1,"48 actual flags3 transitions and one real comparator");
        }finally{try(var fs=Files.walk(dir)){for(var f:fs.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
        System.out.println("24 native face slots × insertion/removal = 48 flags3 atomic shelf receipts, 48 registered sounds, 24 actual ITEM_USED, 24 actual inventory gives, 5 book kinds, one native comparator output, 9 controls/repeat quiet, failed-write retry + cold Anvil");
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
                    var rows=new ArrayList<Tag>();for(int i=0;i<TOTAL;i++)rows.add(row(i,false,-1));
                    rows.add(comparatorRow(0));f.put("block_entities",new ListTag(10,rows));
                }
                doc=doc.withTag(new CompoundTag(f));write(doc);
            }
            var decoded=SavedChunkFeed.decodeStock(doc,BOUNDS);
            return Optional.of(new FreshStockLighting.Full(decoded.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean ok)throws IOException{
            check(ok.get()&&Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()),"physical owner compare and save");
            if(refuse&&p.equals(CENTER)&&block(after,pos(0))==state(0,true)&&block(before,pos(0))==state(0,false)){
                refuse=false;throw new IOException("expected bookshelf insertion refusal");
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
