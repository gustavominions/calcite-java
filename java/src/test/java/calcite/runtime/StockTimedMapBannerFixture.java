package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.game.AuthoritativeMovement.Mode;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.nio.file.*;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;

/** Real selected-hand banner use, followed by two physical map-only rescue cuts. */
public final class StockTimedMapBannerFixture {
    private static final String OVER="minecraft:overworld",END="minecraft:the_end";
    private static final List<Integer> IDS=List.of(7,8,9);
    private static final BlockPos KEEP=new BlockPos(17,39,16),CHANGE=new BlockPos(18,39,16),RED=new BlockPos(19,39,16);
    private StockTimedMapBannerFixture(){}
    private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    private static Path file(Path world,int id){return world.resolve("data/minecraft/maps/"+id+".dat");}
    private static Map<Integer,byte[]> bodies(Path world)throws Exception{
        var out=new LinkedHashMap<Integer,byte[]>();
        for(int id:IDS)out.put(id,Files.readAllBytes(file(world,id)));
        return Collections.unmodifiableMap(out);
    }
    private static StockPlayInventoryOwner inventory(SavedWorldStart saved,StockMapScaling maps,Path root,int id)throws Exception{
        var inv=new PlayerInventory<Stack>();
        inv.setSlot(0,0,new Stack(StockItemData.id("minecraft:filled_map"),1,List.of(new Change(Component.MAP_ID,new NumberValue(id)))));
        var files=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());var uuid=new UUID(1838,id);
        files.save(uuid,StockPlayerSlots.write(new CompoundTag(Map.of("DataVersion",new IntTag(PlayerSaveFiles.VERSION))),inv,0));
        return new StockPlayInventoryOwner(files.load(uuid).orElseThrow().data(),0,()->true,null,maps,saved.stockPlayerInventory());
    }
    private static Tag row(BlockPos at,String color,String name){
        return new CompoundTag(Map.of("pos",new IntArrayTag(new int[]{at.x(),at.y(),at.z()}),"color",new StringTag(color),"name",new StringTag(name)));
    }
    private static void expected(StockMapScaling.MapData map,Tag... expected){
        var index=new HashMap<String,Tag>();
        for(var raw:expected){int[] p=((IntArrayTag)((CompoundTag)raw).children().get("pos")).value();
            index.put("banner-"+p[0]+","+p[1]+","+p[2],raw);}
        check(Objects.equals(map.contents().banners(),new ListTag(10,List.copyOf(index.values()))),"native packed banner index/order differs");
    }
    public record Cuts(Map<Integer,byte[]> first,Map<Integer,byte[]> last){}
    private static void hold(TicketedStockLevel level)throws Exception{
        var held=new ArrayList<TicketSavedData.Restored>();
        for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++)held.add(new TicketSavedData.Restored(new ChunkPos(x,z),new ChunkTickets.Ticket(ChunkTickets.Type.PREGEN,33)));
        level.restoreTickets(held);for(var p:level.fullDemand())StockLocalBlockCommandOwnerTest.load(level,p);
    }
    public static Cuts produce(Path root,Path journal)throws Exception{
        StockEndMapRasterOwnerTest.seedEnd(root);
        StockRasterBannerCheckOwnerTest.seedBannerChunk(root,END,false);
        var terrain=root.resolve("dimensions/minecraft/the_end/region/r.0.0.mca");
        for(int id:IDS){
            var raster=new byte[16384];for(int i=0;i<raster.length;i++)raster[i]=(byte)(id+31*i);
            // Distinct flags, but no frame or guest marks. Both locked
            // tracking and nontracking, including unlimited tracking.
            var data=new StockMapScaling.MapData(END,16,16,id-7,id!=8,id==9,true,
                    new StockMapScaling.SavedContents(new ByteArrayTag(raster),null,null,null));
            StockMapBannerUseOwnerTest.seedMap(root,id,data);
        }
        // Finish ordinary physical block-entity hydration on the
        // canonical stock owner before enabling this map-only journal.
        try(var warm=SavedWorldStart.open(root);
            var levels=new TicketedStockWorld.MultiDimension(warm,List.of(StockEndMapRasterOwnerTest.spec(root,OVER),
                    StockEndMapRasterOwnerTest.spec(root,END)))){hold(levels.level(END));}
        var original=bodies(root);
        Map<Integer,byte[]> first,last;
        byte[] syncedCut;
        try(var saved=SavedWorldStart.openWithRescueJournal(root,journal,"world",16L<<20);
            var levels=new TicketedStockWorld.MultiDimension(saved,List.of(StockEndMapRasterOwnerTest.spec(root,OVER),
                    StockEndMapRasterOwnerTest.spec(root,END)))){
            var level=levels.level(END);
            hold(level);
            var demand=Set.copyOf(level.fullDemand());
            byte[] beforeTerrain=Files.readAllBytes(terrain);
            var maps=saved.stockMapScaling();
            var world=new LivePlayWorld(level,false,change->{throw new AssertionError("banner use changed terrain");});
            var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                public void destroyWithDrops(BlockPos p,int limit){throw new AssertionError();}
                public void event(BlockPos p,int id,int data){throw new AssertionError();}
                public void sound(BlockPos p,String id){throw new AssertionError();}
                public void blockChanged(BlockPos p){throw new AssertionError();}
            },new Random(1),1,2,false,false,false);
            var reg=VanillaWorldRegistries.v26_4_1();
            var blocks=new LiveBlockUpdates(world,k->reg.blockStates().decode(new StringTag(k)),fluids,512);
            var inputs=new ArrayList<LiveBlockUseIngress>();
            var moves=new ArrayList<AtomicReference<AuthoritativeMovement.Snapshot>>();
            for(int id:IDS){
                var motion=new AtomicReference<>(StockMapBannerUseOwnerTest.motion(KEEP,Mode.SURVIVAL,true));moves.add(motion);
                var actor=inventory(saved,maps,root,id);var stats=new PlayerStatistics(true);actor.bindStatistics(stats);
                var input=new LiveBlockUseIngress(world,blocks,actor,motion::get,()->false,0,256,p->true,
                        p->false,box->true,h->{},null,false,MovementShapeCatalog.builtin(),new UUID(1838,id));
                input.withPlayerEntity(id);
                input.withMapBannerUse(maps,END,levels::authoritativeGameTime);inputs.add(input);
                StockMapBannerUseOwnerTest.use(input,KEEP,1,0,true);
                motion.set(StockMapBannerUseOwnerTest.motion(CHANGE,Mode.SURVIVAL,true));
                StockMapBannerUseOwnerTest.use(input,CHANGE,2,0,true);
                check(stats.value("minecraft:used","minecraft:filled_map")==2,"actual banner use owner refused map "+id);
                expected(maps.snapshot(id),row(KEEP,"blue","keep"),row(CHANGE,"blue","new"));
                check(Arrays.equals(original.get(id),Files.readAllBytes(file(root,id))),"banner checkpoint published too early");
            }
            saved.rescueTick(10);saved.checkpointStockMapFrames();first=bodies(root);
            for(int n=0;n<IDS.size();n++){
                int id=IDS.get(n);var move=moves.get(n);var input=inputs.get(n);
                move.set(StockMapBannerUseOwnerTest.motion(KEEP,Mode.SURVIVAL,true));
                StockMapBannerUseOwnerTest.use(input,KEEP,3,0,true);
                move.set(StockMapBannerUseOwnerTest.motion(RED,Mode.SURVIVAL,true));
                StockMapBannerUseOwnerTest.use(input,RED,4,0,true);
                expected(maps.snapshot(id),row(CHANGE,"blue","new"),row(RED,"red","same name"));
                check(Arrays.equals(first.get(id),Files.readAllBytes(file(root,id))),"second banner cut published too early");
            }
            check(demand.equals(Set.copyOf(level.fullDemand())),"banner recovery witness broadened terrain demand");
            saved.rescueTick(40);saved.checkpointStockMapFrames();last=bodies(root);
            // Snapshot the actual durable journal at the tested cut,
            // before the independent orderly world-stop terrain drain.
            // The simulated interruption will use this exact prefix.
            syncedCut=Files.readAllBytes(journal.resolve("journal-1.bin"));
            check(Arrays.equals(beforeTerrain,Files.readAllBytes(terrain)),"banner map-only checkpoints changed physical region");
        }
        for(int id:IDS)check(!Arrays.equals(original.get(id),first.get(id))&&!Arrays.equals(first.get(id),last.get(id)),"missing physical map banner mutation");
        byte[] closed=Files.readAllBytes(journal.resolve("journal-1.bin"));
        check(closed.length>=syncedCut.length&&Arrays.equals(syncedCut,Arrays.copyOf(closed,syncedCut.length)),
                "orderly stop did not preserve the exact synced cut");
        Files.write(journal.resolve("journal-1.bin"),syncedCut);
        return new Cuts(first,last);
    }
}
