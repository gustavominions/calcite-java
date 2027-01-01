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

/** Actual one-MCA, three held FULL chest and receiver columns: exact
 * native source attempts, physical frame/queues and cold owner. */
public final class StockCrossPendingChestOwnerTest {
    private static final String DIM="minecraft:the_end";
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final ScalarItemStacks ITEMS=ScalarItemStacks.builtin();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final int STONE=R.blockStates().decode(new StringTag("minecraft:stone"));
    private static final int CHEST=R.blockStates().decode(new StringTag("minecraft:chest"));
    private static final int COMP=R.blockStates().decode(new StringTag("minecraft:comparator"));
    private static final String RNG="data/minecraft/random_sequences.dat";
    private static final String[] FACE={"south","west","north","east"};
    private static final int[] X={15,16,15,14},Z={14,15,17,15};
    private static final UUID PLAYER=new UUID(2027,1);
    private static void check(boolean b,String why){if(!b)throw new AssertionError(why);}
    private static BlockPos site(int i){return new BlockPos(i==2?0:15,64+16*i,15);}
    private static BlockPos receiver(int i,int j){return new BlockPos(i==2?X[j]-15:X[j],site(i).y(),Z[j]);}
    private static int comparator(int j,boolean powered){
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:comparator"),"properties",
                new CompoundTag(Map.of("facing",new StringTag(FACE[j]),"powered",new StringTag(Boolean.toString(powered)),
                        "mode",new StringTag(j==3?"subtract":"compare"))))));
    }
    private static CompoundTag row(BlockPos p,String kind,Map<String,Tag> more){
        var out=new LinkedHashMap<String,Tag>();out.put("id",new StringTag("minecraft:"+kind));
        out.put("x",new IntTag(p.x()));out.put("y",new IntTag(p.y()));out.put("z",new IntTag(p.z()));out.putAll(more);return new CompoundTag(out);
    }
    private static CompoundTag pending(int i){return row(site(i),"chest",Map.of("LootTable",new StringTag("minecraft:chests/stronghold_corridor"),"LootTableSeed",new LongTag(i==1?0:3)));}
    private static CompoundTag compRow(int i,int j,int value){return row(receiver(i,j),"comparator",Map.of("OutputSignal",new IntTag(value)));}
    private static boolean initiallyPowered(int j){return j==0||j==3;}
    private static final class Immediate extends AbstractExecutorService {
        public void execute(Runnable r){r.run();} public void shutdown(){} public List<Runnable> shutdownNow(){return List.of();}
        public boolean isShutdown(){return false;}public boolean isTerminated(){return false;}public boolean awaitTermination(long x,TimeUnit u){return true;}
    }
    private static Path folder(Path root){return root.resolve("dimensions/minecraft/the_end");}
    private static Path region(Path root){return folder(root).resolve("region");}
    private static byte[] bytes(Path root,ChunkPos at)throws IOException{
        try(var file=AnvilRegionFile.openReadOnly(region(root),at.regionX(),at.regionZ())){return file.read(at).orElseThrow();}
    }
    private static Map<ChunkPos,byte[]> physical(Path root)throws IOException{
        var out=new LinkedHashMap<ChunkPos,byte[]>();for(var at:StockCrossChestJournalProbe.COLUMNS)out.put(at,bytes(root,at));return out;
    }
    private static boolean same(Map<ChunkPos,byte[]> a,Map<ChunkPos,byte[]> b){
        return a.keySet().equals(b.keySet())&&a.keySet().stream().allMatch(at->Arrays.equals(a.get(at),b.get(at)));
    }
    private static ChunkNbtDocument document(Path root,BlockPos p)throws IOException{
        return ChunkNbtDocument.read(bytes(root,new ChunkPos(p.x()>>4,p.z()>>4)));
    }
    private static void write(Path root,ChunkNbtDocument doc)throws IOException{
        var at=doc.position();try(var file=AnvilRegionFile.open(region(root),at.regionX(),at.regionZ(),true)){doc.writeTo(file,AnvilCompression.DEFLATE,123);}
    }
    private static CompoundTag settings(Path root)throws IOException{
        var named=NbtCodec.readNamed(AnvilCompression.GZIP.decompress(Files.readAllBytes(root.resolve("data/minecraft/world_gen_settings.dat"))),NbtCodec.DEFAULT_LIMITS);
        return (CompoundTag)((CompoundTag)named.tag()).children().get("data");
    }
    private static void prepare(Path root)throws Exception{
        Files.createDirectories(root);SavedWorldStartTest.setUp(root);Files.createDirectories(region(root));
        var terrain=new LinkedHashMap<BlockPos,Integer>();var rows=new ArrayList<Tag>();
        // One fixed and one named chest at the same-MCA corner, a
        // multi-MCA west receiver, and a wrong-facing east receiver.
        for(int i=0;i<4;i++){
            var p=site(i);terrain.put(p,CHEST);terrain.put(p.offset(0,-1,0),STONE);terrain.put(p.offset(0,0,1),STONE);rows.add(pending(i));
            for(int j=0;j<4;j++){
                var q=receiver(i,j);terrain.put(q,comparator(i==3&&j==1?0:j,initiallyPowered(j)));
                terrain.put(q.offset(0,-1,0),STONE);rows.add(compRow(i,j,initiallyPowered(j)?1:0));
            }
        }
        for(int x=-4;x<=4;x++)for(int z=-4;z<=4;z++){
            var p=new ChunkPos(x,z);var doc=ChunkNbtDocument.createFull(p,0);
            {
                var sections=new TreeMap<Integer,RuntimePalette>();
                for(var e:terrain.entrySet()){
                    var q=e.getKey();if((q.x()>>4)!=p.x()||(q.z()>>4)!=p.z())continue;
                    var pal=sections.computeIfAbsent(q.y()>>4,ignored->new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0));
                    pal.set(q.x()&15,q.y()&15,q.z()&15,e.getValue());
                }
                for(var entry:sections.entrySet())doc=doc.withSection(ChunkSectionNbt.create(entry.getKey()).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),entry.getValue()));
            }
            var fields=new LinkedHashMap<>(doc.tag().children());fields.put("isLightOn",new ByteTag((byte)1));
            var local=rows.stream().filter(t->{var row=(CompoundTag)t;return (((IntTag)row.children().get("x")).value()>>4)==p.x()&&(((IntTag)row.children().get("z")).value()>>4)==p.z();}).toList();
            if(!local.isEmpty())fields.put("block_entities",new ListTag(10,local));
            write(root,doc.withTag(new CompoundTag(fields)));
        }
        try(var owner=SavedWorldStart.open(root)){
            var seq=owner.prepareStockRandomSequences();seq.values().defaults(7,true,true);seq.values().draw("minecraft:quest",1000);seq.checkpoint();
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

    private record NativeRow(int attempts,int items,List<String> ticks,List<Integer> signals,List<String> cold,long[] rng){}
    private static List<NativeRow> nativeRows()throws IOException{
        try(var stream=StockCrossPendingChestOwnerTest.class.getResourceAsStream("stock-cross-pending-chest.tsv")){
            if(stream==null)throw new IOException("missing native cross-column witness");
            var out=new ArrayList<NativeRow>();for(var line:new BufferedReader(new InputStreamReader(stream)).lines().toList()){
                var a=Arrays.asList(line.split("\t"));int first=a.indexOf("|"),second=a.subList(first+1,a.size()).indexOf("|")+first+1;
                int third=a.subList(second+1,a.size()).indexOf("|");third=third<0?a.size():third+second+1;
                long[] rng=third<a.size()?new long[]{Long.parseLong(a.get(third+1)),Long.parseLong(a.get(third+2))}:null;
                out.add(new NativeRow(Integer.parseInt(a.get(1)),Integer.parseInt(a.get(2)),a.subList(3,first),
                        a.subList(first+1,second).stream().map(Integer::parseInt).toList(),a.subList(second+1,third),rng));
            }
            check(out.size()==2,"two native actual cross-column rows");return out;
        }
    }
    private static long[] rng(SavedRandomSequences bank){
        var data=(CompoundTag)bank.packed().children().get("sequences");
        var row=(CompoundTag)data.children().get("minecraft:chests/stronghold_corridor");
        return row==null?null:((LongArrayTag)row.children().get("source")).value();
    }
    private static StockContainerLootFill.Result reference(StockBlockLoot loot,int i)throws Exception{
        if(i==0)return loot.seededStockChest(StockBlockLoot.AuthoredEnchantedTable.STRONGHOLD_CORRIDOR,3);
        return loot.previewStockChestSequence(StockBlockLoot.AuthoredEnchantedTable.STRONGHOLD_CORRIDOR).result();
    }
    private static List<String> actualTicks(TicketedStockSimulation sim,int i,long base)throws IOException{
        var p=site(i);return sim.cloneBlockTickCut(p.offset(-2,0,-2),p.offset(2,0,3),0,0,0).orElseThrow().stream()
            .sorted(Comparator.comparingLong(ScheduledBlockTicks.Tick::order)).map(t->t.position().x()+","+t.position().z()+","+t.trigger()+","+t.priority()+","+(t.order()-base)).toList();
    }
    private static void exercise(Path root,Path logs,StockBlockLoot detached,StockFluidFacts facts,int i,boolean cold,int crash,
            StockContainerLootFill.Result expectedFill)throws Exception{
        var expected=nativeRows().get(i);var age=new AtomicLong();var wref=new LivePlayWorld[1];var bref=new LiveBlockUpdates[1];
        var run=new ArrayList<BlockPos>();var out=new ArrayList<byte[]>();
        try(var saved=logs==null?SavedWorldStart.openForStockStartup(root,null,null,0):SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
            saved.enableTicketedBootstrap();if(logs!=null)check(saved.coalesceJournaledOrdinaryRegionSync(),"existing named ordinary region owner");
            var sequence=saved.prepareStockRandomSequences();if(logs!=null)check(sequence.enableOrdinaryPeriodicRetry(),"existing named RNG owner");
            var bank=sequence.values();var loot=detached.withSequences(()->bank);
            if(crash!=0)StockCrossChestJournalProbe.haltAt(saved,logs,i==1,crash==86,crash);
            var bounds=saved.realms().stream().filter(r->r.name().equals(DIM)).findFirst().orElseThrow().bounds();
            var storage=saved.openStockChunkStorage(DIM,settings(root),TICKS,FreshStockLighting::project);
            try(var level=new TicketedStockLevel(2,1,storage,p->{throw new AssertionError("new terrain "+p);},new Immediate(),false,TICKS,age::get,bounds);
                var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),new TicketedStockSimulation.Hooks(){
                    public void block(ScheduledBlockTicks.Owned tick){run.add(tick.tick().position());bref[0].tick(tick.tick().kind(),tick.tick().position());}
                    public void fluid(ScheduledBlockTicks.Owned tick){throw new AssertionError("unexpected fluid");}
                    public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues queues,long t)throws IOException{wref[0].saveTicks(p,queues,t,TICKS);}
                },age::get)){
                level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new Ticket(Type.FORCED,31))));
                for(var p:level.fullDemand()){check(level.startWork(p,true),"held start "+p);level.startWork(p,false);check(level.available(p),"missing FULL "+p);}
                level.promoteWaitingBodies();level.settleBetweenTicks();
                var world=new LivePlayWorld(level,false,e->{if(e.block()!=null)bref[0].changed(e,wref[0].updateFlags());});
                wref[0]=world;world.bind(sim);
                var shapes=MovementShapeCatalog.builtin();var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),new LiveFluidWorld(world,shapes,facts,new LiveFluidWorld.Effects(){
                    public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("unexpected destroy");}
                    public void event(BlockPos p,int j,int data){throw new AssertionError("unexpected event");}
                    public void sound(BlockPos p,String id){throw new AssertionError("unexpected sound");}
                    public void blockChanged(BlockPos p){}
                },new Random(1),1,2,false,false,false),512);bref[0]=blocks;
                sim.bindRandomTicks(()->0,new Random(1));sim.tickAt(false,0,0);saved.rescueTick(0);
                var items=new LiveItemEntities(new LiveItemPhysics(level,shapes,bounds.minY(),bounds.maxY()),saved.stockEntityStorage(DIM),new AtomicInteger(100)::incrementAndGet,UUID::randomUUID);
                for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)items.activate(new ChunkPos(x,z));blocks.bindFrameSignals(level,items);
                var inv=new StockPlayInventoryOwner(new CompoundTag(Map.of()),0,()->true);inv.withMode(()->AuthoritativeMovement.Mode.SURVIVAL);inv.ingress().attach();
                var moving=new AtomicInteger(i);var input=new LiveBlockUseIngress(world,blocks,inv,()->pose(moving.get()),()->false,bounds.minY(),bounds.maxY(),p->true,p->false,b->true,h->{},items,false,shapes,PLAYER);
                input.withPlayerEntity(1);input.withStockPendingChestLoot(loot);
                if(cold){
                    var row=document(root,site(i)).stockBlockEntityAt(site(i)).orElseThrow();
                    check(!row.children().containsKey("LootTable"),"cold consumed source");
                    compareSlots(null,row,expectedFill);
                    if(i==1)check(Arrays.equals(rng(bank),expected.rng()),"cold actual native named state");
                    age.set(2);saved.rescueTick(2);sim.tickAt(true,2,0);
                    var order=run.stream().map(p->p.x()+","+p.z()).toList();
                    check(order.equals(expected.cold()),"native cold queue drain order got "+order+" want "+expected.cold());
                    for(int j=0;j<4;j++){
                        var p=receiver(i,j);check(world.blockEntity(p).orElseThrow().children().get("OutputSignal").equals(new IntTag(expected.signals().get(j))),
                                "native final comparator output "+i+" "+j);
                    }
                    sim.checkpoint(2);
                    for(var at:StockCrossChestJournalProbe.COLUMNS)check(TICKS.read(at,ChunkNbtDocument.read(bytes(root,at)).tag()).blocks().isEmpty(),"cold queue not drained");
                    return;
                }
                if(logs==null){
                    moving.set(0);var before=physical(root);var prior=bank.packed();long base=world.nextScheduledOrder();
                    check(use(input,0,out)==null&&same(before,physical(root))&&prior.equals(bank.packed())&&world.nextScheduledOrder()==base,
                            "complete receiver region without recoverable owner must refuse");
                    return;
                }
                if(i==0&&crash==0){
                    for(int negative:new int[]{2,3}){
                        moving.set(negative);var prior=physical(root);byte[] west=bytes(root,new ChunkPos(-1,0));var before=bank.packed();long sub=world.nextScheduledOrder();
                        check(use(input,negative,out)==null&&same(prior,physical(root))&&Arrays.equals(west,bytes(root,new ChunkPos(-1,0)))&&
                                before.equals(bank.packed())&&sub==world.nextScheduledOrder(),"wrong-facing or cross-MCA source changed");
                    }
                }
                moving.set(i);
                if(i==1&&crash==0){
                    // Distinct actual physical receiver before-image is
                    // stale, even though its adopted live queue is available.
                    // The whole prior chest/RNG/queues must remain untouched.
                    var before=physical(root);var prior=bank.packed();var priorRng=Files.readAllBytes(root.resolve(RNG));
                    long order=world.nextScheduledOrder();int frames=StockCrossChestJournalProbe.count(logs,true);
                    var east=new ChunkPos(1,0);var changed=ChunkNbtDocument.read(before.get(east));
                    var fields=new LinkedHashMap<>(changed.tag().children());fields.put("InhabitedTime",new LongTag(changed.inhabitedTime()+1));
                    write(root,changed.withTag(new CompoundTag(fields)));
                    var altered=physical(root);
                    check(use(input,i,out)==null&&same(altered,physical(root))&&prior.equals(bank.packed())&&
                            Arrays.equals(priorRng,Files.readAllBytes(root.resolve(RNG)))&&order==world.nextScheduledOrder()&&
                            StockCrossChestJournalProbe.count(logs,true)==frames,"stale receiver physical source acquired partial ownership");
                    try(var file=AnvilRegionFile.open(region(root),east.regionX(),east.regionZ(),true)){
                        file.write(east,before.get(east),AnvilCompression.DEFLATE,123);file.force();
                    }
                    check(same(before,physical(root)),"restore independent fixture source");
                }
                var fill=reference(loot,i);check(fill.placed().size()==expected.items(),"native placed count");
                long base=world.nextScheduledOrder();var prior=bank.packed();int frames=StockCrossChestJournalProbe.count(logs,i==1);
                var content=use(input,i,out);check(content!=null,"actual same-MCA cross-column menu refused "+i);
                var row=document(root,site(i)).stockBlockEntityAt(site(i)).orElseThrow();compareSlots(content,row,fill);
                check(!row.children().containsKey("LootTable")&&!row.children().containsKey("LootTableSeed"),"pending source retained");
                check(world.nextScheduledOrder()-base==expected.attempts()&&actualTicks(sim,i,base).equals(expected.ticks()),"native cross-column attempt/suborder differs");
                if(i==0)check(prior.equals(bank.packed()),"fixed seed borrowed sequence");
                else check(Arrays.equals(rng(bank),expected.rng())&&!bank.dirty(),"exact native named advanced bank");
                var complete=physical(root);check(StockCrossChestJournalProbe.count(logs,i==1)==frames+1,"one exact multi-column frame");
                StockCrossChestJournalProbe.exact(logs,root,complete,i==1);
                for(var at:StockCrossChestJournalProbe.COLUMNS){
                    var queue=TICKS.read(at,ChunkNbtDocument.read(complete.get(at)).tag()).blocks();
                    var queueOrder=queue.stream().map(t->t.position().x()+","+t.position().z()+","+t.delay()+","+t.priority()).toList();
                    var nativeOrder=expected.ticks().stream().filter(t->{var a=t.split(",");return (Integer.parseInt(a[0])>>4)==at.x()&&(Integer.parseInt(a[1])>>4)==at.z();})
                            .map(t->t.substring(0,t.lastIndexOf(','))).toList();
                    check(queueOrder.equals(nativeOrder),"native physical per-column queue "+at);
                }
                inv.receiveTable(PlayContainerPackets.CLOSE_ID,PlayContainerPackets.writeClose(content.container()),out::add);
                var after=bank.packed();long order=world.nextScheduledOrder();content=use(input,i,out);
                check(content!=null&&same(complete,physical(root))&&bank.packed().equals(after)&&world.nextScheduledOrder()==order,"repeat cross-column open");
                inv.receiveTable(PlayContainerPackets.CLOSE_ID,PlayContainerPackets.writeClose(content.container()),out::add);
                System.out.println("native same-MCA cross chest "+i+": "+expected.attempts()+" attempts "+expected.ticks().size()+" accepted, exact 3-column frame");
            }
        }
    }
    public static void main(String[] args)throws Exception{
        var env=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(env==null){StandaloneSkip.missing("pinned play assets");return;}
        var assets=Path.of(env);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var loot=StockBlockLoot.load(assets.resolve("server-26.4.1.jar"),registry);var facts=StockFluidFacts.open(assets.resolve("features.gz"));
        if(args.length==4){exercise(Path.of(args[0]),Path.of(args[1]),loot,facts,Integer.parseInt(args[2]),false,Integer.parseInt(args[3]),null);return;}
        var bank=SavedRandomSequences.load(42,Optional.empty());bank.defaults(7,true,true);bank.draw("minecraft:quest",1000);
        var reference=loot.withSequences(()->bank);Path scratch=Files.createTempDirectory("stock-cross-pending-chest");
        try{
            var unjournaled=scratch.resolve("unjournaled");prepare(unjournaled);
            exercise(unjournaled,null,loot,facts,0,false,0,null);
            var root=scratch.resolve("normal");var logs=Files.createDirectories(scratch.resolve("normal-journal"));prepare(root);
            for(int i=0;i<2;i++){
                var fill=reference(reference,i);exercise(root,logs,loot,facts,i,false,0,fill);exercise(root,logs,loot,facts,i,true,0,fill);
            }
            for(int i=0;i<2;i++){
                int cut=85+i;var world=scratch.resolve("cut-"+cut);var journal=Files.createDirectories(scratch.resolve("journal-"+cut));prepare(world);
                var original=Files.readAllBytes(world.resolve(RNG));
                var run=new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin","java").toString(),"-Xmx256m","-cp",System.getProperty("java.class.path"),
                        StockCrossPendingChestOwnerTest.class.getName(),world.toString(),journal.toString(),Integer.toString(i),Integer.toString(cut)).inheritIO().start();
                check(run.waitFor()==cut,"actual multi-column process cut");
                check(Arrays.equals(original,Files.readAllBytes(world.resolve(RNG)))&&StockCrossChestJournalProbe.count(journal,i==1)==1,"exact durable frame before RNG move");
                exercise(world,journal,loot,facts,i,true,0,reference(reference,i));
            }
            System.out.println("two actual cross-column stock chest menus and two real process cuts; fixed and named sequence, complete 3-column native-order cold queue");
        }finally{try(var fs=Files.walk(scratch)){for(var p:fs.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
