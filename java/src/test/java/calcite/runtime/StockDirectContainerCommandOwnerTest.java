package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.Vec3;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;

/** Actual native setblock/fill skip-drop command lifecycle for ordinary
 * counted stock containers, with exact flags and structured outcomes. */
public final class StockDirectContainerCommandOwnerTest {
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static int state(String name){return R.blockStates().decode(new StringTag("minecraft:"+name));}
    private static final int AIR=state("air"),STONE=state("stone"),DIRT=state("dirt"),CHEST=state("chest"),BARREL=state("barrel");
    private static BlockPos at(int x,int z){return new BlockPos(x,80,z);}
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private record Update(BlockPos pos,int state,int flags){}
    private static StockStorageMenu menu(LivePlayWorld live,BlockPos pos,StockStorageMenu.Kind kind)throws Exception{
        return new StockStorageMenu(live,List.of(pos),kind,null,true);
    }
    private static Stack stack(String name,int count){return new Stack(StockItemData.id("minecraft:"+name),count,List.of());}
    private static CompoundTag row(LivePlayWorld live,BlockPos pos){return live.blockEntity(pos).orElseThrow();}
    public static void main(String[] args)throws Exception{
        String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(config==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(config);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var temp=Files.createTempDirectory("native-direct-container");var root=temp.resolve("world");
        int rotated=R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:chest"),
                "properties",new CompoundTag(Map.of("facing",new StringTag("east"),"type",new StringTag("single"),"waterlogged",new StringTag("false"))))));
        Tag keptItems;
        try{
            StockWorldInitializer.createFlat(root,assets,42);
            var updates=new ArrayList<Update>();var ref=new LivePlayWorld[1];
            var ctor=Class.forName("calcite.OnlineWorldFactory").getDeclaredConstructor(
                    Path.class,PinnedVanillaRegistrySnapshot.class,LiveBlockPublications.class,
                    java.util.function.BiConsumer.class,java.util.function.BooleanSupplier.class,boolean.class);
            ctor.setAccessible(true);
            var factory=(PreparedCohortService.TicketedWorldFactory)ctor.newInstance(assets,registry,new LiveBlockPublications(),
                    (java.util.function.BiConsumer<String,LiveChunkEditor.Edit>)(dim,edit)->{
                        if(DIM.equals(dim)&&edit.block()!=null&&ref[0]!=null){
                            var p=calcite.world.BlockPos.unpack(edit.block().packedPosition());
                            updates.add(new Update(new BlockPos(p.x(),p.y(),p.z()),edit.block().stateId(),ref[0].updateFlags()));
                        }
                    },(java.util.function.BooleanSupplier)()->true,true);
            try(var save=SavedWorldStart.open(root)){
                save.registry(registry);var storage=new StockDataCommands(root);storage.bind(save);
                try(var owner=factory.open(save)){
                    owner.bindEntityIds(new StockEntityIds(),12345L);owner.bindFunctionRunner(ignored->{});
                    owner.stockGameRules().set("spawn_mobs",0);owner.stockGameRules().set("random_tick_speed",0);
                    var level=owner.level(DIM);var holds=new ArrayList<AutoCloseable>();
                    try{
                        for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)holds.add(level.holdSpawn(new ChunkPos(x,z)));
                        for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)StockLocalBlockCommandOwnerTest.load(level,new ChunkPos(x,z));
                        level.promoteWaitingBodies();level.settleBetweenTicks();owner.tick();
                        var live=owner.liveHooks(DIM).orElseThrow().world();ref[0]=live;
                        var player=StockLocalCommandInputTest.player(new Vec3(4.5,80,4.5),0,0);var pose=StockCommandPose.player(player);
                        var chest=at(4,4);var barrel=at(7,4);var orient=at(10,4);
                        live.replace(chest,CHEST);live.replace(barrel,BARREL);live.replace(orient,CHEST);
                        menu(live,chest,StockStorageMenu.Kind.CHEST).writeCommandItem(0,stack("diamond",3));
                        menu(live,barrel,StockStorageMenu.Kind.BARREL).writeCommandItem(2,stack("iron_ingot",9));
                        menu(live,orient,StockStorageMenu.Kind.CHEST).writeCommandItem(7,stack("stone",41));
                        keptItems=row(live,orient).children().get("Items");updates.clear();
                        var result=StockWorldCommands.outcomeAt("setblock 4 80 4 stone replace",2,false,pose,owner,true).orElseThrow();
                        eq(result.success(),true);eq(result.result(),1);eq(result.packets(),List.of());
                        eq(updates,List.of(new Update(chest,STONE,258)));eq(live.blockEntity(chest),Optional.empty());
                        updates.clear();
                        eq(StockWorldCommands.outcomeAt("setblock 7 80 4 chest strict",2,false,pose,owner,true).orElseThrow().result(),1);
                        eq(updates,List.of(new Update(barrel,CHEST,834)));eq(menu(live,barrel,StockStorageMenu.Kind.CHEST).slot(2),null);
                        updates.clear();
                        eq(StockWorldCommands.outcomeAt("setblock 10 80 4 chest[facing=east,type=single,waterlogged=false] replace",2,false,pose,owner,true).orElseThrow().result(),1);
                        eq(updates,List.of(new Update(orient,rotated,258)));eq(row(live,orient).children().get("Items"),keptItems);
                        eq(menu(live,orient,StockStorageMenu.Kind.CHEST).slot(7),stack("stone",41));
                        updates.clear();
                        eq(StockWorldCommands.outcomeAt("setblock 10 80 4 stone keep",2,false,pose,owner,true).orElseThrow().success(),false);
                        eq(StockWorldCommands.outcomeAt("setblock 10 80 4 chest[facing=east,type=single,waterlogged=false] replace",2,false,pose,owner,true).orElseThrow().success(),false);
                        eq(updates,List.of());
                        var a=at(4,9);var b=at(5,9);var c=at(6,9);
                        live.replace(a,CHEST);live.replace(b,STONE);live.replace(c,BARREL);
                        menu(live,a,StockStorageMenu.Kind.CHEST).writeCommandItem(1,stack("emerald",8));
                        menu(live,c,StockStorageMenu.Kind.BARREL).writeCommandItem(3,stack("gold_ingot",15));
                        updates.clear();
                        StockExecuteCommand.Dispatcher no=(command,p,players)->{throw new AssertionError("arbitrary dispatcher");};
                        eq(StockExecuteCommand.execute("execute store result storage fixture:direct count int 1 run fill 4 80 9 6 80 9 dirt",2,false,player,List.of(player),owner,null,storage,null,no).orElseThrow(),List.of());
                        eq(storage.getOutcome("data get storage fixture:direct count",2,false).orElseThrow().result(),3);
                        eq(updates,List.of(new Update(a,DIRT,258),new Update(b,DIRT,258),new Update(c,DIRT,258)));
                        eq(live.blockEntity(a),Optional.empty());eq(live.blockEntity(c),Optional.empty());
                        updates.clear();
                        eq(StockWorldCommands.outcomeAt("fill 4 80 9 5 80 9 barrel strict",2,false,pose,owner,true).orElseThrow().result(),2);
                        eq(updates,List.of(new Update(a,BARREL,834),new Update(b,BARREL,834)));
                        eq(menu(live,a,StockStorageMenu.Kind.BARREL).slot(1),null);eq(menu(live,b,StockStorageMenu.Kind.BARREL).slot(1),null);
                        updates.clear();
                        eq(StockWorldCommands.outcomeAt("fill 4 80 9 5 80 9 barrel",2,false,pose,owner,true).orElseThrow().success(),false);
                        // A pair requiring native chest shape ownership is
                        // refused before either destination is modified.
                        eq(StockWorldCommands.outcomeAt("fill 4 80 9 5 80 9 chest",2,false,pose,owner,true),Optional.empty());
                        eq(updates,List.of());eq(live.state(a).orElseThrow(),BARREL);eq(live.state(b).orElseThrow(),BARREL);
                        // An unresolved target later in fill cannot allow a
                        // preceding valid target to be partially overwritten.
                        live.blockEntityField(b,"LootTable",new StringTag("minecraft:chests/simple_dungeon"));var opaque=row(live,b);
                        eq(StockWorldCommands.outcomeAt("fill 4 80 9 5 80 9 stone",2,false,pose,owner,true),Optional.empty());
                        eq(updates,List.of());eq(live.state(a).orElseThrow(),BARREL);eq(row(live,b),opaque);
                        live.blockEntityFields(b,Map.of(),Set.of("LootTable"));
                        var active=menu(live,orient,StockStorageMenu.Kind.CHEST);active.opened(()->false,()->null);updates.clear();
                        eq(StockWorldCommands.outcomeAt("setblock 10 80 4 stone",2,false,pose,owner,true),Optional.empty());
                        eq(updates,List.of());eq(row(live,orient).children().get("Items"),keptItems);active.closed(false);
                        eq(StockWorldCommands.outcomeAt("setblock 10 80 4 stone",1,false,pose,owner,true),Optional.empty());
                    }finally{for(var h:holds)h.close();}
                }
            }
            try(var region=AnvilRegionFile.openReadOnly(root.resolve("dimensions/minecraft/overworld/region"),0,0)){
                var doc=ChunkNbtDocument.readFrom(region,CENTER).orElseThrow();
                var world=SavedChunkFeed.decodeStock(doc,new SavedChunkFeed.Dimension(-64,24,true)).world();
                eq(world.block(4,80,4),STONE);eq(world.block(7,80,4),CHEST);eq(world.block(10,80,4),rotated);
                eq(world.block(4,80,9),BARREL);eq(world.block(5,80,9),BARREL);eq(world.block(6,80,9),DIRT);
                var rows=(ListTag)doc.tag().children().get("block_entities");eq(rows.elements().size(),4);
                for(var raw:rows.elements()){
                    var data=(CompoundTag)raw;int x=((IntTag)data.children().get("x")).value();int z=((IntTag)data.children().get("z")).value();
                    var contents=(ListTag)data.children().get("Items");
                    if(x==10&&z==4)eq(contents,keptItems);else eq(contents.elements(),List.of());
                }
            }
            try(var save=SavedWorldStart.open(root)){
                save.registry(registry);var storage=new StockDataCommands(root);storage.bind(save);
                eq(storage.getOutcome("data get storage fixture:direct count",2,false).orElseThrow().result(),3);
            }
            eq(new ItemEntityAnvil(root.resolve("dimensions/minecraft/overworld/entities")).read(CENTER).entities(),List.of());
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
