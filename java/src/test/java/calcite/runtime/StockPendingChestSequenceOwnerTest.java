package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.game.ChunkTickets.*;
import calcite.test.StandaloneSkip;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayContainerPackets.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Real zero-seed ordinary chest uses, atomic sequence and terrain/queue
 * frame, exact independent native stream and process crash cut. */
public final class StockPendingChestSequenceOwnerTest {
    private static final String DIM="minecraft:the_end";
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final ScalarItemStacks ITEMS=ScalarItemStacks.builtin();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final int STONE=R.blockStates().decode(new StringTag("minecraft:stone"));
    private static final int CHEST=R.blockStates().decode(new StringTag("minecraft:chest"));
    private static final int COMP=R.blockStates().decode(new StringTag("minecraft:comparator"));
    private static final String[] TABLE={"end_city_treasure","jungle_temple","stronghold_corridor","stronghold_crossing","stronghold_library","trial_chambers/reward_rare"};
    private static final String[] FACE={"west","north"};
    private static final int[] X={9,8},Z={8,10};
    private static final UUID PLAYER=new UUID(2027,1);
    private static void check(boolean b,String why){if(!b)throw new AssertionError(why);}
    private static BlockPos site(int i){return new BlockPos(8,64+12*i,8);}
    private static BlockPos receiver(int i,int j){return new BlockPos(X[j],site(i).y(),Z[j]);}
    private static int comparator(int j,boolean powered){
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:comparator"),"properties",
                new CompoundTag(Map.of("facing",new StringTag(FACE[j]),"powered",new StringTag(Boolean.toString(powered)),
                        "mode",new StringTag("compare"))))));
    }
    private static CompoundTag row(BlockPos p,String kind,Map<String,Tag> more){
        var out=new LinkedHashMap<String,Tag>();out.put("id",new StringTag("minecraft:"+kind));
        out.put("x",new IntTag(p.x()));out.put("y",new IntTag(p.y()));out.put("z",new IntTag(p.z()));out.putAll(more);return new CompoundTag(out);
    }
    private static final int COUNT=12;
    private static final String RNG="data/minecraft/random_sequences.dat";
    private static CompoundTag pending(int i){
        var fields=new LinkedHashMap<String,Tag>();fields.put("LootTable",new StringTag("minecraft:chests/"+TABLE[i%TABLE.length]));
        if(i%2==1)fields.put("LootTableSeed",new LongTag(0)); // absent and explicit zero both native
        return row(site(i),"chest",fields);
    }
    private static CompoundTag compRow(int i,int j,int value){return row(receiver(i,j),"comparator",Map.of("OutputSignal",new IntTag(value)));}
    private static boolean initiallyPowered(int j){return false;}
    private static final class Immediate extends AbstractExecutorService {
        public void execute(Runnable r){r.run();} public void shutdown(){} public List<Runnable> shutdownNow(){return List.of();}
        public boolean isShutdown(){return false;}public boolean isTerminated(){return false;}public boolean awaitTermination(long x,TimeUnit u){return true;}
    }
    private static Path folder(Path root){return root.resolve("dimensions/minecraft/the_end");}
    private static Path region(Path root){return folder(root).resolve("region");}
    private static byte[] bytes(Path root)throws IOException{
        try(var file=AnvilRegionFile.openReadOnly(region(root),0,0)){return file.read(CENTER).orElseThrow();}
    }
    private static ChunkNbtDocument document(Path root)throws IOException{return ChunkNbtDocument.read(bytes(root));}
    private static void write(Path root,ChunkNbtDocument doc)throws IOException{
        var at=doc.position();try(var file=AnvilRegionFile.open(region(root),at.regionX(),at.regionZ(),true)){doc.writeTo(file,AnvilCompression.DEFLATE,123);}
    }
    private static CompoundTag settings(Path root)throws IOException{
        var named=NbtCodec.readNamed(AnvilCompression.GZIP.decompress(Files.readAllBytes(root.resolve("data/minecraft/world_gen_settings.dat"))),NbtCodec.DEFAULT_LIMITS);
        return (CompoundTag)((CompoundTag)named.tag()).children().get("data");
    }
    private static void prepare(Path root)throws Exception{
        Files.createDirectories(root);SavedWorldStartTest.setUp(root);writeTerrain(root);
        try(var saved=SavedWorldStart.open(root)){
            var sequences=saved.prepareStockRandomSequences();sequences.values().defaults(7,true,true);
            sequences.values().draw("minecraft:quest",1000);sequences.checkpoint();
        }
    }
    private static void writeTerrain(Path root)throws Exception{
        Files.createDirectories(region(root));
        var terrain=new LinkedHashMap<BlockPos,Integer>();var rows=new ArrayList<Tag>();
        // Two physical chests per table across independent cold owners;
        // an extra wrong-facing receiver is a no-draw/no-consume control.
        for(int i=0;i<=COUNT;i++){
            var p=site(i);terrain.put(p,CHEST);terrain.put(p.offset(0,-1,0),STONE);terrain.put(p.offset(0,0,1),STONE);rows.add(pending(i));
            for(int j=0;j<2;j++){
                var q=receiver(i,j);terrain.put(q,comparator(i==COUNT&&j==1?0:j,initiallyPowered(j)));
                terrain.put(q.offset(0,-1,0),STONE);rows.add(compRow(i,j,initiallyPowered(j)?1:0));
            }
        }
        for(int x=-4;x<=4;x++)for(int z=-4;z<=4;z++){
            var p=new ChunkPos(x,z);var doc=ChunkNbtDocument.createFull(p,0);
            if(p.equals(CENTER)){
                var sections=new TreeMap<Integer,RuntimePalette>();
                for(var e:terrain.entrySet()){
                    var q=e.getKey();var pal=sections.computeIfAbsent(q.y()>>4,ignored->new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0));
                    pal.set(q.x(),q.y()&15,q.z(),e.getValue());
                }
                for(var entry:sections.entrySet())doc=doc.withSection(ChunkSectionNbt.create(entry.getKey()).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),entry.getValue()));
            }
            var fields=new LinkedHashMap<>(doc.tag().children());fields.put("isLightOn",new ByteTag((byte)1));
            if(p.equals(CENTER))fields.put("block_entities",new ListTag(10,rows));
            write(root,doc.withTag(new CompoundTag(fields)));
        }
    }
    private static AuthoritativeMovement.Snapshot pose(int i){
        var p=site(i);var xyz=new Vec3(p.x()+.5,p.y(),p.z()-.5);var v=new Vec3(0,0,0);
        return new AuthoritativeMovement.Snapshot(new AuthoritativeMovement.Physics(xyz,v,true,false,false,false,null,false),
                new AuthoritativeMovement.Angles(0,0),new AuthoritativeMovement.Profile(AuthoritativeMovement.Mode.SURVIVAL,
                AuthoritativeMovement.Abilities.SURVIVAL,AuthoritativeMovement.Posture.ON_FOOT,AuthoritativeMovement.Body.PLAYER),xyz,xyz,v,0,0,0,false,0,true,false);
    }
    private static ContentUpdate<Stack> use(LiveBlockUseIngress input,int i,List<byte[]> out)throws Exception{
        out.clear();input.receive(PlayBlockUsePackets.write(new PlayBlockUsePackets.UseItemOn(0,site(i).pack(),PlayerBlockUse.Face.UP.ordinal(),.5F,1F,.5F,false,false,i+1)),out::add,p->true);
        for(var p:out)if(PacketRegistry.name(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,new PacketReader(p).varInt()).equals("container_set_content"))
            return PlayContainerPackets.readContent(p,ITEMS.stockMapCodec());
        return null;
    }
    private static void compareSlots(ContentUpdate<Stack> content,CompoundTag row,StockContainerLootFill.Result expected)throws Exception{
        var slots=new TreeMap<Integer,CompoundTag>();for(var p:expected.placed())slots.put(p.slot(),StockItemData.toSavedPlay(p.stack()));
        check(((ListTag)row.children().get("Items")).elements().size()==slots.size(),"native slot count");
        if(content!=null)for(int j=0;j<27;j++){
            var actual=content.slots().get(j);check(Objects.equals(actual==null?null:StockItemData.toSavedPlay(actual),slots.get(j)),"native private slot "+j);
        }
        for(var raw:((ListTag)row.children().get("Items")).elements()){
            var data=new LinkedHashMap<>(((CompoundTag)raw).children());int j=Byte.toUnsignedInt(((ByteTag)data.remove("Slot")).value());
            check(new CompoundTag(data).equals(slots.get(j)),"native physical slot "+j);
        }
    }

    private record NativeRow(int placed,int bytes,String hash,long low,long high){}
    private static List<NativeRow> expected()throws IOException{
        try(var stream=StockPendingChestSequenceOwnerTest.class.getResourceAsStream("stock-pending-chest-sequence.tsv")){
            if(stream==null)throw new IOException("missing native sequence witness");
            var out=new ArrayList<NativeRow>();
            for(var line:new BufferedReader(new InputStreamReader(stream)).lines().toList()){
                String[] a=line.split("\t");check(a.length==7&&Integer.parseInt(a[0])*6+Integer.parseInt(a[1])==out.size(),"native row index");
                out.add(new NativeRow(Integer.parseInt(a[2]),Integer.parseInt(a[3]),a[4],Long.parseLong(a[5]),Long.parseLong(a[6])));
            }
            check(out.size()==COUNT,"native witness length");return out;
        }
    }
    private static StockBlockLoot.AuthoredEnchantedTable table(int i){
        return Arrays.stream(StockBlockLoot.AuthoredEnchantedTable.values()).filter(x->x.key.equals("chests/"+TABLE[i%6])).findFirst().orElseThrow();
    }
    private static void nativeFill(StockContainerLootFill.Result fill,NativeRow expected)throws Exception{
        check(!fill.overflow()&&fill.placed().size()==expected.placed(),"native loot size");
        var bytes=new ByteArrayOutputStream();var out=new DataOutputStream(bytes);out.writeInt(fill.placed().size());
        for(var p:fill.placed()){
            out.writeInt(p.slot());var stack=p.stack();
            byte[] name=StockItemData.name(stack.item()).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            out.writeByte(name.length);out.write(name);out.writeInt(stack.count());
            int kind=0,damage=-1;var es=new TreeMap<Integer,Integer>();
            for(var change:stack.patch())switch(change.component()){
                case DAMAGE->damage=((ScalarItemStacks.NumberValue)change.value()).value();
                case ENCHANTMENTS,STORED_ENCHANTMENTS->{
                    kind=change.component()==ScalarItemStacks.Component.ENCHANTMENTS?1:2;
                    if(change.value() instanceof StockItemEnchantments.Levels levels)es.putAll(levels.entries());
                    else if(change.value() instanceof ScalarItemStacks.EnchantmentValue v){if(!v.empty())es.put(v.index(),v.level());}
                    else throw new AssertionError("enchantment component");
                }
                default->throw new AssertionError("other loot component");
            }
            out.writeInt(damage);out.writeInt(kind);out.writeInt(es.size());for(var e:es.entrySet()){out.writeInt(e.getKey());out.writeInt(e.getValue());}
        }
        check(bytes.size()==expected.bytes()&&HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes.toByteArray())).equals(expected.hash()),"ordered native placement bytes");
    }
    private static CompoundTag rngPhysical(Path root)throws IOException{
        var raw=AnvilCompression.GZIP.decompress(Files.readAllBytes(root.resolve(RNG)));
        return (CompoundTag)((CompoundTag)NbtCodec.readNamed(raw,NbtCodec.DEFAULT_LIMITS).tag()).children().get("data");
    }
    private static long[] source(CompoundTag bank,int i){
        var rows=(CompoundTag)bank.children().get("sequences");var row=(CompoundTag)rows.children().get("minecraft:"+table(i).key);
        return ((LongArrayTag)row.children().get("source")).value();
    }
    private static void state(CompoundTag bank,int i,NativeRow expect){check(Arrays.equals(source(bank,i),new long[]{expect.low(),expect.high()}),"native sequence state "+i);}
    private static void freshMetadata(Path root,Path assets)throws Exception{
        var props=new calcite.config.OrderedProperties();
        props.set("level-seed","42");props.set("level-type","minecraft:flat");props.set("generate-structures","false");
        StockWorldInitializer.createFromProperties(root,assets,props,false,VerifiedVanillaBundle.open(assets.resolve("server-26.4.1.jar")));
        check(Files.notExists(root.resolve(RNG))&&Files.notExists(region(root)),"actual metadata-only world");
    }
    private static void initializeFresh(SavedWorldStart owner,Path root,Path assets)throws Exception{
        check(!owner.metadata().initialized()&&owner.commandSeed()==42L,"actual uninitialized fresh generation seed");
        owner.initializeStockSpawn(SurfaceAssets.open(assets.resolve("surface.json.gz")),CarverAssets.open(assets.resolve("carvers.json.gz")),
                assets.resolve("features.gz"),null,TICKS);
        check(owner.metadata().initialized()&&Files.notExists(root.resolve(RNG)),"spawn initialized without initial bank");
        writeTerrain(root); // exact physical stock held chest fixtures after real initialization
    }
    private static byte[] priorRng(Path root)throws IOException{return Files.exists(root.resolve(RNG))?Files.readAllBytes(root.resolve(RNG)):null;}
    private static void exercise(Path root,Path logs,StockBlockLoot detached,StockFluidFacts facts,int begin,int end,int crash)throws Exception{
        exercise(root,logs,detached,facts,begin,end,crash,null,false);
    }
    /** freshAssets marks the actual live initial spawn cut; ambiguous marks
     * an initialized cold missing file, which must never be readmitted. */
    private static void exercise(Path root,Path logs,StockBlockLoot detached,StockFluidFacts facts,int begin,int end,int crash,
            Path freshAssets,boolean ambiguous)throws Exception{
        boolean fresh=freshAssets!=null;
        var expected=expected();var age=new AtomicLong();var wref=new LivePlayWorld[1];var bref=new LiveBlockUpdates[1];var ticksSeen=new ArrayList<BlockPos>();
        try(var saved=fresh?SavedWorldStart.openForStockStartup(root,logs,"world",16L<<20):SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
            saved.enableTicketedBootstrap();check(saved.coalesceJournaledOrdinaryRegionSync(),"actual named journal owner");
            if(fresh)initializeFresh(saved,root,freshAssets);
            var sequence=saved.prepareStockRandomSequences();check(sequence.enableOrdinaryPeriodicRetry(),"actual ordinary sequence owner");
            var bank=sequence.values();
            if(fresh||ambiguous){
                check(bank.dirty()&&bank.packed().equals(new CompoundTag(Map.of("salt",new IntTag(0),"sequences",new CompoundTag(Map.of()))))&&priorRng(root)==null,
                        "actual initial default named bank, no physical file");
                // Apply the existing live reset-default and named draw
                // operations, as in the pinned native witness. Never derive a
                // substitute RNG or precreate a physical file.
                bank.defaults(7,true,true);
                if(ambiguous)bank.draw("minecraft:quest",1000);
                else check(bank.completionNames().isEmpty(),"first physical bank has no previously made sequence");
            }else check(bank.packed().equals(rngPhysical(root))&&!bank.dirty(),"cold named bank");
            var loot=detached.withSequences(()->bank);
            if(crash==0&&!fresh){
                var oldFile=priorRng(root);
                var stale=loot.previewStockChestSequence(table(begin));
                bank.draw("minecraft:quest",1000);
                check(!stale.current()&&bank.dirty()&&Arrays.equals(oldFile,priorRng(root)),
                        "unrelated unhanded draw must invalidate the whole captured bank");
            }
            var initialQuest=((CompoundTag)((CompoundTag)bank.packed().children().get("sequences")).children().get("minecraft:quest"));
            var bounds=saved.realms().stream().filter(r->r.name().equals(DIM)).findFirst().orElseThrow().bounds();
            if(crash!=0)StockChestSequenceJournalProbe.haltAt(saved,logs,crash==82||crash==84,crash);
            var storage=saved.openStockChunkStorage(DIM,settings(root),TICKS,FreshStockLighting::project);
            try(var level=new TicketedStockLevel(2,1,storage,p->{throw new AssertionError("new terrain "+p);},new Immediate(),false,TICKS,age::get,bounds);
                var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),new TicketedStockSimulation.Hooks(){
                    public void block(ScheduledBlockTicks.Owned tick){ticksSeen.add(tick.tick().position());bref[0].tick(tick.tick().kind(),tick.tick().position());}
                    public void fluid(ScheduledBlockTicks.Owned tick){throw new AssertionError("unexpected fluid");}
                    public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues queues,long t)throws IOException{wref[0].saveTicks(p,queues,t,TICKS);}
                },age::get)){
                level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new Ticket(Type.FORCED,31))));
                for(var p:level.fullDemand()){check(level.startWork(p,true),"held start "+p);level.startWork(p,false);check(level.available(p),"missing FULL "+p);}
                level.promoteWaitingBodies();level.settleBetweenTicks();
                var world=new LivePlayWorld(level,false,e->{if(e.block()!=null)bref[0].changed(e,wref[0].updateFlags());});wref[0]=world;world.bind(sim);
                var shapes=MovementShapeCatalog.builtin();var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),new LiveFluidWorld(world,shapes,facts,new LiveFluidWorld.Effects(){
                    public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("unexpected destroy");}
                    public void event(BlockPos p,int i,int data){throw new AssertionError("unexpected event");}
                    public void sound(BlockPos p,String id){throw new AssertionError("unexpected sound");}
                    public void blockChanged(BlockPos p){}
                },new Random(1),1,2,false,false,false),512);bref[0]=blocks;
                sim.bindRandomTicks(()->0,new Random(1));sim.tickAt(false,age.get(),0);saved.rescueTick(age.get());
                var items=new LiveItemEntities(new LiveItemPhysics(level,shapes,bounds.minY(),bounds.maxY()),saved.stockEntityStorage(DIM),new AtomicInteger(100)::incrementAndGet,UUID::randomUUID);
                for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)items.activate(new ChunkPos(x,z));
                blocks.bindFrameSignals(level,items);
                var inv=new StockPlayInventoryOwner(new CompoundTag(Map.of()),0,()->true);inv.withMode(()->AuthoritativeMovement.Mode.SURVIVAL);inv.ingress().attach();
                var moving=new AtomicInteger();var output=new ArrayList<byte[]>();
                var input=new LiveBlockUseIngress(world,blocks,inv,()->pose(moving.get()),()->false,bounds.minY(),bounds.maxY(),p->true,p->false,b->true,h->{},items,false,shapes,PLAYER);
                input.withPlayerEntity(1);input.withStockPendingChestLoot(loot);
                if(begin>0){
                    for(int i=0;i<begin;i++){state(bank.packed(),i,expected.get(i));check(!world.blockEntity(site(i)).orElseThrow().children().containsKey("LootTable"),"cold consumed row");}
                    var cold=TICKS.read(CENTER,document(root).tag()).blocks();
                    age.set(2);saved.rescueTick(2);sim.tickAt(true,age.get(),0);check(ticksSeen.equals(cold.stream().map(ScheduledBlockTicks.Saved::position).toList()),"cold physical receiver ticks");
                    sim.checkpoint(age.get());ticksSeen.clear();
                }
                if(crash==0){
                    moving.set(COUNT);var oldTerrain=bytes(root);var oldRng=priorRng(root);var oldBank=bank.packed();long order=world.nextScheduledOrder();
                    check(use(input,COUNT,output)==null&&Arrays.equals(oldTerrain,bytes(root))&&Arrays.equals(oldRng,priorRng(root))&&
                            oldBank.equals(bank.packed())&&bank.dirty()&&world.nextScheduledOrder()==order,"refusal changed chest/RNG/queue/dirty state");
                }
                int pairs=StockChestSequenceJournalProbe.pairs(logs);
                if(ambiguous){
                    moving.set(0);var prior=bytes(root);var before=bank.packed();long order=world.nextScheduledOrder();
                    check(use(input,0,output)==null&&Arrays.equals(prior,bytes(root))&&priorRng(root)==null&&
                            bank.packed().equals(before)&&bank.dirty()&&world.nextScheduledOrder()==order&&
                            StockChestSequenceJournalProbe.pairs(logs)==pairs,"cold missing initialized bank acquired fresh authority");
                    return;
                }
                for(int i=begin;i<end;i++){
                    moving.set(i);var preview=loot.previewStockChestSequence(table(i));nativeFill(preview.result(),expected.get(i));
                    var before=bank.packed();check(preview.current(),"actual detached source preview");
                    long order=world.nextScheduledOrder();var result=use(input,i,output);
                    check(result!=null,"actual zero-seed menu refused "+i);
                    var persisted=document(root).stockBlockEntityAt(site(i)).orElseThrow();
                    compareSlots(result,persisted,preview.result());
                    check(!persisted.children().containsKey("LootTable")&&!persisted.children().containsKey("LootTableSeed")&&!preview.current()&&!before.equals(bank.packed()),"one-time owned sequence");
                    state(bank.packed(),i,expected.get(i));check(bank.packed().equals(rngPhysical(root))&&!bank.dirty(),"physical bank not exactly acknowledged");
                    check(Objects.equals(initialQuest,((CompoundTag)((CompoundTag)bank.packed().children().get("sequences")).children().get("minecraft:quest"))),"unrelated source changed");
                    if(fresh)check(bank.completionNames().size()==i+1,"first named sequence created exactly once");
                    check(world.nextScheduledOrder()-order==2L*preview.result().placed().size(),"exact per-slot attempts");
                    var queue=TICKS.read(CENTER,document(root).tag()).blocks();
                    var actualQueue=queue.stream().filter(t->t.position().y()==site(moving.get()).y()).map(ScheduledBlockTicks.Saved::position).toList();
                    check(actualQueue.equals(preview.result().placed().isEmpty()?List.of():List.of(receiver(i,0),receiver(i,1))),"same-frame receiver queue");
                    check(StockChestSequenceJournalProbe.pairs(logs)==++pairs,"missing exact one paired frame per fill");
                    StockChestSequenceJournalProbe.exactLatest(logs,root,bytes(root));
                    inv.receiveTable(PlayContainerPackets.CLOSE_ID,PlayContainerPackets.writeClose(result.container()),output::add);
                    byte[] oldRng=Files.readAllBytes(root.resolve(RNG)),oldTerrain=bytes(root);
                    result=use(input,i,output);check(result!=null&&Arrays.equals(oldTerrain,bytes(root))&&Arrays.equals(oldRng,Files.readAllBytes(root.resolve(RNG)))&&StockChestSequenceJournalProbe.pairs(logs)==pairs,"reopen rerolled");
                    inv.receiveTable(PlayContainerPackets.CLOSE_ID,PlayContainerPackets.writeClose(result.container()),output::add);
                    System.out.println("zero-seed chest "+i+": "+preview.result().placed().size()+" slots; exact named words and physical pair");
                }
            }
        }
    }
    public static void main(String[] args)throws Exception{
        var env=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(env==null){StandaloneSkip.missing("pinned play assets");return;}
        var assets=Path.of(env);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var loot=StockBlockLoot.load(assets.resolve("server-26.4.1.jar"),registry);var facts=StockFluidFacts.open(assets.resolve("features.gz"));
        if(args.length==3){exercise(Path.of(args[0]),Path.of(args[1]),loot,facts,0,1,Integer.parseInt(args[2]));return;}
        if(args.length==4&&args[3].equals("fresh")){exercise(Path.of(args[0]),Path.of(args[1]),loot,facts,0,1,Integer.parseInt(args[2]),assets,false);return;}
        var expected=expected();Path scratch=Files.createTempDirectory("stock-chest-sequence");
        try{
            var root=scratch.resolve("normal");var logs=Files.createDirectories(scratch.resolve("normal-journal"));prepare(root);
            exercise(root,logs,loot,facts,0,6,0);
            exercise(root,logs,loot,facts,6,12,0);
            try(var owner=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
                var bank=owner.prepareStockRandomSequences().values();
                for(int i=6;i<12;i++)state(bank.packed(),i,expected.get(i));
                check(bank.packed().equals(rngPhysical(root))&&!bank.dirty(),"final cold physical bank");
            }
            for(int cut:new int[]{81,82}){
                var world=scratch.resolve("cut-"+cut);var journal=Files.createDirectories(scratch.resolve("journal-"+cut));prepare(world);
                var old=Files.readAllBytes(world.resolve(RNG));
                var beforeBank=SavedRandomSequences.load(42,Optional.of(rngPhysical(world)));
                var crashPlan=loot.withSequences(()->beforeBank).previewStockChestSequence(table(0));nativeFill(crashPlan.result(),expected.getFirst());
                var run=new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin","java").toString(),"-Xmx256m","-cp",System.getProperty("java.class.path"),
                        StockPendingChestSequenceOwnerTest.class.getName(),world.toString(),journal.toString(),Integer.toString(cut)).inheritIO().start();
                check(run.waitFor()==cut,"physical cut failed");
                check(Arrays.equals(old,Files.readAllBytes(world.resolve(RNG)))&&StockChestSequenceJournalProbe.pairs(journal)==1,"pre-RNG durable pair cutoff");
                try(var recovered=SavedWorldStart.openWithRescueJournal(world,journal,"world",16L<<20)){
                    var bank=recovered.prepareStockRandomSequences().values();state(bank.packed(),0,expected.getFirst());
                    var row=document(world).stockBlockEntityAt(site(0)).orElseThrow();
                    check(!row.children().containsKey("LootTable")&&((ListTag)row.children().get("Items")).elements().size()==expected.getFirst().placed()&&
                            TICKS.read(CENTER,document(world).tag()).blocks().size()==2,"cold paired recovery chest and receiver queue");
                    compareSlots(null,row,crashPlan.result());
                }
            }
            System.out.println("twelve native named sequence fills through real physical menus; two process cuts recover both exact records");
            var fresh=scratch.resolve("fresh");var freshLogs=Files.createDirectories(scratch.resolve("fresh-journal"));
            freshMetadata(fresh,assets);
            exercise(fresh,freshLogs,loot,facts,0,2,0,assets,false);
            try(var recovered=SavedWorldStart.openWithRescueJournal(fresh,freshLogs,"world",16L<<20)){
                var bank=recovered.prepareStockRandomSequences().values();state(bank.packed(),0,expected.get(0));state(bank.packed(),1,expected.get(1));
                check(bank.packed().equals(rngPhysical(fresh))&&!bank.dirty(),"first created bank cold");
            }
            var ambiguous=scratch.resolve("ambiguous");var ambiguousLogs=Files.createDirectories(scratch.resolve("ambiguous-journal"));
            freshMetadata(ambiguous,assets);
            try(var abandoned=SavedWorldStart.openForStockStartup(ambiguous,null,null,0)){initializeFresh(abandoned,ambiguous,assets);}
            check(priorRng(ambiguous)==null,"initialized historical missing bank fixture");
            exercise(ambiguous,ambiguousLogs,loot,facts,0,0,0,null,true);
            var interrupted=scratch.resolve("preexisting-terrain");var interruptedLogs=Files.createDirectories(scratch.resolve("preexisting-terrain-journal"));
            freshMetadata(interrupted,assets);writeTerrain(interrupted); // not the pristine metadata-only startup cut any more
            exercise(interrupted,interruptedLogs,loot,facts,0,0,0,assets,true);
            for(int cut:new int[]{83,84}){
                var world=scratch.resolve("fresh-cut-"+cut);var journal=Files.createDirectories(scratch.resolve("fresh-journal-"+cut));
                freshMetadata(world,assets);
                var beforeBank=SavedRandomSequences.load(42,Optional.empty());beforeBank.defaults(7,true,true);
                var plan=loot.withSequences(()->beforeBank).previewStockChestSequence(table(0));nativeFill(plan.result(),expected.getFirst());
                var run=new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin","java").toString(),"-Xmx256m","-cp",System.getProperty("java.class.path"),
                        StockPendingChestSequenceOwnerTest.class.getName(),world.toString(),journal.toString(),Integer.toString(cut),"fresh").inheritIO().start();
                check(run.waitFor()==cut,"fresh physical cut failed");
                check(priorRng(world)==null&&StockChestSequenceJournalProbe.pairs(journal)==1,"fresh bank existed before recovery");
                try(var recovered=SavedWorldStart.openWithRescueJournal(world,journal,"world",16L<<20)){
                    var bank=recovered.prepareStockRandomSequences().values();state(bank.packed(),0,expected.getFirst());
                    var row=document(world).stockBlockEntityAt(site(0)).orElseThrow();compareSlots(null,row,plan.result());
                    check(bank.packed().equals(rngPhysical(world))&&!bank.dirty()&&bank.completionNames().equals(List.of("minecraft:"+table(0).key))&&TICKS.read(CENTER,document(world).tag()).blocks().size()==2,
                            "first absent-name paired recovery");
                }
            }
            System.out.println("fresh actual initial spawn: first RNG bank created only with chest+queue frame; initialized missing and nonpristine uninitialized bank refused; two fresh process cuts recover absent name");
        }finally{try(var paths=Files.walk(scratch)){for(var f:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    }
}
