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

/** Native whole cake + ordinary stock candle through the actual block-use ingress. */
public final class StockCakeCandleOwnerTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final String DIM="minecraft:overworld";
    private static final String[] COLORS={"","white_","orange_","magenta_","light_blue_","yellow_","lime_","pink_","gray_","light_gray_","cyan_","purple_","blue_","brown_","green_","red_","black_"};
    private static final int COUNT=COLORS.length,GUARD=COUNT+6;
    private static final int STONE=R.blockStates().decode(new StringTag("minecraft:stone"));
    private static final Map<BlockPos,Integer> INITIAL=new LinkedHashMap<>();
    static{for(int i=0;i<=GUARD;i++){
        INITIAL.put(pos(i),cake(i>=COUNT&&i<GUARD?i-COUNT+1:0));INITIAL.put(pos(i).offset(0,-1,0),STONE);
    }}
    private static BlockPos pos(int i){return new BlockPos(2+(i%7)*2,6,2+(i/7)*2);}
    private static int slot(BlockPos pos){for(int i=0;i<=GUARD;i++)if(pos(i).equals(pos))return i;throw new AssertionError("unexpected edit "+pos);}
    private static int cake(int bites){return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:cake"),
            "properties",new CompoundTag(Map.of("bites",new StringTag(Integer.toString(bites)))))));}
    private static int cakeCandle(int i){return R.blockStates().decode(new StringTag("minecraft:"+COLORS[i]+"candle_cake"));}
    private static Stack candle(int i,int count){return new Stack(StockItemData.id("minecraft:"+COLORS[i]+"candle"),count,List.of());}
    private static int block(ChunkNbtDocument doc,BlockPos p)throws IOException{
        return SavedChunkFeed.decodeStock(doc,BOUNDS).world().block(p.x()&15,p.y(),p.z()&15);
    }
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static void expect(LivePlayWorld world,int i,int state){check(world.state(pos(i)).orElseThrow()==state,"sample state "+i);}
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
    private static byte[] sound(int i)throws IOException{
        var bytes=new ByteArrayOutputStream();var out=new DataOutputStream(bytes);int v=182+1;out.writeByte(120);
        while((v&~127)!=0){out.writeByte(v|128);v>>>=7;}
        out.writeByte(v);out.writeByte(4);var p=pos(i);
        out.writeInt(8*p.x()+4);out.writeInt(8*p.y()+4);out.writeInt(8*p.z()+4);
        out.writeFloat(1f);out.writeFloat(1f);out.writeLong(nativeSeed(i+1));return bytes.toByteArray();
    }
    private static void packet(List<LiveBlockPublications.Packet> rows,int i)throws IOException{
        check(rows.size()==1&&Arrays.equals(rows.getFirst().body(),sound(i))&&rows.getFirst().radius()==16
                &&rows.getFirst().except()==-1&&rows.getFirst().dimension().equals(DIM),"source-format registered broadcast "+i);
        check(LiveBlockPublications.packetsFor(rows,1,(d,p,l)->true,(d,p,r)->true).size()==1,"actor gets native sound");
        check(LiveBlockPublications.packetsFor(rows,2,(d,p,l)->true,(d,p,r)->true).size()==1,"peer gets native sound");
        check(LiveBlockPublications.packetsFor(rows,2,(d,p,l)->true,(d,p,r)->false).isEmpty(),"outside sound radius");
    }
    private record Edit(int slot,int flags,int state){}
    public static void main(String[] args)throws Exception{
        check(ScalarItemStacks.builtin().stockSoundId("minecraft:block.cake.add_candle")==182,"pinned registered sound");
        try(var resource=StockCakeCandleOwnerTest.class.getResourceAsStream("stock-candles-tag.tsv")){
            if(resource==null)throw new AssertionError("authenticated item tag fixture");
            var lines=new String(resource.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8).lines().toList();
            check(lines.size()==18&&lines.getFirst().equals("# sha256\tdc2341cd97a3d8dc1df1d442bacb0a911d1f81c25df08710eea0d7253415f345"),"pinned tag digest/count");
            for(int i=0;i<COUNT;i++)check(lines.get(i+1).equals("minecraft:"+COLORS[i]+"candle")
                    &&StockCakeCandles.cake(candle(i,1))==cakeCandle(i)&&StockCakeCandles.defaultCandleCake(cakeCandle(i)),"native tag/cake mapping "+i);
        }
        check(StockCakeCandles.WHOLE==cake(0),"whole cake exact default");
        var dir=Files.createTempDirectory("stock-cake-candle");var disk=new Columns(dir);var age=new AtomicLong();
        var files=new PlayerSaveFiles(dir.resolve("players/data"),java.time.Clock.systemUTC());var statFiles=new PlayerStatisticsFiles(dir);
        var player=new UUID(79,1);var prior=new CompoundTag(Map.of("DataVersion",new IntTag(PlayerSaveFiles.VERSION)));
        var edits=new ArrayList<Edit>();var expected=new ArrayList<Edit>();var order=new ArrayList<String>();var wantOrder=new ArrayList<String>();int seq=1;
        try{
            for(int pass=0;pass<2;pass++){
                var bref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];
                var pubs=new LiveBlockPublications();var seeds=pubs.soundSeeds(DIM);
                var inventory=new StockPlayInventoryOwner(null,0,()->true);var stats=statFiles.load(player,true).orElseGet(()->new PlayerStatistics(true));inventory.bindStatistics(stats);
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
                        int i=slot(at);edits.add(new Edit(i,wref[0].updateFlags(),e.block().stateId()));order.add("edit "+i);
                        try{check(block(disk.read(CENTER).orElseThrow(),at)==e.block().stateId(),"durable cake publication");}
                        catch(IOException failure){throw new UncheckedIOException(failure);}
                        check(inventory.held().equals(candle(i,2))&&stats.value("minecraft:used",StockItemData.name(candle(i,1).item()))==0,"native item effects after state");
                        bref[0].changed(e,wref[0].updateFlags());
                    });wref[0]=world;world.bind(sim);
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("no drops");}
                        public void event(BlockPos p,int id,int data){throw new AssertionError("no level event");}
                        public void sound(BlockPos p,String id){throw new AssertionError("direct sound holder");}
                        public void blockChanged(BlockPos p){throw new AssertionError("fluid effect");}
                        public void stockSound(BlockPos p,String id,float volume,float pitch){
                            int i=slot(p);check(edits.size()==i,"native registered sound before outward cake state");order.add("sound "+i);
                            try{check(block(disk.read(CENTER).orElseThrow(),p)==cakeCandle(i),"physical state durable before feedback");}
                            catch(IOException failure){throw new UncheckedIOException(failure);}
                            check(id.equals("minecraft:block.cake.add_candle"),"native registered cake sound");
                            check(inventory.held().equals(candle(i,2)),"native spend remains pending until state");
                            pubs.stockBlockSound(DIM,p,id,volume,pitch,seeds.getAsLong());
                        }
                    },new RandomGenerator(){public long nextLong(){throw new AssertionError("no level RNG");}},1,2,false,false,false);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);bref[0]=blocks;
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    if(pass==1){
                        for(int i=0;i<COUNT;i++){
                            expect(world,i,cakeCandle(i));check(stats.value("minecraft:used",StockItemData.name(candle(i,1).item()))==1,"cold used stat "+i);
                        }
                        for(int i=COUNT;i<GUARD;i++)expect(world,i,cake(i-COUNT+1));expect(world,GUARD,cake(0));
                        check(files.stockInventory().restore(files.load(player).orElseThrow().data()).menuSlot(36).equals(candle(COUNT-1,2)),"cold last creative candle count");
                        continue;
                    }
                    var motion=new AtomicReference<>(motion(GUARD,Mode.SURVIVAL));var protection=new AtomicBoolean();var sneaking=new AtomicBoolean();
                    var input=new LiveBlockUseIngress(world,blocks,inventory,motion::get,sneaking::get,0,32,
                            p->true,p->protection.get(),box->true,hand->{},null,false,MovementShapeCatalog.builtin(),player);
                    input.withPlayerEntity(1);inventory.inventory().setMenuSlot(36,candle(0,2));
                    use(input,GUARD,seq++,0);blocks.bindStockCakeCandles(); // unbound guard
                    protection.set(true);use(input,GUARD,seq++,0);protection.set(false);
                    motion.set(motion(GUARD,Mode.SPECTATOR));use(input,GUARD,seq++,0);
                    motion.set(motion(GUARD,Mode.ADVENTURE));use(input,GUARD,seq++,0);
                    motion.set(motion(GUARD,Mode.SURVIVAL));sneaking.set(true);use(input,GUARD,seq++,0);sneaking.set(false);
                    var paper=new Stack(StockItemData.id("minecraft:paper"),1,List.of());inventory.inventory().setMenuSlot(36,paper);
                    use(input,GUARD,seq++,0);check(inventory.held().equals(paper),"non-candle remains");
                    var patched=new Stack(candle(0,1).item(),1,List.of(new Change(Component.MAX_STACK_SIZE,new NumberValue(64))));
                    inventory.inventory().setMenuSlot(36,patched);use(input,GUARD,seq++,0);check(inventory.held().equals(patched),"unsupported patch remains");
                    inventory.inventory().setMenuSlot(36,null);inventory.inventory().setMenuSlot(45,candle(0,1));use(input,GUARD,seq++,1);
                    check(inventory.inventory().menuSlot(45).equals(candle(0,1)),"offhand remains");inventory.inventory().setMenuSlot(45,null);
                    expect(world,GUARD,cake(0));check(edits.isEmpty()&&pubs.drain().isEmpty(),"8 denied controls");
                    inventory.inventory().setMenuSlot(36,candle(0,2));
                    for(int i=COUNT;i<GUARD;i++){
                        motion.set(motion(i,Mode.SURVIVAL));use(input,i,seq++,0);expect(world,i,cake(i-COUNT+1));
                        check(inventory.held().equals(candle(0,2))&&edits.isEmpty()&&pubs.drain().isEmpty(),"already bitten cake does not take candle "+i);
                    }
                    for(int i=0;i<COUNT;i++){
                        var mode=(i%4)==0?Mode.CREATIVE:Mode.SURVIVAL;
                        if(i==0)mode=Mode.SURVIVAL;
                        motion.set(motion(i,mode));inventory.inventory().setMenuSlot(36,candle(i,2));
                        expected.add(new Edit(i,3,cakeCandle(i)));wantOrder.add("sound "+i);wantOrder.add("edit "+i);
                        if(i==0){
                            disk.refuse=true;
                            try{receive(input,i,seq,0);throw new AssertionError("expected cake write refusal");}
                            catch(UncheckedIOException failure){check(failure.getCause().getMessage().contains("expected cake candle refusal"),"specific failure");}
                            ack(input,seq++);
                            check(!disk.refuse&&edits.isEmpty()&&order.isEmpty()&&pubs.drain().isEmpty()&&inventory.held().equals(candle(i,2)),"no early state or sound/item on failure");
                            check(block(disk.read(CENTER).orElseThrow(),pos(i))==cake(0),"old physical cake");
                            world.flush();world.flush();
                        }else use(input,i,seq++,0);
                        expect(world,i,cakeCandle(i));check(edits.equals(expected)&&order.equals(wantOrder),"native sound/state order "+i);packet(pubs.drain(),i);
                        check(inventory.held().equals(candle(i,mode==Mode.CREATIVE?2:1))
                                &&stats.value("minecraft:used",StockItemData.name(candle(i,1).item()))==1,"native one spent/stat or creative retain "+i);
                    }
                    check(stats.takeScored().size()==COUNT,"17 actual ITEM_USED awards");
                    files.save(player,files.stockInventory().write(prior,inventory.inventory(),0));statFiles.save(player,stats);
                }
                var queues=TICKS.read(CENTER,disk.read(CENTER).orElseThrow().tag());check(queues.blocks().isEmpty()&&queues.fluids().isEmpty(),"no invented timers");
            }
            check(edits.equals(expected)&&edits.size()==COUNT&&order.equals(wantOrder),"exact cake candle receipts");
        }finally{try(var fs=Files.walk(dir)){for(var f:fs.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
        System.out.println("17 authenticated candle tag entries: 17 actual whole-cake flags3 states and sound-before-publication bodies, 17 ITEM_USED awards (13 spent/4 creative), 6 bitten cake controls + 8 refusal controls, failed-write retry and cold player/stat/Anvil reopen");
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
            if(refuse&&p.equals(CENTER)&&block(after,pos(0))==cakeCandle(0)&&block(before,pos(0))==cake(0)){
                refuse=false;throw new IOException("expected cake candle refusal");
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
