package calcite.runtime;

import calcite.game.ChunkTickets.*;
import calcite.game.Vec3;
import calcite.world.*;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicBoolean;

/** Actual held stock owner analogue of the save fence in native CAL-3074. */
public final class PausedStockEntityCheckpointTest {
    private static final String OVERWORLD="minecraft:overworld",DEEP="fixture:deep";
    private static final ChunkPos WEST=new ChunkPos(0,0),EAST=new ChunkPos(1,0);
    private static final UUID TRAVELLER=new UUID(3074,1),UNCHANGED=new UUID(3074,2);
    private static ListTag vector(double x,double y,double z){
        return new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)));
    }
    private static CompoundTag item(UUID uuid, double x,double y,double z,double vx,String kind){
        return new CompoundTag(Map.of("id",new StringTag("minecraft:item"),"UUID",LiveItemEntities.uuidTag(uuid),
                "Pos",vector(x,y,z),"Motion",vector(vx,0,0),"NoGravity",new ByteTag((byte)1),
                "Item",new CompoundTag(Map.of("id",new StringTag("minecraft:"+kind),"count",new IntTag(1)))));
    }
    private static CompoundTag unknown(double y){
        return new CompoundTag(Map.of("id",new StringTag("minecraft:armor_stand"),"UUID",LiveItemEntities.uuidTag(UNCHANGED),
                "Pos",vector(22.5,y,8.5),"Motion",vector(0,0,0),"CustomName",new StringTag("do not change")));
    }
    private static void seedTerrain(Path root,String dimension,int minY)throws Exception {
        var dir=root.resolve("dimensions/"+dimension.replace(':','/')+"/region");
        for(int z=-2;z<=2;z++)for(int x=-2;x<=3;x++){
            var pos=new ChunkPos(x,z);
            var doc=ChunkNbtDocument.createFull(pos,minY>>4);
            var fields=new LinkedHashMap<>(doc.tag().children());fields.put("isLightOn",new ByteTag((byte)1));
            try(var file=AnvilRegionFile.open(dir,pos.regionX(),pos.regionZ(),false)){
                doc.withTag(new CompoundTag(fields)).writeTo(file,AnvilCompression.DEFLATE,77);
            }
        }
    }
    private static TicketedStockWorld.MultiDimension open(Path root,SavedWorldStart save,AtomicInteger generates,AtomicBoolean normal)throws Exception{
        var tag=(CompoundTag)NbtCodec.readCompressedNamed(Files.newInputStream(root.resolve("data/minecraft/world_gen_settings.dat")),NbtCodec.DEFAULT_LIMITS).tag();
        var settings=(CompoundTag)tag.children().get("data");
        var specs=List.of(OVERWORLD,DEEP).stream().map(d->new TicketedStockWorld.Spec(d,settings,SavedChunkTicks.stockOwner(),
                pos->{generates.incrementAndGet();throw new AssertionError("paused owner requested generation "+pos);},
                owner->new TicketedStockSimulation.Hooks(){
                    public void block(calcite.game.ScheduledBlockTicks.Owned tick){throw new AssertionError("paused block tick");}
                    public void fluid(calcite.game.ScheduledBlockTicks.Owned tick){throw new AssertionError("paused fluid tick");}
                    public void save(calcite.game.BlockPos.ChunkPos at,SavedChunkTicks.Queues queues,long age){}
                },2,2,d.equals(OVERWORLD),1,1,normal::get,t->{if(!normal.get())throw new AssertionError("paused function");})).toList();
        return new TicketedStockWorld.MultiDimension(save,specs);
    }
    private static void load(TicketedStockLevel level)throws Exception{
        level.restoreTickets(List.of(new TicketSavedData.Restored(WEST,new Ticket(Type.FORCED,31)),
                new TicketSavedData.Restored(EAST,new Ticket(Type.FORCED,31))));
        long stop=System.nanoTime()+TimeUnit.SECONDS.toNanos(20);
        var cols=new ArrayList<ChunkPos>();
        for(int z=-2;z<=2;z++)for(int x=-2;x<=3;x++)cols.add(new ChunkPos(x,z));
        while(!level.entityTickingColumns().containsAll(List.of(WEST,EAST))){
            if(System.nanoTime()>stop)throw new AssertionError("real owner entity ticking timeout "+level.entityTickingColumns());
            for(var pos:cols)if(level.full(pos).isEmpty())level.startWork(pos,true);
            level.promoteWaitingBodies();level.settleBetweenTicks();
            Thread.sleep(1);
        }
    }
    private static List<CompoundTag> find(ItemEntityAnvil store,ChunkPos pos,UUID uuid)throws Exception{
        return store.read(pos).entities().stream().filter(t->uuid.equals(LiveItemEntities.uuid(t.children().get("UUID")))).toList();
    }
    private static void once(ItemEntityAnvil store,ChunkPos expected,UUID uuid)throws Exception{
        var other=expected.equals(WEST)?EAST:WEST;
        if(find(store,expected,uuid).size()!=1||!find(store,other,uuid).isEmpty())
            throw new AssertionError("entity not exactly once in its saved column "+uuid);
    }
    private static LiveItemEntities.View drop(LiveItemEntities items,Vec3 p)throws Exception{
        return items.drop(null,new Stack(StockItemData.id("minecraft:diamond"),1,List.of()),p,new Vec3(0,0,0),20).orElseThrow();
    }
    private static void eq(Object got,Object want){if(!Objects.equals(got,want))throw new AssertionError(got+" != "+want);}
    public static void main(String[] args)throws Exception{
        var scratch=Files.createTempDirectory("paused-stock-checkpoint");
        try{
            var root=Files.createDirectory(scratch.resolve("world"));
            var logs=Files.createDirectory(scratch.resolve("rescue"));
            calcite.world.SavedWorldStartTest.setUp(root);
            seedTerrain(root,OVERWORLD,-64);seedTerrain(root,DEEP,0);
            UUID pausedItem,pausedDeep,closeOnly;
            var initial=new ItemEntityAnvil(root.resolve("dimensions/minecraft/overworld/entities"));
            var initialDeep=new ItemEntityAnvil(root.resolve("dimensions/fixture/deep/entities"));
            var untouched=unknown(64);
            initial.initializeIfAbsent(WEST,List.of(item(TRAVELLER,15.9,64,8.5,3,"stone")),0,()->{});
            initial.initializeIfAbsent(EAST,List.of(untouched),0,()->{});
            initialDeep.initializeIfAbsent(WEST,List.of(),0,()->{});
            initialDeep.initializeIfAbsent(EAST,List.of(),0,()->{});
            try(var save=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
                var generates=new AtomicInteger();var normal=new AtomicBoolean(true);
                try(var world=open(root,save,generates,normal)){
                    var stock=save.stockEntityStorage(OVERWORLD);var other=save.stockEntityStorage(DEEP);
                    world.bindItems(save,new AtomicInteger()::incrementAndGet);
                    var a=world.liveItems(OVERWORLD).orElseThrow();var b=world.liveItems(DEEP).orElseThrow();
                    for(String d:List.of(OVERWORLD,DEEP))load(world.level(d));
                    for(var owner:List.of(a,b)){owner.activate(WEST);owner.activate(EAST);}
                    // This actual body turn precedes the pause. It dirties both entity
                    // columns without setting the item-transfer flag used for player actions.
                    long beforeAge=world.gameTime();save.rescueTick(beforeAge+1);world.tick();
                    eq(world.gameTime(),beforeAge+1);
                    normal.set(false);
                    if(a.pendingTransfers()||a.views().getFirst().position().x()<16)throw new AssertionError("ordinary cross-column move");
                    once(stock,WEST,TRAVELLER); // dirty, not saved yet
                    long pausedAge=world.gameTime();
                    var before=a.views();
                    save.rescueTick(pausedAge);
                    world.tick(); // no living/entity turn in the paused world
                    eq(world.gameTime(),pausedAge);
                    eq(a.views(),before);
                    world.checkpointEntities();
                    once(stock,EAST,TRAVELLER);
                    eq(find(stock,EAST,UNCHANGED),List.of(untouched));
                    // Supported owner mutations while paused; no tick or age change
                    // between mutation and the actual checkpoint.
                    pausedItem=drop(a,new Vec3(20.5,64,9.5)).uuid();
                    pausedDeep=drop(b,new Vec3(4.5,64,9.5)).uuid();
                    if(!a.pendingTransfers()||!b.pendingTransfers())throw new AssertionError("paused mutation did not dirty owner");
                    world.checkpointEntities();
                    eq(world.gameTime(),pausedAge);
                    once(stock,EAST,pausedItem);once(other,WEST,pausedDeep);
                    eq(find(stock,EAST,UNCHANGED),List.of(untouched));
                    // A subsequent paused mutation has no explicit checkpoint: orderly
                    // close must drain it, even when a normal tick never runs again.
                    closeOnly=drop(b,new Vec3(18.5,64,9.5)).uuid();
                    if(!find(other,EAST,closeOnly).isEmpty())throw new AssertionError("fixture was already saved");
                    eq(generates.get(),0);
                }
            }
            // The disposable world has drained and released its lock. Simulate loss
            // of the two complete entity region files, leaving the real journal.
            // Both final columns (including the source clear) must replay.
            var aPath=root.resolve("dimensions/minecraft/overworld/entities");
            var bPath=root.resolve("dimensions/fixture/deep/entities");
            var actual=new ItemEntityAnvil(aPath);var actualDeep=new ItemEntityAnvil(bPath);
            var aWest=actual.read(WEST).root();var aEast=actual.read(EAST).root();
            var bWest=actualDeep.read(WEST).root();var bEast=actualDeep.read(EAST).root();
            if(!Files.isRegularFile(logs.resolve("journal-1.bin")))throw new AssertionError("no retained stock rescue journal");
            Files.delete(aPath.resolve("r.0.0.mca"));Files.delete(bPath.resolve("r.0.0.mca"));
            if(!new ItemEntityAnvil(aPath).read(EAST).entities().isEmpty())throw new AssertionError("fixture loss did not occur");
            try(var reopened=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20);var world=open(root,reopened,new AtomicInteger(),new AtomicBoolean(false))){
                var stock=reopened.stockEntityStorage(OVERWORLD);var other=reopened.stockEntityStorage(DEEP);
                once(stock,EAST,TRAVELLER);once(stock,EAST,pausedItem);once(stock,EAST,UNCHANGED);
                eq(find(stock,EAST,UNCHANGED),List.of(unknown(64)));
                once(other,WEST,pausedDeep);once(other,EAST,closeOnly);
                eq(stock.read(WEST).entities().size(),0);eq(stock.read(EAST).entities().size(),3);
                eq(other.read(WEST).entities().size(),1);eq(other.read(EAST).entities().size(),1);
                eq(stock.read(WEST).root(),aWest);eq(stock.read(EAST).root(),aEast);
                eq(other.read(WEST).root(),bWest);eq(other.read(EAST).root(),bEast);
            }
            System.out.println("CAL-3074 stock pause analogue: actual two-dimension owner, normal dirty move, paused checkpoint, close without another tick, two lost entity-region files replayed, four exact Anvil roots, five unique identities and unchanged unknown row");
        }finally{try(var paths=Files.walk(scratch)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
