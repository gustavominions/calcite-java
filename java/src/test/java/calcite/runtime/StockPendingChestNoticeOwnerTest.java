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

/** Real held stock chest use with per-slot native comparator schedule attempts,
 * accepted queue order and physical cold receiver outputs. */
public final class StockPendingChestNoticeOwnerTest {
    private static final String DIM="minecraft:the_end";
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final ScalarItemStacks ITEMS=ScalarItemStacks.builtin();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final int STONE=R.blockStates().decode(new StringTag("minecraft:stone"));
    private static final int CHEST=R.blockStates().decode(new StringTag("minecraft:chest"));
    private static final int COMP=R.blockStates().decode(new StringTag("minecraft:comparator"));
    private static final String[] TABLE={"end_city_treasure","jungle_temple","stronghold_corridor","stronghold_crossing","stronghold_library","trial_chambers/reward_rare"};
    private static final String[] FACE={"south","west","north","east"};
    private static final int[] X={8,9,8,7},Z={7,8,10,8};
    private static final UUID PLAYER=new UUID(2027,1);
    private static void check(boolean b,String why){if(!b)throw new AssertionError(why);}
    private static BlockPos site(int i){return new BlockPos(8,64+16*i,8);}
    private static BlockPos receiver(int i,int j){return new BlockPos(X[j],site(i).y(),Z[j]);}
    private static int comparator(int j,boolean powered){
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:comparator"),"properties",
                new CompoundTag(Map.of("facing",new StringTag(FACE[j]),"powered",new StringTag(Boolean.toString(powered)),
                        "mode",new StringTag(j==3?"subtract":"compare"))))));
    }
    private static CompoundTag row(BlockPos p,String kind,Map<String,Tag> more){
        var out=new LinkedHashMap<String,Tag>();out.put("id",new StringTag("minecraft:"+kind));
        out.put("x",new IntTag(p.x()));out.put("y",new IntTag(p.y()));out.put("z",new IntTag(p.z()));out.putAll(more);return new CompoundTag(out);
    }
    private static CompoundTag pending(int i){return row(site(i),"chest",Map.of("LootTable",new StringTag("minecraft:chests/"+TABLE[i%TABLE.length]),"LootTableSeed",new LongTag(i+1L)));}
    private static CompoundTag compRow(int i,int j,int value){return row(receiver(i,j),"comparator",Map.of("OutputSignal",new IntTag(value)));}
    private static boolean initiallyPowered(int j){return j==0||j==3;}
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
        Files.createDirectories(root);SavedWorldStartTest.setUp(root);Files.createDirectories(region(root));
        var terrain=new LinkedHashMap<BlockPos,Integer>();var rows=new ArrayList<Tag>();
        // 6 valid seeded chests; 7th wrong-facing receiver rejects before
        // touching any table/marker/queue from its actual physical source.
        for(int i=0;i<=TABLE.length;i++){
            var p=site(i);terrain.put(p,CHEST);terrain.put(p.offset(0,-1,0),STONE);terrain.put(p.offset(0,0,1),STONE);rows.add(pending(i));
            for(int j=0;j<4;j++){
                var q=receiver(i,j);terrain.put(q,comparator(i==TABLE.length&&j==1?0:j,initiallyPowered(j)));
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
        for(int j=0;j<27;j++){
            var actual=content.slots().get(j);check(Objects.equals(actual==null?null:StockItemData.toSavedPlay(actual),slots.get(j)),"native private slot "+j);
        }
        for(var raw:((ListTag)row.children().get("Items")).elements()){
            var data=new LinkedHashMap<>(((CompoundTag)raw).children());int j=Byte.toUnsignedInt(((ByteTag)data.remove("Slot")).value());
            check(new CompoundTag(data).equals(slots.get(j)),"native physical slot "+j);
        }
    }
    private static StockContainerLootFill.Result fill(StockBlockLoot loot,int i)throws Exception{
        var t=Arrays.stream(StockBlockLoot.AuthoredEnchantedTable.values()).filter(x->x.key.equals("chests/"+TABLE[i])).findFirst().orElseThrow();
        return loot.seededStockChest(t,i+1L);
    }
    private record Row(int attempts,int items,List<String> queued,List<Integer> finalSignals){}
    private static List<Row> expected()throws IOException{
        try(var stream=StockPendingChestNoticeOwnerTest.class.getResourceAsStream("stock-pending-chest-notices.tsv")){
            if(stream==null)throw new IOException("missing actual native comparator witness");
            var lines=new BufferedReader(new InputStreamReader(stream)).lines().toList();var out=new ArrayList<Row>();
            for(var line:lines){String[] a=line.split("\t");int stop=Arrays.asList(a).indexOf("|");
                check(stop>=3&&Integer.parseInt(a[0])==out.size(),"native witness row");
                out.add(new Row(Integer.parseInt(a[1]),Integer.parseInt(a[2]),List.of(a).subList(3,stop),
                    Arrays.stream(a).skip(stop+1).map(Integer::parseInt).toList()));}
            check(out.size()==TABLE.length,"complete native witness");return out;
        }
    }
    private static List<String> actualTicks(TicketedStockSimulation sim,int i,long base)throws IOException{
        var p=site(i);return sim.cloneBlockTickCut(p.offset(-2,0,-2),p.offset(2,0,3),0,0,0).orElseThrow().stream()
            .sorted(Comparator.comparingLong(ScheduledBlockTicks.Tick::order)).map(t->t.position().x()+","+t.position().z()+","+t.trigger()+","+t.priority()+","+(t.order()-base)).toList();
    }
    private static void exercise(Path root,StockBlockLoot loot,StockFluidFacts facts)throws Exception{
        var expected=expected();var age=new AtomicLong();var known=new ArrayList<List<String>>();var ticksSeen=new ArrayList<BlockPos>();
        var finalSignals=new ArrayList<List<Integer>>();var out=new ArrayList<byte[]>();
        for(int pass=0;pass<3;pass++){
            var wref=new LivePlayWorld[1];var bref=new LiveBlockUpdates[1];
            try(var saved=SavedWorldStart.open(root)){
                var bounds=saved.realms().stream().filter(r->r.name().equals(DIM)).findFirst().orElseThrow().bounds();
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
                    var world=new LivePlayWorld(level,false,e->{if(e.block()!=null)bref[0].changed(e,wref[0].updateFlags());});
                    wref[0]=world;world.bind(sim);
                    var shapes=MovementShapeCatalog.builtin();var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),new LiveFluidWorld(world,shapes,facts,new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("unexpected destroy");}
                        public void event(BlockPos p,int i,int data){throw new AssertionError("unexpected event");}
                        public void sound(BlockPos p,String id){throw new AssertionError("unexpected sound");}
                        public void blockChanged(BlockPos p){}
                    },new Random(1),1,2,false,false,false),512);bref[0]=blocks;
                    sim.bindRandomTicks(()->0,new Random(1));sim.tickAt(false,age.get(),0);
                    var items=new LiveItemEntities(new LiveItemPhysics(level,shapes,bounds.minY(),bounds.maxY()),saved.stockEntityStorage(DIM),new AtomicInteger(100)::incrementAndGet,UUID::randomUUID);
                    items.activate(CENTER);
                    blocks.bindFrameSignals(level,items);
                    var inv=new StockPlayInventoryOwner(new CompoundTag(Map.of()),0,()->true);inv.withMode(()->AuthoritativeMovement.Mode.SURVIVAL);inv.ingress().attach();
                    var moving=new AtomicInteger();var input=new LiveBlockUseIngress(world,blocks,inv,()->pose(moving.get()),()->false,bounds.minY(),bounds.maxY(),p->true,p->false,b->true,h->{},items,false,shapes,PLAYER);
                    input.withPlayerEntity(1);input.withStockPendingChestLoot(loot);
                    if(pass==0){
                        // A single known center suffices for the cat cut but
                        // not the native hanging anchor range behind stone.
                        moving.set(0);var unknown=bytes(root);long initialOrder=world.nextScheduledOrder();
                        check(use(input,0,out)==null&&Arrays.equals(unknown,bytes(root))&&world.nextScheduledOrder()==initialOrder,"unknown frame source may not consume chest");
                        for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)if(x!=0||z!=0)items.activate(new ChunkPos(x,z));
                        moving.set(TABLE.length);var before=bytes(root);long order=world.nextScheduledOrder();
                        check(use(input,TABLE.length,out)==null&&Arrays.equals(before,bytes(root))&&world.nextScheduledOrder()==order,"wrong-facing physical comparator must reject");
                        for(int i=0;i<TABLE.length;i++){
                            moving.set(i);long base=world.nextScheduledOrder();var content=use(input,i,out);
                            check(content!=null,"valid source did not open "+i);
                            var row=document(root).stockBlockEntityAt(site(i)).orElseThrow();
                            check(!row.children().containsKey("LootTable")&&!row.children().containsKey("LootTableSeed"),"pending markers survived");
                            var fill=fill(loot,i);compareSlots(content,row,fill);
                            var queued=actualTicks(sim,i,base);known.add(queued);
                            int attempts=Math.toIntExact(world.nextScheduledOrder()-base);
                            var physical=TICKS.read(CENTER,document(root).tag()).blocks();
                            check(physical.size()==known.stream().mapToInt(List::size).sum()&&physical.stream().allMatch(t->t.kind()==COMP&&t.delay()==2),
                                    "physical chest and accepted queue are one receipt");
                            var nativeRow=expected.get(i);check(attempts==nativeRow.attempts()&&fill.placed().size()==nativeRow.items()&&queued.equals(nativeRow.queued()),"native attempt/order "+i+" got "+attempts+" "+queued+" expected "+nativeRow);
                            var actualPhysical=physical.stream().filter(t->t.position().y()==site(moving.get()).y()).map(t->t.position().x()+","+t.position().z()+","+t.delay()+","+t.priority()).toList();
                            check(actualPhysical.equals(queued.stream().map(q->q.substring(0,q.lastIndexOf(','))).toList()),"native physical per-source receiver order");
                            System.out.print(i+"\t"+attempts+"\t"+fill.placed().size());for(var q:queued)System.out.print("\t"+q);System.out.println("\t|");
                            int close=content.container();inv.receiveTable(PlayContainerPackets.CLOSE_ID,PlayContainerPackets.writeClose(close),out::add);
                            long after=world.nextScheduledOrder();byte[] exact=bytes(root);content=use(input,i,out);
                            check(content!=null&&world.nextScheduledOrder()==after&&Arrays.equals(exact,bytes(root)),"reopen scheduled a second fill");
                            inv.receiveTable(PlayContainerPackets.CLOSE_ID,PlayContainerPackets.writeClose(content.container()),out::add);
                        }
                        sim.checkpoint(0);
                        var queue=TICKS.read(CENTER,document(root).tag()).blocks();
                        var positions=known.stream().flatMap(Collection::stream).toList();
                        check(queue.size()==positions.size()&&queue.stream().allMatch(t->t.delay()==2&&t.kind()==COMP),"physical accepted comparator queue rows");
                    }else if(pass==1){
                        var queue=TICKS.read(CENTER,document(root).tag()).blocks();
                        check(!queue.isEmpty(),"cold accepted work missing");
                        age.set(2);sim.tickAt(true,age.get(),0);
                        for(int i=0;i<TABLE.length;i++){
                            var outputs=new ArrayList<Integer>();
                            for(int j=0;j<4;j++){
                                var observed=world.blockEntity(receiver(i,j)).orElseThrow();
                                outputs.add(((IntTag)observed.children().get("OutputSignal")).value());
                                check(world.state(receiver(i,j)).orElseThrow()==comparator(j,outputs.get(j)>0),"real comparator power mismatch");
                            }
                            finalSignals.add(outputs);System.out.println("final "+i+" "+outputs);
                            check(outputs.equals(expected.get(i).finalSignals()),"native final receiver outputs "+i);
                        }
                        sim.checkpoint(2);check(TICKS.read(CENTER,document(root).tag()).blocks().isEmpty(),"cold queues not drained");
                        check(ticksSeen.equals(queue.stream().map(ScheduledBlockTicks.Saved::position).toList()),"every physical accepted comparator tick executed in exact native order");
                    }else{
                        for(int i=0;i<TABLE.length;i++)for(int j=0;j<4;j++)
                            check(document(root).stockBlockEntityAt(receiver(i,j)).orElseThrow().children().get("OutputSignal").equals(new IntTag(finalSignals.get(i).get(j))),"cold receiver result");
                        check(TICKS.read(CENTER,document(root).tag()).blocks().isEmpty(),"unexpected cold rerun");
                    }
                }
            }
        }
    }
    public static void main(String[] args)throws Exception{
        var env=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(env==null){StandaloneSkip.missing("pinned play assets");return;}
        var assets=Path.of(env);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var loot=StockBlockLoot.load(assets.resolve("server-26.4.1.jar"),registry).withSequences(()->{throw new AssertionError("world sequence borrowed");});
        Path scratch=Files.createTempDirectory("chest-native-notice");try{prepare(scratch);exercise(scratch,loot,StockFluidFacts.open(assets.resolve("features.gz")));}
        finally{try(var paths=Files.walk(scratch)){for(var f:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    }
}
