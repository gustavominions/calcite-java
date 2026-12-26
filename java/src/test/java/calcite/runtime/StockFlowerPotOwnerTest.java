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

/** Source-backed ordinary flower pot insertion, quiet use and extraction. */
public final class StockFlowerPotOwnerTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final List<String> PLANTS=List.of("torchflower","oak_sapling","spruce_sapling","birch_sapling","jungle_sapling","acacia_sapling",
            "cherry_sapling","dark_oak_sapling","pale_oak_sapling","poplar_sapling","mangrove_propagule","fern","dandelion","golden_dandelion",
            "poppy","blue_orchid","allium","azure_bluet","red_tulip","orange_tulip","white_tulip","pink_tulip","oxeye_daisy","cornflower",
            "lily_of_the_valley","wither_rose","red_mushroom","brown_mushroom","dead_bush","cactus","bamboo","crimson_fungus","warped_fungus",
            "crimson_roots","warped_roots","azalea","flowering_azalea","open_eyeblossom","closed_eyeblossom");
    private static final int COUNT=PLANTS.size(),GUARD=COUNT,OVERFLOW=COUNT+1;
    private static final int EMPTY=R.blockStates().decode(new StringTag("minecraft:flower_pot"));
    private static final int STONE=R.blockStates().decode(new StringTag("minecraft:stone"));
    private static final Stack PAPER=new Stack(StockItemData.id("minecraft:paper"),64,List.of());
    private static final Map<BlockPos,Integer> INITIAL=new LinkedHashMap<>();
    static{for(int i=0;i<COUNT+2;i++){
        INITIAL.put(pos(i),i==OVERFLOW?potted(0):EMPTY);INITIAL.put(pos(i).offset(0,-1,0),STONE);
    }}
    private static BlockPos pos(int i){return new BlockPos(2+(i%7)*2,6,2+(i/7)*2);}
    private static int slot(BlockPos pos){for(int i=0;i<COUNT+2;i++)if(pos(i).equals(pos))return i;throw new AssertionError("unexpected edit "+pos);}
    private static int potted(int i){String p=PLANTS.get(i);return R.blockStates().decode(new StringTag("minecraft:potted_"+
            (p.equals("azalea")||p.equals("flowering_azalea")?p+"_bush":p)));}
    private static Stack plant(int i,int count){return new Stack(StockItemData.id("minecraft:"+PLANTS.get(i)),count,List.of());}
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
                PlayerBlockUse.Face.UP.ordinal(),.5f,.2f,.5f,false,false,seq)),ignored->{},CENTER::equals);
    }
    private static void ack(LiveBlockUseIngress input,int seq)throws IOException{
        var acks=new ArrayList<byte[]>();input.beginTick(acks::add);
        check(acks.size()==1&&Arrays.equals(acks.getFirst(),PlayDiggingBinding.ack(seq)),"sequence acknowledged "+seq);
    }
    private static void use(LiveBlockUseIngress input,int i,int seq,int hand)throws IOException{receive(input,i,seq,hand);ack(input,seq);}
    private record Edit(int slot,int flags,int state){}
    private static void clear(StockPlayInventoryOwner inv){for(int n=9;n<=45;n++)inv.inventory().setMenuSlot(n,null);}
    private static int pottedStat(PlayerStatistics stats){return stats.value("minecraft:custom","minecraft:pot_flower");}
    private static void save(PlayerSaveFiles files,PlayerStatisticsFiles statFiles,UUID player,CompoundTag prior,
            StockPlayInventoryOwner inventory,PlayerStatistics stats)throws IOException{
        files.save(player,files.stockInventory().write(prior,inventory.inventory(),0));statFiles.save(player,stats);
        check(files.stockInventory().restore(files.load(player).orElseThrow().data()).snapshot(0).equals(inventory.inventory().snapshot(0)),"physical player inventory");
        check(pottedStat(statFiles.load(player,true).orElseThrow())==pottedStat(stats),"physical potted statistics");
    }
    public static void main(String[] args)throws Exception{
        check(COUNT==39&&StockFlowerPots.EMPTY==EMPTY,"pinned pot registry size");
        for(int i=0;i<COUNT;i++){
            check(StockFlowerPots.handles(potted(i))&&StockFlowerPots.potted(plant(i,1))==potted(i)
                    &&StockFlowerPots.plant(potted(i)).equals(plant(i,1)),"native pot_plant aliases/mapping "+i);
        }
        check(StockFlowerPots.potted(PAPER)==-1&&StockFlowerPots.plant(EMPTY)==null,"empty/nonplant mapping");
        var dir=Files.createTempDirectory("stock-flower-pot");var disk=new Columns(dir);var age=new AtomicLong();
        var files=new PlayerSaveFiles(dir.resolve("players/data"),java.time.Clock.systemUTC());var statFiles=new PlayerStatisticsFiles(dir);
        var player=new UUID(77,1);var prior=new CompoundTag(Map.of("DataVersion",new IntTag(PlayerSaveFiles.VERSION)));
        var edits=new ArrayList<Edit>();var expected=new ArrayList<Edit>();int seq=1;
        try{
            for(int pass=0;pass<3;pass++){
                var bref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];
                var inventory=new StockPlayInventoryOwner(null,0,()->true);
                var stats=statFiles.load(player,true).orElseGet(()->new PlayerStatistics(true));inventory.bindStatistics(stats);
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
                        try{check(block(disk.read(CENTER).orElseThrow(),at)==e.block().stateId(),"durable pot publication");}
                        catch(IOException failure){throw new UncheckedIOException(failure);}
                        bref[0].changed(e,wref[0].updateFlags());
                    });wref[0]=world;world.bind(sim);
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("no drops in scope");}
                        public void event(BlockPos p,int id,int data){throw new AssertionError("level events");}
                        public void sound(BlockPos p,String id){throw new AssertionError("sound");}
                        public void blockChanged(BlockPos p){throw new AssertionError("fluid effect");}
                        public void stockSound(BlockPos p,String id,float volume,float pitch){throw new AssertionError("stock sound");}
                    },new RandomGenerator(){public long nextLong(){throw new AssertionError("no level draw");}},1,2,false,false,false);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);bref[0]=blocks;
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    var motion=new AtomicReference<>(motion(GUARD,Mode.SURVIVAL));var protection=new AtomicBoolean();var sneaking=new AtomicBoolean();
                    var swings=new AtomicInteger();var input=new LiveBlockUseIngress(world,blocks,inventory,motion::get,sneaking::get,0,32,
                            p->true,p->protection.get(),box->true,hand->swings.incrementAndGet(),null,false,MovementShapeCatalog.builtin(),player);
                    input.withPlayerEntity(1);
                    if(pass==0){
                        inventory.inventory().setMenuSlot(36,plant(0,2));use(input,GUARD,seq++,0); // unbound
                        blocks.bindStockFlowerPots();
                        protection.set(true);use(input,GUARD,seq++,0);protection.set(false);
                        motion.set(motion(GUARD,Mode.SPECTATOR));use(input,GUARD,seq++,0);
                        motion.set(motion(GUARD,Mode.ADVENTURE));use(input,GUARD,seq++,0);
                        motion.set(motion(GUARD,Mode.SURVIVAL));sneaking.set(true);use(input,GUARD,seq++,0);sneaking.set(false);
                        var patched=new Stack(plant(0,1).item(),1,List.of(new Change(Component.MAX_STACK_SIZE,new NumberValue(64))));
                        inventory.inventory().setMenuSlot(36,patched);use(input,GUARD,seq++,0);
                        check(inventory.held().equals(patched),"patched plant refusal");
                        inventory.inventory().setMenuSlot(36,null);inventory.inventory().setMenuSlot(45,plant(0,1));use(input,GUARD,seq++,1);
                        check(inventory.inventory().menuSlot(45).equals(plant(0,1)),"unowned offhand refusal");
                        clear(inventory);inventory.inventory().setMenuSlot(36,PAPER);int before=swings.get();use(input,GUARD,seq++,0);
                        check(swings.get()==before&&inventory.held().equals(PAPER),"empty pot + nonplant quiet");
                        check(edits.isEmpty()&&pottedStat(stats)==0,"8 refusals/quiet no state/stat");
                        for(int i=0;i<COUNT;i++){
                            clear(inventory);var mode=(i%5)==0&&i!=0?Mode.CREATIVE:Mode.SURVIVAL;
                            motion.set(motion(i,mode));inventory.inventory().setMenuSlot(36,plant(i,2));
                            expected.add(new Edit(i,3,potted(i)));
                            if(i==0){
                                disk.failAt=i;disk.failBefore=EMPTY;disk.failAfter=potted(i);
                                try{receive(input,i,seq,0);throw new AssertionError("expected plant write refusal");}
                                catch(UncheckedIOException failure){check(failure.getCause().getMessage().contains("expected pot storage refusal"),"specific insertion failure");}
                                ack(input,seq++);
                                check(edits.isEmpty()&&pottedStat(stats)==0&&inventory.held().equals(plant(i,2)),"no early item/plant/stat on failure");
                                check(block(disk.read(CENTER).orElseThrow(),pos(i))==EMPTY,"old physical pot");
                                world.flush();world.flush();
                            }else use(input,i,seq++,0);
                            expect(world,i,potted(i));check(edits.equals(expected),"native flags3 insertion order "+i);
                            check(inventory.held().equals(plant(i,mode==Mode.CREATIVE?2:1)),"native spent vs creative retain "+i);
                            check(pottedStat(stats)==i+1&&stats.value("minecraft:used","minecraft:"+PLANTS.get(i))==0,"only pot_flower counted "+i);
                            var held=inventory.held();int oldSwing=swings.get();use(input,i,seq++,0);
                            check(edits.equals(expected)&&inventory.held().equals(held)&&pottedStat(stats)==i+1&&swings.get()==oldSwing,"full pot with plant consumed quietly "+i);
                        }
                        check(stats.takeScored().size()==COUNT,"39 actual stat owner awards");save(files,statFiles,player,prior,inventory,stats);
                    }else if(pass==1){
                        for(int i=0;i<COUNT;i++)expect(world,i,potted(i));
                        check(files.stockInventory().restore(files.load(player).orElseThrow().data()).menuSlot(36).equals(plant(COUNT-1,1))
                                &&pottedStat(stats)==COUNT,"cold player remainder and stats");
                        blocks.bindStockFlowerPots();
                        for(int i=0;i<COUNT;i++){
                            clear(inventory);motion.set(motion(i,Mode.SURVIVAL));
                            int resultSlot;
                            if((i%3)==0){inventory.inventory().setMenuSlot(36,PAPER);inventory.inventory().setMenuSlot(45,plant(i,1));resultSlot=45;}
                            else if((i%3)==1){inventory.inventory().setMenuSlot(37,plant(i,1));resultSlot=37;}
                            else resultSlot=36;
                            expected.add(new Edit(i,3,EMPTY));
                            if(i==0){
                                disk.failAt=i;disk.failBefore=potted(i);disk.failAfter=EMPTY;
                                try{receive(input,i,seq,0);throw new AssertionError("expected extraction storage refusal");}
                                catch(UncheckedIOException failure){check(failure.getCause().getMessage().contains("expected pot storage refusal"),"specific extraction failure");}
                                ack(input,seq++);
                                check(edits.size()==COUNT&&inventory.inventory().menuSlot(resultSlot).equals(plant(i,1)),"no early return on failure");
                                check(block(disk.read(CENTER).orElseThrow(),pos(i))==potted(i),"old physical full pot");
                                world.flush();world.flush();
                            }else use(input,i,seq++,0);
                            expect(world,i,EMPTY);check(edits.equals(expected),"native empty flags3 "+i);
                            check(inventory.inventory().menuSlot(resultSlot).equals(plant(i,(i%3)==2?1:2)),"native offhand/slot merge or first free "+i);
                            check(pottedStat(stats)==COUNT,"extraction does not count pot_flower");
                        }
                        clear(inventory);for(int n=9;n<=44;n++)inventory.inventory().setMenuSlot(n,PAPER);
                        motion.set(motion(OVERFLOW,Mode.SURVIVAL));use(input,OVERFLOW,seq++,0);
                        expect(world,OVERFLOW,potted(0));check(edits.equals(expected),"survival overflow refused: no fake toss");
                        motion.set(motion(OVERFLOW,Mode.CREATIVE));use(input,OVERFLOW,seq++,0);
                        expected.add(new Edit(OVERFLOW,3,EMPTY));expect(world,OVERFLOW,EMPTY);check(edits.equals(expected),"creative unfit add discarded natively");
                        for(int n=9;n<=44;n++)check(inventory.inventory().menuSlot(n).equals(PAPER),"creative full inventory unchanged");
                        check(stats.takeScored().isEmpty()&&pottedStat(stats)==COUNT,"no extraction awards");
                        save(files,statFiles,player,prior,inventory,stats);
                    }else{
                        for(int i=0;i<COUNT+2;i++)expect(world,i,EMPTY);
                        check(pottedStat(stats)==COUNT,"cold final stat");
                        var loaded=files.stockInventory().restore(files.load(player).orElseThrow().data());
                        for(int n=9;n<=44;n++)check(loaded.menuSlot(n).equals(PAPER),"cold creative inventory unchanged");
                    }
                }
                var queues=TICKS.read(CENTER,disk.read(CENTER).orElseThrow().tag());check(queues.blocks().isEmpty()&&queues.fluids().isEmpty(),"no invented timers");
            }
            check(edits.equals(expected)&&edits.size()==79,"39 insertions, 39 returns and 1 creative discard");
        }finally{try(var fs=Files.walk(dir)){for(var f:fs.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
        System.out.println("39 stock potted plant mappings: 79 actual flags3 item-use/return receipts, 39 full-pot quiet uses, 8 refusals/empty quiet, exact 39 pot_flower awards, ordinary merge order, creative discard, 2 write retries and cold player/stat/Anvil reopen");
    }
    private static final class Columns implements TicketedStockChunks.Storage {
        private final Path dir;
        int failAt=-1,failBefore,failAfter;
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
            if(failAt>=0&&p.equals(CENTER)&&block(after,pos(failAt))==failAfter&&block(before,pos(failAt))==failBefore){
                failAt=-1;throw new IOException("expected pot storage refusal");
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
