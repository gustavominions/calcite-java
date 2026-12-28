package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.Vec3;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;

/** Native clone retirement with skip-entity-side-effects keeps real resolved
 * container data, recreates its counted owner, and never drops overwritten
 * inventories. All data here comes from the existing stock menu owner. */
public final class StockCloneContainerOwnerTest {
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static int state(String name){return R.blockStates().decode(new StringTag("minecraft:"+name));}
    private static final int AIR=state("air"),STONE=state("stone"),DIRT=state("dirt"),BARRIER=state("barrier"),
            CHEST=state("chest"),BARREL=state("barrel");
    private static BlockPos at(int x){return new BlockPos(x,80,8);}
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private record Update(BlockPos pos,int state,int flags){}
    private static StockStorageMenu menu(LivePlayWorld live,int x,StockStorageMenu.Kind kind)throws Exception{
        return new StockStorageMenu(live,List.of(at(x)),kind,null,true);
    }
    private static Stack stack(String name,int count){return new Stack(StockItemData.id("minecraft:"+name),count,List.of());}
    private static CompoundTag row(LivePlayWorld live,int x){return live.blockEntity(at(x)).orElseThrow();}
    private static Tag items(CompoundTag data){return data.children().get("Items");}
    private static void expectRow(CompoundTag data,int x,String id,Tag items){
        eq(data.children().get("id"),new StringTag("minecraft:"+id));
        eq(data.children().get("x"),new IntTag(x));eq(data.children().get("y"),new IntTag(80));eq(data.children().get("z"),new IntTag(8));
        eq(items(data),items);
    }
    public static void main(String[] args)throws Exception{
        String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(config==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(config);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var temp=Files.createTempDirectory("native-clone-container");var root=temp.resolve("world");
        Tag chestItems,barrelItems;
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
                save.registry(registry);
                try(var owner=factory.open(save)){
                    owner.bindEntityIds(new StockEntityIds(),12345L);owner.bindFunctionRunner(ignored->{});
                    owner.stockGameRules().set("spawn_mobs",0);owner.stockGameRules().set("random_tick_speed",0);
                    var level=owner.level(DIM);var holds=new ArrayList<AutoCloseable>();
                    try{
                        for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)holds.add(level.holdSpawn(new ChunkPos(x,z)));
                        for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)StockLocalBlockCommandOwnerTest.load(level,new ChunkPos(x,z));
                        level.promoteWaitingBodies();level.settleBetweenTicks();owner.tick();
                        var hooks=owner.liveHooks(DIM).orElseThrow();var live=hooks.world();ref[0]=live;
                        eq(LiveChunkEditor.cloneContainerState(CHEST),true);eq(LiveChunkEditor.cloneContainerState(BARREL),true);
                        live.replace(at(4),CHEST);live.replace(at(5),STONE);live.replace(at(6),BARREL);
                        live.replace(at(10),BARREL);live.replace(at(11),DIRT);live.replace(at(12),CHEST);
                        var chest=menu(live,4,StockStorageMenu.Kind.CHEST);chest.writeCommandItem(0,stack("diamond",3));chest.writeCommandItem(7,stack("stone",41));
                        var barrel=menu(live,6,StockStorageMenu.Kind.BARREL);barrel.writeCommandItem(2,stack("iron_ingot",9));
                        menu(live,10,StockStorageMenu.Kind.BARREL).writeCommandItem(1,stack("gold_ingot",15));
                        menu(live,12,StockStorageMenu.Kind.CHEST).writeCommandItem(3,stack("emerald",8));
                        var oldChest=row(live,4);var oldBarrel=row(live,6);
                        chestItems=items(oldChest);barrelItems=items(oldBarrel);
                        eq(live.cloneContainerOwned(at(4),CHEST,oldChest),true);eq(live.cloneContainerOwned(at(6),BARREL,oldBarrel),true);
                        int kind=hooks.blocks().blockKind(CHEST);live.scheduleBlock(kind,at(4),123,0);live.scheduleBlock(kind,at(10),777,-1);
                        var pose=StockCommandPose.player(StockLocalCommandInputTest.player(new Vec3(4.5,80,4.5),0,0));
                        updates.clear();
                        String command="clone 4 80 8 6 80 8 10 80 8 replace normal";
                        var outcome=StockWorldCommands.outcomeAt(command,2,false,pose,owner,true).orElseThrow();
                        eq(outcome.result(),3);eq(outcome.success(),true);eq(outcome.packets(),List.of());
                        eq(updates,List.of(new Update(at(12),BARRIER,834),new Update(at(10),BARRIER,834),new Update(at(11),BARRIER,834),
                                new Update(at(11),STONE,2),new Update(at(10),CHEST,2),new Update(at(12),BARREL,2)));
                        eq(row(live,4),oldChest);eq(row(live,6),oldBarrel);
                        expectRow(row(live,10),10,"chest",chestItems);expectRow(row(live,12),12,"barrel",barrelItems);
                        var targetChest=menu(live,10,StockStorageMenu.Kind.CHEST);eq(targetChest.slot(0),stack("diamond",3));eq(targetChest.slot(7),stack("stone",41));eq(targetChest.slot(1),null);
                        var targetBarrel=menu(live,12,StockStorageMenu.Kind.BARREL);eq(targetBarrel.slot(2),stack("iron_ingot",9));eq(targetBarrel.slot(3),null);
                        var tick=live.cloneBlockTickCut(at(10),at(10),0,0,0).orElseThrow().getFirst();eq(tick.trigger()-live.gameTime(),777L);eq(tick.priority(),-1);
                        // Same coordinate force clone still retires and reloads the real chest.
                        eq(StockWorldCommands.outcomeAt("clone 4 80 8 4 80 8 4 80 8 replace force",2,false,pose,owner,true).orElseThrow().result(),1);
                        eq(row(live,4),oldChest);
                        // Native move deletes the source entity without drops and
                        // loads the copied scalar inventory at the new coordinate.
                        eq(StockWorldCommands.outcomeAt("clone 10 80 8 10 80 8 2 80 8 replace move",2,false,pose,owner,true).orElseThrow().result(),1);
                        eq(live.state(at(10)).orElseThrow(),AIR);eq(live.blockEntity(at(10)),Optional.empty());
                        expectRow(row(live,2),2,"chest",chestItems);
                        eq(live.hasBlockTick(kind,at(10)),true);eq(live.hasBlockTick(kind,at(2)),true);
                        // Unresolved native loot/active menus cannot enter the
                        // clone retirement or fallback direct route.
                        live.blockEntityField(at(6),"LootTable",new StringTag("minecraft:chests/simple_dungeon"));
                        var unresolved=row(live,6);updates.clear();
                        eq(StockWorldCommands.outcomeAt(command,2,false,pose,owner,true),Optional.empty());
                        eq(StockWorldCommands.outcomeAt(command,2,false,pose,owner,false),Optional.empty());
                        eq(updates,List.of());eq(row(live,6),unresolved);
                        live.blockEntityFields(at(6),Map.of(),Set.of("LootTable"));eq(row(live,6),oldBarrel);
                        var active=menu(live,4,StockStorageMenu.Kind.CHEST);active.opened(()->false,()->null);updates.clear();
                        eq(StockWorldCommands.outcomeAt(command,2,false,pose,owner,true),Optional.empty());eq(updates,List.of());eq(row(live,4),oldChest);
                        active.closed(false);
                        eq(StockWorldCommands.outcomeAt(command,1,false,pose,owner,true),Optional.empty());
                    }finally{for(var h:holds)h.close();}
                }
            }
            try(var region=AnvilRegionFile.openReadOnly(root.resolve("dimensions/minecraft/overworld/region"),0,0)){
                var doc=ChunkNbtDocument.readFrom(region,CENTER).orElseThrow();
                var world=SavedChunkFeed.decodeStock(doc,new SavedChunkFeed.Dimension(-64,24,true)).world();
                eq(world.block(2,80,8),CHEST);eq(world.block(4,80,8),CHEST);eq(world.block(5,80,8),STONE);eq(world.block(6,80,8),BARREL);
                eq(world.block(10,80,8),AIR);eq(world.block(11,80,8),STONE);eq(world.block(12,80,8),BARREL);
                var rows=(ListTag)doc.tag().children().get("block_entities");eq(rows.elements().size(),4);
                for(var raw:rows.elements()){
                    var data=(CompoundTag)raw;int x=((IntTag)data.children().get("x")).value();
                    if(x==2||x==4)expectRow(data,x,"chest",chestItems);
                    else if(x==6||x==12)expectRow(data,x,"barrel",barrelItems);
                    else throw new AssertionError("unexpected cold block entity "+data);
                }
            }
            var entities=new ItemEntityAnvil(root.resolve("dimensions/minecraft/overworld/entities"));
            eq(entities.read(CENTER).entities(),List.of());
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
