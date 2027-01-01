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

/** Actual saved ship chest, real ordinary FULL and sidecar ownership,
 * use-on-block menu admission, existing durable column CAS and cold menu. */
public final class StockPendingChestOpenOwnerTest {
    private static final String DIM="minecraft:the_end";
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final ScalarItemStacks ITEMS=ScalarItemStacks.builtin();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final long SEED=-6569219932963525932L;
    private static final UUID PLAYER=new UUID(2026,64);
    private static final Bounds BOUNDS=new Bounds(ITEMS.itemCount(),ITEMS.componentCount());
    private static void check(boolean b,String why){if(!b)throw new AssertionError(why);}
    private static final class Immediate extends AbstractExecutorService {
        public void execute(Runnable r){r.run();}public void shutdown(){}public java.util.List<Runnable> shutdownNow(){return List.of();}
        public boolean isShutdown(){return false;}public boolean isTerminated(){return false;}public boolean awaitTermination(long x,TimeUnit u){return true;}
    }
    private static Path folder(Path root){return root.resolve("dimensions/minecraft/the_end");}
    private static Path region(Path root){return folder(root).resolve("region");}
    private static byte[] bytes(Path region,ChunkPos at)throws IOException{
        try(var file=AnvilRegionFile.openReadOnly(region,at.regionX(),at.regionZ())){return file.read(at).orElseThrow();}
    }
    private static void write(Path region,ChunkNbtDocument doc)throws IOException{
        var at=doc.position();try(var file=AnvilRegionFile.open(region,at.regionX(),at.regionZ(),true)){doc.writeTo(file,AnvilCompression.DEFLATE,123);}
    }
    private static CompoundTag settings(Path root)throws IOException{
        var named=NbtCodec.readNamed(AnvilCompression.GZIP.decompress(Files.readAllBytes(root.resolve("data/minecraft/world_gen_settings.dat"))),NbtCodec.DEFAULT_LIMITS);
        return (CompoundTag)((CompoundTag)named.tag()).children().get("data");
    }
    private static ChunkNbtDocument empty(ChunkPos p){
        var doc=ChunkNbtDocument.createFull(p,0);var root=new LinkedHashMap<>(doc.tag().children());root.put("isLightOn",new ByteTag((byte)1));
        return doc.withTag(new CompoundTag(root));
    }
    private static BlockPos prepare(Path assets,Path root,boolean comparator,boolean cat)throws Exception{
        Files.createDirectories(root);SavedWorldStartTest.setUp(root);
        var raw=StockEndCityShipTest.savedPendingChest(assets,Files.createDirectories(folder(root)));
        var at=new BlockPos(raw.x(),raw.y(),raw.z());var center=new ChunkPos(at.x()>>4,at.z()>>4);
        check(at.equals(new BlockPos(15,64,15)),"authored native ship coordinate");
        for(int x=center.x()-4;x<=center.x()+4;x++)for(int z=center.z()-4;z<=center.z()+4;z++){
            var p=new ChunkPos(x,z);if(!p.equals(center))write(region(root),empty(p));
        }
        if(comparator){
            var target=at.offset(1,0,0);var p=new ChunkPos(target.x()>>4,target.z()>>4);
            var doc=ChunkNbtDocument.read(bytes(region(root),p));
            var pal=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
            pal.set(target.x()&15,target.y()&15,target.z()&15,R.blockStates().decode(new StringTag("minecraft:comparator")));
            write(region(root),doc.withSection(ChunkSectionNbt.create(target.y()>>4).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),pal)));
        }
        if(cat){
            var store=new ItemEntityAnvil(folder(root).resolve("entities"));var snapshot=store.read(center);var rows=new ArrayList<>(snapshot.entities());
            rows.add(new CompoundTag(Map.of("id",new StringTag("minecraft:cat"),"UUID",new IntArrayTag(new int[]{1,2,3,4}),
                    "Pos",new ListTag(6,List.of(new DoubleTag(at.x()+.5),new DoubleTag(at.y()+1),new DoubleTag(at.z()+.5))),"Sitting",new ByteTag((byte)1))));
            store.write(Map.of(center,snapshot),Map.of(center,rows),123,()->{});
        }
        return at;
    }
    private static AuthoritativeMovement.Snapshot pose(BlockPos p,AuthoritativeMovement.Mode mode){
        var xyz=new Vec3(p.x()+.5,p.y(),p.z()-.5);var v=new Vec3(0,0,0);
        return new AuthoritativeMovement.Snapshot(new AuthoritativeMovement.Physics(xyz,v,true,false,false,false,null,false),
                new AuthoritativeMovement.Angles(0,0),new AuthoritativeMovement.Profile(mode,AuthoritativeMovement.Abilities.SURVIVAL,
                        AuthoritativeMovement.Posture.ON_FOOT,AuthoritativeMovement.Body.PLAYER),xyz,xyz,v,0,0,0,false,0,true,false);
    }
    private static String packet(byte[] body)throws Exception{
        return PacketRegistry.name(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,new PacketReader(body).varInt());
    }
    private static ContentUpdate<Stack> contents(List<byte[]> bodies)throws Exception{
        ContentUpdate<Stack> result=null;
        for(var body:bodies)if(packet(body).equals("container_set_content"))result=PlayContainerPackets.readContent(body,ITEMS.stockMapCodec());
        return result;
    }
    private static void use(LiveBlockUseIngress input,BlockPos at,List<byte[]> packets,boolean visible)throws Exception{
        packets.clear();input.receive(PlayBlockUsePackets.write(new PlayBlockUsePackets.UseItemOn(0,at.pack(),PlayerBlockUse.Face.UP.ordinal(),.5F,1F,.5F,false,false,1)),
                packets::add,p->visible);
    }
    private static void exactItems(List<Stack> actual,Map<Integer,Stack> expected)throws Exception{
        check(actual.size()>=27,"wrong stock chest size");
        for(int slot=0;slot<27;slot++){
            var stack=actual.get(slot);var e=expected.get(slot);
            check(Objects.equals(stack==null?null:StockItemData.toSavedPlay(stack),e==null?null:StockItemData.toSavedPlay(e)),"native seeded slot "+slot);
        }
    }
    private static List<Stack> storedItems(CompoundTag row)throws Exception{
        var out=new Stack[27];for(var tag:((ListTag)row.children().get("Items")).elements()){
            var item=(CompoundTag)tag;var slot=Byte.toUnsignedInt(((ByteTag)item.children().get("Slot")).value());
            var read=StockItemData.fromOwnedStockPlay(item);check(read.status()==StockItemData.Read.DecodedStatus.OK&&out[slot]==null,"physical stock slot");out[slot]=read.stack();
        }
        return Arrays.asList(out);
    }
    private static void close(StockPlayInventoryOwner inv,int id,List<byte[]> packets)throws Exception{
        inv.receiveTable(PlayContainerPackets.CLOSE_ID,PlayContainerPackets.writeClose(id),packets::add);
        check(!inv.tableOpen(),"storage menu still open");
    }
    private static void load(TicketedStockLevel level,ChunkPos center)throws Exception{
        level.restoreTickets(List.of(new TicketSavedData.Restored(center,new Ticket(Type.FORCED,31))));
        for(var p:level.fullDemand()){check(level.startWork(p,true),"ordinary held source start "+p);level.startWork(p,false);check(level.available(p),"saved FULL unavailable "+p);}
        level.promoteWaitingBodies();level.settleBetweenTicks();
    }
    private static void exercise(Path root,BlockPos at,StockBlockLoot detached,StockBlockLoot live,boolean comparator,boolean cat,boolean reopened,Map<Integer,Stack> expected)throws Exception{
        var col=new ChunkPos(at.x()>>4,at.z()>>4);var before=bytes(region(root),col);var heldMode=new AtomicReference<>(AuthoritativeMovement.Mode.SURVIVAL);var ready=new AtomicBoolean(true);var protectedAt=new AtomicBoolean(false);var seen=new ArrayList<byte[]>();
        try(var saved=SavedWorldStart.open(root)){
            var bounds=saved.realms().stream().filter(r->r.name().equals(DIM)).findFirst().orElseThrow().bounds();
            var storage=saved.openStockChunkStorage(DIM,settings(root),TICKS,FreshStockLighting::project);
            try(var level=new TicketedStockLevel(2,1,storage,p->{throw new AssertionError("pending chest asked new terrain "+p);},new Immediate(),false,TICKS,()->42L,bounds)){
                load(level,col);
                var world=new LivePlayWorld(level,false,e->{if(e.block()!=null)throw new AssertionError("pending chest changed terrain");});
                var held=level.editable(col).orElseThrow();var opened=level.full(col).orElseThrow();
                var source=world.blockEntity(at).orElseThrow();
                before=bytes(region(root),col); // actual loaded FULL source, before any menu attempt
                if(!reopened){
                    check(new LongTag(SEED).equals(source.children().get("LootTableSeed")),"physical authored source seed");
                    var plan=StockPendingChestPreparation.prepare(detached,new SavedChunkFeed.StoredColumn(held.world(),held.sky(),held.block(),opened.document()),new calcite.world.BlockPos(at.x(),at.y(),at.z())).orElseThrow();
                    for(var p:plan.fill().placed())expected.put(p.slot(),p.stack());check(expected.size()==10,"native real ship seeded slots");
                }
                var shapes=MovementShapeCatalog.builtin();var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),new LiveFluidWorld(world,shapes,new LiveFluidWorld.Effects(){
                    public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}public void event(BlockPos p,int id,int value){throw new AssertionError();}
                    public void sound(BlockPos p,String id){throw new AssertionError();}public void blockChanged(BlockPos p){throw new AssertionError();}
                },new Random(1),1,2,false,false,false),64);
                var items=new LiveItemEntities(new LiveItemPhysics(level,shapes,bounds.minY(),bounds.maxY()),saved.stockEntityStorage(DIM),new AtomicInteger(100)::incrementAndGet,UUID::randomUUID);
                var inv=new StockPlayInventoryOwner(new CompoundTag(Map.of()),0,ready::get);inv.withMode(heldMode::get);inv.ingress().attach();
                var input=new LiveBlockUseIngress(world,blocks,inv,()->pose(at,heldMode.get()),()->false,bounds.minY(),bounds.maxY(),p->true,p->protectedAt.get(),b->true,h->{},items,false,shapes,PLAYER);
                input.withPlayerEntity(9);input.withStockPendingChestLoot(live);
                if(!reopened){
                    // Existing direct menu route has no seeded fill; absent
                    // physical entity source and all original use gates also refuse.
                    check(!inv.openStorage(world,List.of(at),StockStorageMenu.Kind.CHEST,()->true,seen::add),"direct pending menu bypass");
                    use(input,at,seen,true);check(contents(seen)==null,"unknown cat sidecar cut filled chest");
                    for(int x=(at.x()-1)>>4;x<=(at.x()+1)>>4;x++)for(int z=(at.z()-1)>>4;z<=(at.z()+1)>>4;z++)items.activate(new ChunkPos(x,z));
                    check(items.stockChestCatClear(at)!=cat,"actual physical cat exclusion cut");
                    heldMode.set(AuthoritativeMovement.Mode.SPECTATOR);use(input,at,seen,true);check(contents(seen)==null,"spectator filled pending loot");heldMode.set(AuthoritativeMovement.Mode.SURVIVAL);
                    protectedAt.set(true);use(input,at,seen,true);check(contents(seen)==null,"protected pending chest filled");protectedAt.set(false);
                    use(input,at,seen,false);check(contents(seen)==null,"hidden pending chest filled");
                    ready.set(false);use(input,at,seen,true);check(contents(seen)==null,"unready pending chest filled");ready.set(true);
                    check(Arrays.equals(before,bytes(region(root),col))&&world.blockEntity(at).orElseThrow().equals(source),"refusal changed pending physical record");
                }
                use(input,at,seen,true);var result=contents(seen);
                if(comparator||cat){check(result==null&&world.blockEntity(at).orElseThrow().equals(source)&&Arrays.equals(before,bytes(region(root),col)),"comparator/cat consumed quiet-only loot");return;}
                check(result!=null&&inv.tableOpen()&&world.containers.count(at)==1,"actual stock chest open refused");
                exactItems(result.slots(),expected);
                var after=world.blockEntity(at).orElseThrow();check(!after.children().containsKey("LootTable")&&!after.children().containsKey("LootTableSeed"),"resolved marker survived");
                check(level.full(col).orElseThrow().packet().blockEntities().equals(opened.packet().blockEntities()),"private seeded roll changed client block entity projection");
                var newBytes=bytes(region(root),col);check(!Arrays.equals(before,newBytes)||reopened,"not a physical stock owner save");
                var physical=ChunkNbtDocument.read(newBytes).stockBlockEntityAt(at).orElseThrow();exactItems(storedItems(physical),expected);
                if(!reopened){
                    var fields=new LinkedHashMap<>(after.children());fields.remove("Items");var prior=new LinkedHashMap<>(source.children());prior.remove("LootTable");prior.remove("LootTableSeed");check(fields.equals(prior),"unrelated pending metadata changed");
                    for(var f:opened.document().tag().children().entrySet())if(!Set.of("block_entities","LastUpdate").contains(f.getKey()))check(Objects.equals(f.getValue(),level.full(col).orElseThrow().document().tag().children().get(f.getKey())),"unrelated physical field "+f.getKey());
                    int slot=expected.keySet().stream().min(Integer::compareTo).orElseThrow();
                    inv.receiveTable(PlayContainerPackets.CLICK_ID,PlayContainerPackets.writeClick(new Header(result.container(),result.state(),(short)slot,(byte)0,Input.QUICK_MOVE.ordinal()),new Predictions(Map.of(),HashedStack.EMPTY),BOUNDS),seen::add);
                    check(storedItems(world.blockEntity(at).orElseThrow()).get(slot)==null,"actual quick transfer didn't commit");expected.remove(slot);
                }
                close(inv,result.container(),seen);check(world.containers.count(at)==0,"openers not retired");
                var stable=bytes(region(root),col);use(input,at,seen,true);result=contents(seen);check(result!=null,"ordinary reopen failed");exactItems(result.slots(),expected);
                check(Arrays.equals(stable,bytes(region(root),col)),"already consumed chest rerolled on reopen");close(inv,result.container(),seen);
            }
        }
    }
    public static void main(String[] args)throws Exception{
        var env=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(env==null){StandaloneSkip.missing("pinned play assets");return;}
        var assets=Path.of(env);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));var jar=assets.resolve("server-26.4.1.jar");
        var loot=StockBlockLoot.load(jar,registry);var advancements=StockAdvancementCatalog.load(jar,registry);check(advancements.quietSeededStockChests(),"native generate-loot catalogue guard");
        var live=loot.withSequences(()->{throw new AssertionError("seeded actual chest borrowed world RNG");});
        // Exercise all six exact stock seeded plans through the live
        // sequence-bound copy, independently of the physical ship's one source.
        for(var table:StockBlockLoot.AuthoredEnchantedTable.values())if(table.key.startsWith("chests/"))for(long seed:new long[]{1,2,256,SEED}){
            var r=new Random(seed);check(live.seededStockChest(table,seed).equals(StockContainerLootFill.fill(loot.authoredRoll(table).apply(r),new boolean[27],r)),"live seeded table differs "+table);
        }
        Path scratch=Files.createTempDirectory("stock-live-pending-chest");try{
            Path positive=scratch.resolve("positive"),negative=scratch.resolve("comparator"),cat=scratch.resolve("cat");var at=prepare(assets,positive,false,false);var expected=new TreeMap<Integer,Stack>();
            exercise(positive,at,loot,live,false,false,false,expected);check(expected.size()==9,"one physical stack transferred");
            exercise(positive,at,loot,live,false,false,true,expected);
            exercise(negative,prepare(assets,negative,true,false),loot,live,true,false,false,new TreeMap<>());
            exercise(cat,prepare(assets,cat,false,true),loot,live,false,true,false,new TreeMap<>());
            System.out.println("actual held ship chest: ten exact native seeded slots, physical first-open one-time markers, one quick move, repeated and cold reopen nine slots; six preflight/unknown/refusal controls plus actual comparator and opaque cat, 24 live seeded plans, no world RNG");
        }finally{try(var paths=Files.walk(scratch)){for(var f:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    }
}
