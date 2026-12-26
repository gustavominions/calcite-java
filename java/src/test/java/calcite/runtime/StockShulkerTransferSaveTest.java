package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.*;
import calcite.game.MovementShapeCatalog;
import calcite.game.ScheduledBlockTicks;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;

/** Existing scheduled hopper transfers must use the native empty shulker field omission. */
public final class StockShulkerTransferSaveTest {
    private static final ChunkPos CENTER=new ChunkPos(138,138);
    private static final String DIM="minecraft:overworld";
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    private static final ListTag EMPTY=new ListTag(0,List.of());
    private static final IntTag MARKER=new IntTag(391);
    private static final int Y=72;
    private static int state(String name){return REG.blockStates().decode(new StringTag("minecraft:"+name));}
    private static int hopperState(){
        return REG.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:hopper"),
                "properties",new CompoundTag(Map.of("facing",new StringTag("down"),"enabled",new StringTag("true"))))));
    }
    private static int kind(String name){return REG.blockType(REG.blockStates().decode(new StringTag(name)));}
    private static BlockPos hopper(int i){return new BlockPos(CENTER.x()*16+2+4*(i%3),Y,CENTER.z()*16+2+5*(i/3));}
    private static BlockPos source(int i){return hopper(i).offset(0,1,0);}
    private static BlockPos target(int i){return hopper(i).offset(0,-1,0);}
    private static CompoundTag item(int slot,int count){
        var fields=new LinkedHashMap<String,Tag>();fields.put("Slot",new ByteTag((byte)slot));
        fields.put("count",new IntTag(count));fields.put("id",new StringTag("minecraft:stone"));return new CompoundTag(fields);
    }
    private static ListTag items(int slot,int count){return new ListTag(10,List.of(item(slot,count)));}
    private static CompoundTag row(BlockPos p,String id,Tag items,Map<String,Tag> extra){
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:"+id));f.put("x",new IntTag(p.x()));
        f.put("y",new IntTag(p.y()));f.put("z",new IntTag(p.z()));f.put("fixture:row",MARKER);
        if(items!=null)f.put("Items",items);
        f.putAll(extra);return new CompoundTag(f);
    }
    private static ListTag sourceItems(int i){return items(3,i==2?2:1);}
    private static final List<String> SOURCE_TYPES=List.of("shulker_box","red_shulker_box","blue_shulker_box","chest","yellow_shulker_box","green_shulker_box");
    private static final Map<String,Tag> LOOT=Map.of("LootTable",new StringTag("qa: untouched"));
    private static CompoundTag originalSource(int i){
        return row(source(i),i==3?"chest":i==5?"barrel":"shulker_box",sourceItems(i),i==4?LOOT:Map.of());
    }
    private static ChunkNbtDocument fixture(ChunkPos p){
        var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
        var rows=new ArrayList<Tag>();
        if(p.equals(CENTER)){
            for(int i=0;i<SOURCE_TYPES.size();i++){
                var h=hopper(i);var s=source(i);
                palette.set(h.x()&15,h.y()&15,h.z()&15,hopperState());
                palette.set(s.x()&15,s.y()&15,s.z()&15,state(SOURCE_TYPES.get(i)));
                rows.add(row(h,"hopper",EMPTY,Map.of("TransferCooldown",new IntTag(0))));
                rows.add(originalSource(i));
            }
            // Existing push path: empty hopper remains an ordinary explicit list while destination gains an item.
            var h=hopper(6);var t=target(6);
            palette.set(h.x()&15,h.y()&15,h.z()&15,hopperState());
            palette.set(t.x()&15,t.y()&15,t.z()&15,state("black_shulker_box"));
            rows.add(row(h,"hopper",items(0,1),Map.of("TransferCooldown",new IntTag(0))));
            rows.add(row(t,"shulker_box",null,Map.of()));
        }
        var doc=ChunkNbtDocument.createFull(p,-4).withSection(ChunkSectionNbt.create(Y>>4)
                .withPalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates(),palette));
        var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));
        f.put("fixture:root",MARKER);f.put("block_entities",new ListTag(rows.isEmpty()?0:10,rows));
        return doc.withTag(new CompoundTag(f));
    }
    private static void write(Path folder,ChunkNbtDocument doc)throws IOException{
        var p=doc.position();try(var region=AnvilRegionFile.open(folder,p.regionX(),p.regionZ(),true)){
            doc.writeTo(region,AnvilCompression.DEFLATE,1);
        }
    }
    private static byte[] raw(Path folder,ChunkPos pos)throws IOException{
        try(var region=AnvilRegionFile.openReadOnly(folder,pos.regionX(),pos.regionZ())){return region.read(pos).orElseThrow();}
    }
    private static CompoundTag saved(ChunkNbtDocument body,BlockPos p){
        return ((ListTag)body.tag().children().get("block_entities")).elements().stream()
                .filter(t->t instanceof CompoundTag c&&new IntTag(p.x()).equals(c.children().get("x"))
                        &&new IntTag(p.y()).equals(c.children().get("y"))&&new IntTag(p.z()).equals(c.children().get("z")))
                .map(t->(CompoundTag)t).findFirst().orElseThrow();
    }
    private static void verify(ChunkNbtDocument body){
        assert MARKER.equals(body.tag().children().get("fixture:root"));
        for(int i=0;i<SOURCE_TYPES.size();i++){
            var want=switch(i){
                case 0,1 -> row(source(i),"shulker_box",null,Map.of());
                case 2 -> row(source(i),"shulker_box",items(3,1),Map.of());
                case 3 -> row(source(i),"chest",EMPTY,Map.of());
                default -> originalSource(i);
            };
            var actual=saved(body,source(i));
            assert actual.equals(want):"source "+i+": "+actual;
            assert new ArrayList<>(actual.children().keySet()).equals(new ArrayList<>(want.children().keySet()));
            assert saved(body,hopper(i)).equals(row(hopper(i),"hopper",i<4?items(0,1):EMPTY,
                    Map.of("TransferCooldown",new IntTag(i<4?8:0)))):"hopper "+i+": "+saved(body,hopper(i));
        }
        assert saved(body,hopper(6)).equals(row(hopper(6),"hopper",EMPTY,Map.of("TransferCooldown",new IntTag(8))));
        assert saved(body,target(6)).equals(row(target(6),"shulker_box",items(0,1),Map.of()));
    }
    private static final class Immediate extends AbstractExecutorService{
        public void execute(Runnable r){r.run();}public void shutdown(){}public List<Runnable> shutdownNow(){return List.of();}
        public boolean isShutdown(){return false;}public boolean isTerminated(){return false;}
        public boolean awaitTermination(long t,TimeUnit u){return false;}
    }
    public static void main(String[] args)throws Exception{
        var tmp=Files.createTempDirectory("stock-shulker-transfer-save");
        try{
            var root=Files.createDirectory(tmp.resolve("world"));var logs=Files.createDirectory(tmp.resolve("logs"));
            SavedWorldStartTest.setUp(root);var folder=root.resolve("dimensions/minecraft/overworld/region");
            var around=new ArrayList<ChunkPos>();var tickets=new ArrayList<TicketSavedData.Restored>();
            for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++){
                var p=new ChunkPos(CENTER.x()+dx,CENTER.z()+dz);around.add(p);
                write(folder,fixture(p));tickets.add(new TicketSavedData.Restored(p,new Ticket(Type.PREGEN,33)));
            }
            tickets.add(new TicketSavedData.Restored(CENTER,new Ticket(Type.FORCED,32)));
            var path=folder.resolve(CENTER.regionFilename());var log=logs.resolve("journal-1.bin");
            var before=Files.readAllBytes(path);byte[] after;
            var time=new AtomicLong(739);
            try(var owner=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
                var storage=owner.openStockChunkStorage(DIM,StockLocalBlockCommandOwnerTest.settings(root),TICKS,FreshStockLighting::project);
                try(var level=new TicketedStockLevel(1,1,storage,p->{throw new AssertionError("generated "+p);},new Immediate(),true,TICKS,time::get,BOUNDS)){
                    owner.rescueTick(time.get());level.restoreTickets(tickets);
                    for(var p:around)TicketedStockReadinessTest.install(level,p);
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    assert level.blocksTicking(CENTER);
                    var blocks=new LiveBlockUpdates[1];
                    var world=new LivePlayWorld(level,true,e->{});
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int limit){throw new AssertionError("unexpected fluid destruction");}
                        public void event(BlockPos p,int id,int data){}
                        public void sound(BlockPos p,String id){}
                        public void blockChanged(BlockPos p){}
                    },new Random(1),1,2,false,false,false);
                    blocks[0]=new LiveBlockUpdates(world,StockShulkerTransferSaveTest::kind,fluids,64);
                    var observed=new ArrayList<BlockPos>();
                    try(var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),
                            SavedWorldClocks.load(Optional.empty()),new TicketedStockSimulation.Hooks(){
                        public void beforeUnpack(BlockPos.ChunkPos p){
                            var body=level.full(new ChunkPos(p.x(),p.z())).orElseThrow().document();
                            if(body.tag().children().get("block_entities") instanceof ListTag list)
                                for(var row:list.elements())blocks[0].resumeBlockEntity((CompoundTag)row);
                        }
                        public void block(ScheduledBlockTicks.Owned owned){
                            observed.add(owned.tick().position());blocks[0].tick(owned.tick().kind(),owned.tick().position());
                        }
                        public void fluid(ScheduledBlockTicks.Owned owned){throw new AssertionError("unexpected fluid tick");}
                        public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long cut)throws IOException{
                            world.saveTicks(p,q,cut,TICKS);blocks[0].unloadBlockEntities(p);
                        }
                    },time::get)){
                        world.bind(sim);sim.bindRandomTicks(()->0,new Random(7));
                        sim.tickAt(false,time.incrementAndGet(),0);
                        assert observed.isEmpty();
                        for(int i=0;i<7;i++)assert world.hasBlockTick(kind("minecraft:hopper"),hopper(i));
                        time.incrementAndGet();owner.rescueTick(time.get());sim.tickAt(true,time.get(),0);
                        assert observed.size()==7&&new HashSet<>(observed).equals(java.util.stream.IntStream.range(0,7)
                                .mapToObj(StockShulkerTransferSaveTest::hopper).collect(java.util.stream.Collectors.toSet())):observed;
                        var committed=ChunkNbtDocument.read(raw(folder,CENTER));verify(committed);
                        assert Arrays.equals(committed.bytes(),level.full(CENTER).orElseThrow().document().bytes());
                        StockRegionPassTest.verifyCheckpoint(log,List.of(committed));
                    }
                }
                after=raw(folder,CENTER);verify(ChunkNbtDocument.read(after));
            }
            // Restore the original region before reopening to prove the actual journal's durable after-image.
            Files.write(path,before);
            try(var owner=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
                assert Arrays.equals(after,raw(folder,CENTER));
                var storage=owner.openStockChunkStorage(DIM,StockLocalBlockCommandOwnerTest.settings(root),TICKS,FreshStockLighting::project);
                verify(storage.load(CENTER).orElseThrow().document());
                var oldLog=Files.readAllBytes(log);
                try(var level=new TicketedStockLevel(1,1,storage,p->{throw new AssertionError("generated "+p);},new Immediate(),true,TICKS,()->742L,BOUNDS)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new Ticket(Type.PREGEN,33))));
                    TicketedStockReadinessTest.install(level,CENTER);verify(level.full(CENTER).orElseThrow().document());
                }
                assert Arrays.equals(after,raw(folder,CENTER))&&Arrays.equals(oldLog,Files.readAllBytes(log));
            }
            System.out.println("stock shulker transfer save: seven actual scheduled hopper calls, two emptied shulkers omit Items, partial/push/chest/hopper/loot/mismatched controls, physical journal/cold re-admission");
        }finally{try(var walk=Files.walk(tmp)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
