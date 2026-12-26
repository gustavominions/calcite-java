package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.AuthoritativeMovement;
import calcite.game.AuthoritativeMovement.Mode;
import calcite.game.PlayerBlockUse;
import calcite.game.PlayDiggingBinding;
import calcite.game.Vec3;
import calcite.wire.PlayBlockUsePackets;
import calcite.wire.PinnedVanillaRegistrySnapshot;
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

/** Native candle cake bite, ordinary named loot and seeded physical item bodies. */
public final class StockCandleCakeBiteTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final String[] COLORS={"","white_","orange_","magenta_","light_blue_","yellow_","lime_","pink_","gray_","light_gray_","cyan_","purple_","blue_","brown_","green_","red_","black_"};
    private static final int COLORS_N=COLORS.length,COUNT=COLORS_N*2,GUARD=COUNT;
    private static final int STONE=R.blockStates().decode(new StringTag("minecraft:stone"));
    private static final int ONE_BITE=R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:cake"),
            "properties",new CompoundTag(Map.of("bites",new StringTag("1"))))));
    private static final long BODY_BASE=0xa64852583947723L,LEVEL_SEED=42421L,LOOT_SEED=109379827217178L;
    private static final Map<BlockPos,Integer> INITIAL=new LinkedHashMap<>();
    static{for(int i=0;i<=GUARD;i++){
        INITIAL.put(pos(i),cake(i,i==GUARD||(i&1)==0));INITIAL.put(pos(i).offset(0,-1,0),STONE);
    }}
    private static BlockPos pos(int i){return new BlockPos(2+(i%7)*2,6,2+(i/7)*2);}
    private static int slot(BlockPos pos){for(int i=0;i<=GUARD;i++)if(pos(i).equals(pos))return i;throw new AssertionError("unexpected edit "+pos);}
    private static int color(int i){return i==GUARD?14:i%COLORS_N;}
    private static String blockName(int i){return "minecraft:"+COLORS[color(i)]+"candle_cake";}
    private static String sequence(int i){return "minecraft:blocks/"+COLORS[color(i)]+"candle_cake";}
    private static int cake(int i,boolean lit){return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag(blockName(i)),
            "properties",new CompoundTag(Map.of("lit",new StringTag(Boolean.toString(lit)))))));}
    private static Stack candle(int i){return new Stack(StockItemData.id("minecraft:"+COLORS[color(i)]+"candle"),1,List.of());}
    private static int block(ChunkNbtDocument doc,BlockPos p)throws IOException{
        return SavedChunkFeed.decodeStock(doc,BOUNDS).world().block(p.x()&15,p.y(),p.z()&15);
    }
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static void expect(LivePlayWorld world,int i,int state){check(world.state(pos(i)).orElseThrow()==state,"sample candle cake state "+i);}
    private static int stat(PlayerStatistics s){return s.value("minecraft:custom","minecraft:eat_cake_slice");}
    private static boolean same(float a,float b){return Float.floatToRawIntBits(a)==Float.floatToRawIntBits(b);}
    private static AuthoritativeMovement.Snapshot motion(int i,Mode mode){
        var p=pos(i);var at=new Vec3(p.x()+.5,p.y(),p.z()-.5);var zero=new Vec3(0,0,0);
        var physics=new AuthoritativeMovement.Physics(at,zero,true,false,false,false,null,false);
        return new AuthoritativeMovement.Snapshot(physics,new AuthoritativeMovement.Angles(0,0),
                new AuthoritativeMovement.Profile(mode,AuthoritativeMovement.Abilities.SURVIVAL,
                        AuthoritativeMovement.Posture.ON_FOOT,AuthoritativeMovement.Body.PLAYER),
                at,at,zero,0,0,0,false,0,true,false);
    }
    private static void receive(LiveBlockUseIngress input,int i,int seq,float y)throws IOException{
        input.receive(PlayBlockUsePackets.write(new PlayBlockUsePackets.UseItemOn(0,pos(i).pack(),
                PlayerBlockUse.Face.UP.ordinal(),.5f,y,.5f,false,false,seq)),ignored->{},CENTER::equals);
    }
    private static void ack(LiveBlockUseIngress input,int seq)throws IOException{
        var acks=new ArrayList<byte[]>();input.beginTick(acks::add);
        check(acks.size()==1&&Arrays.equals(acks.getFirst(),PlayDiggingBinding.ack(seq)),"sequence acknowledged "+seq);
    }
    private static void use(LiveBlockUseIngress input,int i,int seq,float y)throws IOException{receive(input,i,seq,y);ack(input,seq);}
    private record Edit(int slot,int flags,int state){}
    private static long mix(long z){z=(z^(z>>>30))*0xbf58476d1ce4e5b9L;z=(z^(z>>>27))*0x94d049bb133111ebL;return z^(z>>>31);}
    private record Body(UUID uuid,Vec3 motion,float yaw,Random random){}
    private static Body bodyOracle(int id){
        var r=new Random(mix(BODY_BASE^id));var uuid=new UUID((r.nextLong()&-61441L)|16384L,(r.nextLong()&4611686018427387903L)|Long.MIN_VALUE);
        r.nextFloat();float yaw=r.nextFloat()*360F;
        return new Body(uuid,new Vec3(r.nextDouble()*.2-.1,.2,r.nextDouble()*.2-.1),yaw,r);
    }
    private static void item(LiveItemEntities owner,int i,Vec3 pos){
        var row=owner.views().getLast();var body=bodyOracle(i+1);
        check(row.entity()==i+1&&row.uuid().equals(body.uuid)&&row.position().equals(pos)&&row.velocity().equals(body.motion)
                &&same(row.yaw(),body.yaw)&&row.stack().equals(candle(i)),"native seeded body and item "+i);
        check(WorldgenRandom.Legacy.fromState(owner.bodyRandomState(row.uuid()).orElseThrow()).nextLong()==body.random.nextLong(),"terminal body RNG "+i);
    }
    public static void main(String[] args)throws Exception{
        if(args.length!=2)throw new IllegalArgumentException("pinned registry export and official server bundle required");
        var registry=PinnedVanillaRegistrySnapshot.load(Path.of(args[0]));var baseLoot=StockBlockLoot.load(Path.of(args[1]),registry);
        try(var resource=StockCandleCakeBiteTest.class.getResourceAsStream("stock-candle-cake-drops.tsv")){
            if(resource==null)throw new AssertionError("authenticated candle cake loot fixture");
            var rows=new String(resource.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8).lines().toList();check(rows.size()==COLORS_N,"source table count");
            for(int i=0;i<COLORS_N;i++){
                var row=rows.get(i).split("\t");check(row[0].equals(blockName(i))&&row[1].equals(StockItemData.name(candle(i).item()))
                        &&row[2].equals(sequence(i))&&row[3].length()==64,"source singleton table "+i);
                check(baseLoot.supports(cake(i,true))&&baseLoot.supports(cake(i,false))&&baseLoot.tableName(cake(i,true)).orElseThrow().equals(sequence(i)),"actual stock loot catalog "+i);
            }
        }
        var dir=Files.createTempDirectory("stock-candle-cake-bite");var disk=new Columns(dir.resolve("terrain"));var age=new AtomicLong();
        var itemDisk=new ItemEntityAnvil(dir.resolve("entities"));itemDisk.initializeIfAbsent(CENTER,List.of(),0,()->{});
        var sequences=SavedRandomSequences.load(LOOT_SEED,Optional.empty());var oracleSequences=SavedRandomSequences.load(LOOT_SEED,Optional.empty());
        var loot=baseLoot.withSequences(()->sequences);
        var files=new PlayerSaveFiles(dir.resolve("players/data"),java.time.Clock.systemUTC());var statFiles=new PlayerStatisticsFiles(dir);
        var player=new UUID(81,1);var prior=new CompoundTag(Map.of("DataVersion",new IntTag(PlayerSaveFiles.VERSION),"Health",new FloatTag(20),
                "foodLevel",new IntTag(10),"foodSaturationLevel",new FloatTag(2)));
        var edits=new ArrayList<Edit>();var expected=new ArrayList<Edit>();var savedPositions=new ArrayList<Vec3>();int seq=1;
        var levelRandom=new Random(LEVEL_SEED);var levelOracle=new Random(LEVEL_SEED);List<CompoundTag> physicalItems=List.of();
        try{
            for(int pass=0;pass<2;pass++){
                var bref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];var itemRef=new LiveItemEntities[1];
                var inventory=new StockPlayInventoryOwner(null,0,()->true);var stats=statFiles.load(player,true).orElseGet(()->new PlayerStatistics(true));inventory.bindStatistics(stats);
                var motion=new AtomicReference<>(motion(GUARD,Mode.SURVIVAL));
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
                        try{check(block(disk.read(CENTER).orElseThrow(),at)==e.block().stateId(),"durable candle cake bite publication");}
                        catch(IOException failure){throw new UncheckedIOException(failure);}
                        if(i!=GUARD){
                            check(stat(stats)==i,"native loot and handover only after actual block state "+i);
                            check(itemRef[0].views().size()==Math.min(i,COLORS_N),"native no early candle body "+i);
                        }
                        bref[0].changed(e,wref[0].updateFlags());
                    });wref[0]=world;world.bind(sim);
                    var sounds=new AtomicInteger();
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("manual bite owns exact candle loot");}
                        public void event(BlockPos p,int id,int data){throw new AssertionError("no level event");}
                        public void sound(BlockPos p,String id){throw new AssertionError("direct sound");}
                        public void blockChanged(BlockPos p){throw new AssertionError("fluid effect");}
                        public void stockSound(BlockPos p,String id,float volume,float pitch){
                            check(slot(p)==GUARD&&id.equals("minecraft:block.candle.extinguish"),"only upper candle control sound");sounds.incrementAndGet();
                        }
                    },levelRandom,1,2,false,false,false);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);bref[0]=blocks;
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    var shapes=MovementShapeCatalog.builtin();var ids=new StockEntityIds();
                    var owner=new LiveItemEntities(new LiveItemPhysics(level,shapes,0,32,world,false,true),itemDisk,ids,()->{throw new AssertionError("native seeded UUID");});
                    owner.bindBodySeeds(new RegionCounters.Seeds(BODY_BASE,0),()->0L);owner.activate(CENTER);itemRef[0]=owner;
                    if(pass==1){
                        for(int i=0;i<COUNT;i++)expect(world,i,ONE_BITE);expect(world,GUARD,cake(GUARD,false));
                        check(stat(stats)==COUNT&&vitals.status().food()==12&&same(vitals.status().saturation(),2.4f),"cold actual player FoodData/stat");
                        check(owner.views().size()==COLORS_N&&itemDisk.read(CENTER).entities().equals(physicalItems),"cold physical candle item rows");
                        for(int i=0;i<COLORS_N;i++){
                            var v=owner.views().get(i);var b=bodyOracle(i+1);
                            check(v.uuid().equals(b.uuid)&&v.position().equals(savedPositions.get(i))&&v.velocity().equals(b.motion)&&v.stack().equals(candle(i))&&same(v.yaw(),b.yaw),"cold body persisted "+i);
                        }
                        owner.flush(2,()->{});check(itemDisk.read(CENTER).entities().equals(physicalItems),"cold entity packet rows unchanged");continue;
                    }
                    check(owner.views().isEmpty(),"empty physical item owner");var rule=new AtomicBoolean(true);
                    var input=new LiveBlockUseIngress(world,blocks,inventory,motion::get,()->false,0,32,p->true,p->false,box->true,hand->{},owner,false,shapes,player);
                    input.withPlayerEntity(1);input.withCakeVitals(()->vitals);input.withCakeLoot(loot,rule::get);
                    use(input,GUARD,seq++,.5f);check(edits.isEmpty()&&stat(stats)==0,"non-vanilla/unbound cake drop guard");
                    blocks.bindStockCakeCandles();
                    var missing=new LiveBlockUseIngress(world,blocks,inventory,motion::get,()->false,0,32,p->true,p->false,box->true,hand->{},null,false,shapes,player);
                    missing.withPlayerEntity(1);missing.withCakeVitals(()->vitals);missing.withCakeLoot(loot,rule::get);
                    use(missing,GUARD,seq++,.5f);check(edits.isEmpty()&&stat(stats)==0,"missing seeded physical item owner refuses");
                    for(String held:List.of("minecraft:flint_and_steel","minecraft:fire_charge")){
                        var stack=new Stack(StockItemData.id(held),1,List.of());inventory.inventory().setMenuSlot(36,stack);use(input,GUARD,seq++,.5f);
                        check(inventory.held().equals(stack)&&edits.isEmpty()&&stat(stats)==0,"ignition item passes without eating");
                    }
                    inventory.inventory().setMenuSlot(36,null);expected.add(new Edit(GUARD,11,cake(GUARD,false)));
                    use(input,GUARD,seq++,.51f);expect(world,GUARD,cake(GUARD,false));check(edits.equals(expected)&&sounds.get()==1&&stat(stats)==0,"native upper candle douses, no bite/drop");
                    check(sequences.packed().equals(oracleSequences.packed()),"controls do not create loot sequence");
                    for(int i=0;i<COUNT;i++){
                        motion.set(motion(i,(i&1)==0?Mode.SURVIVAL:Mode.CREATIVE));vitals.status().setFood(10,2f);
                        rule.set(i<COLORS_N);expected.add(new Edit(i,3,ONE_BITE));
                        if(i==0){
                            disk.refuse=true;
                            try{receive(input,i,seq,.5f);throw new AssertionError("expected candle cake write refusal");}
                            catch(UncheckedIOException failure){check(failure.getCause().getMessage().contains("expected candle cake refusal"),"specific failure");}
                            ack(input,seq++);
                            check(!disk.refuse&&edits.size()==1&&owner.views().isEmpty()&&stat(stats)==0&&vitals.status().food()==10,"no early item/stat/food on failed bite");
                            check(sequences.packed().equals(oracleSequences.packed()),"no early loot sequence");
                            check(block(disk.read(CENTER).orElseThrow(),pos(i))==cake(i,true),"old physical candle cake");world.flush();world.flush();
                        }else use(input,i,seq++,.5f);
                        expect(world,i,ONE_BITE);check(edits.equals(expected)&&stat(stats)==i+1&&vitals.status().food()==12&&same(vitals.status().saturation(),2.4f),"native cake bite and handover "+i);
                        var p=pos(i);var at=new Vec3(p.x()+.5+(levelOracle.nextDouble()*.5-.25),p.y()+.5+(levelOracle.nextDouble()*.5-.25)-.125,
                                p.z()+.5+(levelOracle.nextDouble()*.5-.25));
                        oracleSequences.ensure(sequence(i));check(sequences.packed().equals(oracleSequences.packed()),"named sequence initialized without draw "+i);
                        if(i<COLORS_N){savedPositions.add(at);check(owner.views().size()==i+1,"one actual candle body "+i);item(owner,i,at);}
                        else check(owner.views().size()==COLORS_N,"block_drops=false no body but native offsets drawn "+i);
                    }
                    check(levelRandom.nextLong()==levelOracle.nextLong(),"exact final level RNG: three doubles per accepted cake, even drops off");
                    check(stats.takeScored().size()==COUNT&&stat(stats)==COUNT,"34 actual cake stat handovers");
                    owner.flush(1,()->{});physicalItems=itemDisk.read(CENTER).entities();check(physicalItems.size()==COLORS_N,"17 physical named candle item entities");
                    for(int i=0;i<COLORS_N;i++){
                        var row=physicalItems.get(i).children();
                        check(StockItemData.fromSavedPlay((CompoundTag)row.get("Item")).stack().equals(candle(i)),"exact persisted candle item "+i);
                        check(row.get("PickupDelay").equals(new ShortTag((short)10)),"native default pickup delay "+i);
                    }
                    files.save(player,files.stockInventory().write(StockPlayVitals.merge(prior,vitals.snapshot()),inventory.inventory(),0));statFiles.save(player,stats);
                }
                var queues=TICKS.read(CENTER,disk.read(CENTER).orElseThrow().tag());check(queues.blocks().isEmpty()&&queues.fluids().isEmpty(),"no invented timers");
            }
            check(edits.equals(expected)&&edits.size()==COUNT+1,"34 actual bites + upper candle control");
        }finally{try(var fs=Files.walk(dir)){for(var f:fs.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
        System.out.println("17 authenticated candle cake loot tables, 34 actual flags3 bites (all lit/unlit and block_drops on/off), 17 exact native seeded candle bodies, 102 exact level double draws + 17 unchanged named sequences, 34 real food/stat receipts, ignition/missing-owner/upper candle controls, failed-write retry and cold player/stat/terrain/entity Anvil reopen");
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
            if(refuse&&p.equals(CENTER)&&block(after,pos(0))==ONE_BITE&&block(before,pos(0))==cake(0,true)){
                refuse=false;throw new IOException("expected candle cake refusal");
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
