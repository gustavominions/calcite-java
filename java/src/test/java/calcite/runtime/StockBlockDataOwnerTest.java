package calcite.runtime;

import calcite.LocatorStockWorldFixture;
import calcite.game.BlockPos;
import calcite.game.Vec3;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;

/** Actual stock block-data query/count/Items transfer, with the existing
 * loaded container owner, typed execute result callbacks, and durable saves. */
public final class StockBlockDataOwnerTest {
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static int state(String name){return R.blockStates().decode(new StringTag("minecraft:"+name));}
    private static final int CHEST=state("chest"),BARREL=state("barrel"),STONE=state("stone");
    private static final BlockPos SRC=new BlockPos(4,80,8),DST=new BlockPos(8,80,8);
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static String key(List<byte[]> packets)throws Exception{
        eq(packets.size(),1);var content=(CompoundTag)PlayChatPresentation.decodeSystem(packets.getFirst()).content();
        if(content.children().get("extra") instanceof ListTag list&&content.children().get("translate")==null)content=(CompoundTag)list.elements().getFirst();
        return ((StringTag)content.children().get("translate")).value();
    }
    private static Stack stack(String id,int count){return new Stack(StockItemData.id("minecraft:"+id),count,List.of());}
    private static StockStorageMenu menu(LivePlayWorld live,BlockPos pos,StockStorageMenu.Kind kind)throws Exception{
        return new StockStorageMenu(live,List.of(pos),kind,null,true);
    }
    public static void main(String[] args)throws Exception{
        String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(config==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(config);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var temp=Files.createTempDirectory("stock-block-data-owner");var root=temp.resolve("world");
        CompoundTag sourceRow;
        try{
            StockWorldInitializer.createFlat(root,assets,42);
            try(var save=SavedWorldStart.open(root)){
                save.registry(registry);var storage=new StockDataCommands(root);storage.bind(save);
                var publications=new LiveBlockPublications();
                try(var owner=LocatorStockWorldFixture.factory(assets,registry,publications,new TickRate()).open(save)){
                    owner.bindEntityIds(new StockEntityIds(),12345L);
                    var level=owner.level(DIM);var holds=new ArrayList<AutoCloseable>();
                    try{
                        for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)holds.add(level.holdSpawn(new ChunkPos(x,z)));
                        for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)StockLocalBlockCommandOwnerTest.load(level,new ChunkPos(x,z));
                        var live=owner.liveHooks(DIM).orElseThrow().world();
                        live.replace(SRC,CHEST);live.replace(DST,BARREL);
                        var chest=menu(live,SRC,StockStorageMenu.Kind.CHEST);
                        chest.writeCommandItem(0,stack("diamond",3));chest.writeCommandItem(7,stack("stone",41));
                        menu(live,DST,StockStorageMenu.Kind.BARREL).writeCommandItem(2,stack("iron_ingot",9));
                        sourceRow=live.blockEntity(SRC).orElseThrow();var originalDst=live.blockEntity(DST).orElseThrow();
                        var player=StockLocalCommandInputTest.player(new Vec3(4.5,80,8.5),0,0);var pose=StockCommandPose.player(player);
                        var read=StockDataCommands.parseBlockGet("data get block 4 80 8 Items",2).orElseThrow();
                        var outcome=StockDataCommands.blockGet(read,pose,owner,true).orElseThrow();
                        eq(outcome.success(),true);eq(outcome.result(),2);eq(key(outcome.packets()),"commands.data.block.query");
                        var full=StockDataCommands.blockGet(StockDataCommands.parseBlockGet("data get block 4 80 8",2).orElseThrow(),pose,owner,true).orElseThrow();
                        eq(full.result(),1);eq(key(full.packets()),"commands.data.block.query");
                        var scaled=StockDataCommands.blockGet(StockDataCommands.parseBlockGet("data get block ~ ~ ~ Items[{Slot:7b}].count -0.5",2).orElseThrow(),pose,owner,true).orElseThrow();
                        eq(scaled.result(),-21);eq(key(scaled.packets()),"commands.data.block.get");
                        var direct=StockDataCommands.executeBlock("data get block 4 80 8 Items[].count",2,true,player,owner).orElseThrow();
                        eq(key(direct),"commands.data.get.multiple");
                        eq(key(StockDataCommands.executeBlock("data get block 4 80 8 Items 1",2,true,player,owner).orElseThrow()),"commands.data.get.invalid");
                        eq(key(StockDataCommands.executeBlock("data get block 5 80 8",2,true,player,owner).orElseThrow()),"commands.data.block.invalid");
                        eq(key(StockDataCommands.executeBlock("data get block 10000 80 10000",2,true,player,owner).orElseThrow()),"argument.pos.unloaded");
                        StockExecuteCommand.Dispatcher no=(command,p,players)->{throw new AssertionError("unowned dispatcher "+command);};
                        java.util.function.Function<String,List<byte[]>> run=command->{
                            try{return StockExecuteCommand.execute(command,2,false,player,List.of(player),owner,null,storage,null,no).orElseThrow();}
                            catch(java.io.IOException error){throw new java.io.UncheckedIOException(error);}
                        };
                        eq(run.apply("execute positioned 4 80 8 store result storage fixture:block count int 1 run data get block ~ ~ ~ Items"),List.of());
                        eq(storage.getOutcome("data get storage fixture:block count",2,false).orElseThrow().result(),2);
                        eq(run.apply("execute store result storage fixture:block condition int 1 run execute if data block 4 80 8 Items[]"),List.of());
                        eq(storage.getOutcome("data get storage fixture:block condition",2,false).orElseThrow().result(),2);
                        eq(run.apply("execute unless data block 4 80 8 Items[{Slot:2b}] if data block 4 80 8 Items[{Slot:7b}] run setblock 6 80 8 stone"),List.of());
                        eq(live.state(new BlockPos(6,80,8)).orElseThrow(),STONE);
                        eq(key(run.apply("execute store success storage fixture:block invalid int 1 run execute unless data block 5 80 8 Items")),"commands.data.block.invalid");
                        eq(storage.getOutcome("data get storage fixture:block invalid",2,false).orElseThrow().result(),0);
                        publications.drain();
                        String copy="data modify block 8 80 8 Items set from block 4 80 8 Items";
                        eq(key(StockDataCommands.executeBlock(copy,2,true,player,owner).orElseThrow()),"commands.data.block.modified");
                        var target=menu(live,DST,StockStorageMenu.Kind.BARREL);
                        eq(target.slot(0),stack("diamond",3));eq(target.slot(7),stack("stone",41));eq(target.slot(2),null);
                        eq(live.blockEntity(SRC).orElseThrow(),sourceRow);
                        eq(live.blockEntity(DST).orElseThrow().children().get("Items"),sourceRow.children().get("Items"));
                        var expected=PlayBlockActionPackets.writeResponse(new PlayBlockActionPackets.Update(DST.pack(),BARREL));
                        var notified=publications.drain();eq(notified.size(),1);eq(Arrays.equals(notified.getFirst().body(),expected),true);
                        eq(key(StockDataCommands.executeBlock(copy,2,true,player,owner).orElseThrow()),"commands.data.merge.failed");eq(publications.drain(),List.of());
                        // Only source-copy/reset of canonical Items is admitted.
                        eq(StockDataCommands.executeBlock("data merge block 8 80 8 {Items:[]}",2,true,player,owner),Optional.empty());
                        eq(StockDataCommands.executeBlock("data modify block 8 80 8 x set from block 4 80 8 x",2,true,player,owner),Optional.empty());
                        eq(StockDataCommands.executeBlock(copy,1,true,player,owner),Optional.empty());
                        // Unsupported LootTable is not an empty condition or a
                        // source value; no data owner is silently mutated.
                        live.blockEntityField(SRC,"LootTable",new StringTag("minecraft:chests/simple_dungeon"));var opaque=live.blockEntity(SRC).orElseThrow();
                        eq(StockDataCommands.executeBlock(copy,2,true,player,owner),Optional.empty());
                        eq(StockDataCommands.executeBlock("data get block 4 80 8",2,true,player,owner),Optional.empty());
                        eq(live.blockEntity(SRC).orElseThrow(),opaque);live.blockEntityFields(SRC,Map.of(),Set.of("LootTable"));
                        eq(live.blockEntity(SRC).orElseThrow(),sourceRow);
                        // Existing active container menu guards target mutation.
                        target.opened(()->true,()->null);
                        eq(StockDataCommands.executeBlock("data remove block 8 80 8 Items",2,true,player,owner),Optional.empty());
                        target.closed(true);publications.drain();
                        eq(key(StockDataCommands.executeBlock("data remove block 8 80 8 Items",2,true,player,owner).orElseThrow()),"commands.data.block.modified");
                        eq(menu(live,DST,StockStorageMenu.Kind.BARREL).slot(0),null);
                        eq(live.blockEntity(DST).orElseThrow().children().get("Items"),new ListTag(0,List.of()));
                        eq(Arrays.equals(publications.drain().getFirst().body(),expected),true);
                        eq(run.apply("execute store result storage fixture:block copied int 1 run data modify block 8 80 8 Items set from block 4 80 8 Items"),List.of());
                        eq(storage.getOutcome("data get storage fixture:block copied",2,false).orElseThrow().result(),1);
                        eq(menu(live,DST,StockStorageMenu.Kind.BARREL).slot(7),stack("stone",41));
                        eq(run.apply("execute store result storage fixture:block removed int 1 run data remove block 8 80 8 Items"),List.of());
                        eq(storage.getOutcome("data get storage fixture:block removed",2,false).orElseThrow().result(),1);
                        eq(menu(live,DST,StockStorageMenu.Kind.BARREL).slot(7),null);
                    }finally{for(var h:holds)h.close();}
                }
            }
            try(var region=AnvilRegionFile.openReadOnly(root.resolve("dimensions/minecraft/overworld/region"),0,0)){
                var doc=ChunkNbtDocument.readFrom(region,CENTER).orElseThrow();var rows=(ListTag)doc.tag().children().get("block_entities");
                eq(rows.elements().size(),2);
                eq(rows.elements().stream().filter(t->sourceRow.equals(t)).count(),1L);
                var target=rows.elements().stream().map(t->(CompoundTag)t).filter(t->new IntTag(8).equals(t.children().get("x"))).findFirst().orElseThrow();
                eq(target.children().get("Items"),new ListTag(0,List.of()));
            }
            try(var save=SavedWorldStart.open(root)){
                save.registry(registry);var storage=new StockDataCommands(root);storage.bind(save);
                eq(storage.getOutcome("data get storage fixture:block count",2,false).orElseThrow().result(),2);
                eq(storage.getOutcome("data get storage fixture:block condition",2,false).orElseThrow().result(),2);
            }
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
