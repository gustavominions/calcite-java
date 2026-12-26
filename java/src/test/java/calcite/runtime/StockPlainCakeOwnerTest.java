package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.AuthoritativeMovement;
import calcite.game.AuthoritativeMovement.Mode;
import calcite.game.PlayerBlockUse;
import calcite.game.PlayDiggingBinding;
import calcite.game.Vec3;
import calcite.wire.PlayBlockUsePackets;
import calcite.wire.PlayRespawnPackets;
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

/** Actual ordinary cake bite, FoodData and player statistic owner. */
public final class StockPlainCakeOwnerTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final int[] START={0,5,0,2};
    private static final int STONE=R.blockStates().decode(new StringTag("minecraft:stone"));
    private static final Stack PAPER=new Stack(StockItemData.id("minecraft:paper"),3,List.of());
    private static final Map<BlockPos,Integer> INITIAL=new LinkedHashMap<>();
    static{for(int i=0;i<START.length;i++){
        INITIAL.put(pos(i),cake(START[i]));INITIAL.put(pos(i).offset(0,-1,0),STONE);
    }}
    private static BlockPos pos(int i){return new BlockPos(3+3*i,6,3);}
    private static int slot(BlockPos pos){for(int i=0;i<START.length;i++)if(pos(i).equals(pos))return i;throw new AssertionError("unexpected edit "+pos);}
    private static int cake(int bites){return bites==7?0:R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:cake"),
            "properties",new CompoundTag(Map.of("bites",new StringTag(Integer.toString(bites)))))));}
    private static int block(ChunkNbtDocument doc,BlockPos p)throws IOException{
        return SavedChunkFeed.decodeStock(doc,BOUNDS).world().block(p.x()&15,p.y(),p.z()&15);
    }
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static void expect(LivePlayWorld world,int i,int bites){check(world.state(pos(i)).orElseThrow()==cake(bites),"sample cake bites "+i+" "+bites);}
    private static int stat(PlayerStatistics s){return s.value("minecraft:custom","minecraft:eat_cake_slice");}
    private static boolean same(float a,float b){return Float.floatToRawIntBits(a)==Float.floatToRawIntBits(b);}
    private static void status(StockPlayVitals v,int food,float sat){check(v.status().food()==food&&same(v.status().saturation(),sat)&&same(v.status().health(),20f),"native FoodData "+v.status().food()+" "+v.status().saturation());}
    private static void health(StockPlayVitals v,int food,float sat,boolean sent)throws Exception{
        var pkt=v.tick(2,false);check(pkt.isPresent()==sent,"native health tracker dirty condition");
        if(sent){var value=PlayRespawnPackets.readHealth(pkt.orElseThrow());check(value.food()==food&&same(value.saturation(),sat)&&same(value.health(),20f),"actual health packet fields");}
    }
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
    private record Edit(int slot,int flags,int state){}
    public static void main(String[] args)throws Exception{
        for(int i=0;i<7;i++)check(StockCakeBites.next(cake(i))==cake(i+1),"native bite mapping "+i);
        check(!StockCakeBites.handles(0),"air cannot be eaten");
        var dir=Files.createTempDirectory("stock-plain-cake");var disk=new Columns(dir);var age=new AtomicLong();
        var files=new PlayerSaveFiles(dir.resolve("players/data"),java.time.Clock.systemUTC());var statFiles=new PlayerStatisticsFiles(dir);
        var player=new UUID(80,1);var prior=new CompoundTag(Map.of("DataVersion",new IntTag(PlayerSaveFiles.VERSION),"Health",new FloatTag(20),
                "foodLevel",new IntTag(4),"foodSaturationLevel",new FloatTag(0)));
        var edits=new ArrayList<Edit>();var expected=new ArrayList<Edit>();int seq=1;
        try{
            for(int pass=0;pass<2;pass++){
                var bref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];
                var inventory=new StockPlayInventoryOwner(null,0,()->true);var stats=statFiles.load(player,true).orElseGet(()->new PlayerStatistics(true));inventory.bindStatistics(stats);
                var motion=new AtomicReference<>(motion(2,Mode.SURVIVAL));
                var data=files.load(player).map(PlayerSaveFiles.Loaded::data).orElse(prior);
                var vitals=new StockPlayVitals(data,new LivePlayerEnvironment.Rules(true,true,true),()->motion.get().profile().mode());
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
                        int i=slot(at);edits.add(new Edit(i,wref[0].updateFlags(),e.block().stateId()));
                        try{check(block(disk.read(CENTER).orElseThrow(),at)==e.block().stateId(),"durable cake bite publication");}
                        catch(IOException failure){throw new UncheckedIOException(failure);}
                        check(stat(stats)==edits.size()-1,"native stat/ate applied after actual block state");
                        bref[0].changed(e,wref[0].updateFlags());
                    });wref[0]=world;world.bind(sim);
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("native last cake bite has no loot");}
                        public void event(BlockPos p,int id,int data){throw new AssertionError("no level event");}
                        public void sound(BlockPos p,String id){throw new AssertionError("sound");}
                        public void blockChanged(BlockPos p){throw new AssertionError("fluid effect");}
                        public void stockSound(BlockPos p,String id,float volume,float pitch){throw new AssertionError("stock sound");}
                    },new RandomGenerator(){public long nextLong(){throw new AssertionError("no level RNG");}},1,2,false,false,false);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);bref[0]=blocks;
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    if(pass==1){
                        expect(world,0,7);expect(world,1,7);expect(world,2,1);expect(world,3,3);
                        status(vitals,20,.4f);check(stat(stats)==11,"cold actual vitals/stat owner");
                        check(files.stockInventory().restore(data).menuSlot(36)==null,"cold final empty hand");continue;
                    }
                    var protection=new AtomicBoolean();var sneaking=new AtomicBoolean();
                    var input=new LiveBlockUseIngress(world,blocks,inventory,motion::get,sneaking::get,0,32,
                            p->true,p->protection.get(),box->true,hand->{},null,false,MovementShapeCatalog.builtin(),player);
                    input.withPlayerEntity(1);status(vitals,4,0);health(vitals,4,0,true);
                    use(input,2,seq++,0); // unbound
                    input.withCakeVitals(()->vitals);
                    protection.set(true);use(input,2,seq++,0);protection.set(false);
                    motion.set(motion(2,Mode.SPECTATOR));use(input,2,seq++,0);
                    motion.set(motion(2,Mode.ADVENTURE));use(input,2,seq++,0);
                    motion.set(motion(2,Mode.SURVIVAL));use(input,2,seq++,1);
                    inventory.inventory().setMenuSlot(36,PAPER);sneaking.set(true);use(input,2,seq++,0);sneaking.set(false);inventory.inventory().setMenuSlot(36,null);
                    status(vitals,4,0);expect(world,2,0);check(edits.isEmpty()&&stat(stats)==0,"6 denied controls");
                    vitals.status().setFood(20,5f);health(vitals,20,5f,true);use(input,2,seq++,0);expect(world,2,0);
                    status(vitals,20,5f);health(vitals,20,5f,false);check(stat(stats)==0,"full ordinary survival cannot eat");
                    vitals.status().setFood(4,0f);health(vitals,4,0,true);motion.set(motion(0,Mode.SURVIVAL));
                    float sat=0;int food=4;
                    for(int next=1;next<=7;next++){
                        expected.add(new Edit(0,3,cake(next)));
                        if(next==1){
                            disk.refuse=true;
                            try{receive(input,0,seq,0);throw new AssertionError("expected cake bite write refusal");}
                            catch(UncheckedIOException failure){check(failure.getCause().getMessage().contains("expected plain cake refusal"),"specific failure");}
                            ack(input,seq++);
                            check(!disk.refuse&&edits.isEmpty()&&stat(stats)==0,"failed bite silent");status(vitals,4,0);
                            check(block(disk.read(CENTER).orElseThrow(),pos(0))==cake(0),"old physical cake");world.flush();world.flush();
                        }else use(input,0,seq++,0);
                        food+=2;sat+=2f*.1f*2f;status(vitals,food,sat);health(vitals,food,sat,true);
                        expect(world,0,next);check(edits.equals(expected)&&stat(stats)==next,"native flags3 bite and last removal "+next);
                    }
                    use(input,0,seq++,0);status(vitals,food,sat);check(stat(stats)==7&&edits.equals(expected),"removed cake cannot act");
                    motion.set(motion(1,Mode.SURVIVAL));vitals.status().setFood(19,10f);health(vitals,19,10f,true);
                    expected.add(new Edit(1,3,cake(6)));use(input,1,seq++,0);expect(world,1,6);float capped=10f+.4f;
                    status(vitals,20,capped);health(vitals,20,capped,true);check(stat(stats)==8,"native food cap");
                    use(input,1,seq++,0);expect(world,1,6);status(vitals,20,capped);health(vitals,20,capped,false);
                    motion.set(motion(1,Mode.CREATIVE));expected.add(new Edit(1,3,0));use(input,1,seq++,0);expect(world,1,7);
                    capped+=.4f;status(vitals,20,capped);health(vitals,20,capped,false);check(stat(stats)==9,"creative full accepted, only saturation changed");
                    motion.set(motion(2,Mode.SURVIVAL));vitals.status().setFood(10,2f);health(vitals,10,2f,true);
                    inventory.inventory().setMenuSlot(36,PAPER);expected.add(new Edit(2,3,cake(1)));use(input,2,seq++,0);
                    expect(world,2,1);status(vitals,12,2.4f);health(vitals,12,2.4f,true);
                    check(inventory.held().equals(PAPER)&&stat(stats)==10,"ordinary non-candle held item does not get spent by cake");
                    inventory.inventory().setMenuSlot(36,null);
                    motion.set(motion(3,Mode.CREATIVE));vitals.status().setFood(20,0);health(vitals,20,0,true);
                    expected.add(new Edit(3,3,cake(3)));use(input,3,seq++,0);expect(world,3,3);status(vitals,20,.4f);health(vitals,20,.4f,true);
                    check(edits.equals(expected)&&stat(stats)==11&&stats.takeScored().size()==11,"native 11 actual custom awards");
                    check(stats.value("minecraft:used","minecraft:paper")==0,"no held ITEM_USED stat for cake bite");
                    var saved=files.stockInventory().write(StockPlayVitals.merge(prior,vitals.snapshot()),inventory.inventory(),0);
                    files.save(player,saved);statFiles.save(player,stats);
                }
                var queues=TICKS.read(CENTER,disk.read(CENTER).orElseThrow().tag());check(queues.blocks().isEmpty()&&queues.fluids().isEmpty(),"no invented timers");
            }
            check(edits.equals(expected)&&edits.size()==11,"exact plain cake receipts");
        }finally{try(var fs=Files.walk(dir)){for(var f:fs.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
        System.out.println("native plain cake: 11 actual flags3 bites (2 last removals), 11 eat_cake_slice awards, exact f32 FoodData and health packets incl full creative and saturation-zero gate, 9 denied/full/removed controls, failed-write retry and cold player/stat/Anvil reopen");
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
            if(refuse&&p.equals(CENTER)&&block(after,pos(0))==cake(1)&&block(before,pos(0))==cake(0)){
                refuse=false;throw new IOException("expected plain cake refusal");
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
