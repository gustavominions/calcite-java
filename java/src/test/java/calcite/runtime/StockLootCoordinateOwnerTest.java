package calcite.runtime;

import calcite.LocatorStockWorldFixture;
import calcite.command.StockCoordinateSuggestions;
import calcite.game.BlockPos;
import calcite.game.Vec3;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.PlayChatPresentation;
import calcite.wire.PlayCommandSuggestions;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Apply the actual command suggestion span to a held native stock loot-mine owner. */
public final class StockLootCoordinateOwnerTest {
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final BlockPos DIRECT=new BlockPos(8,64,8),NESTED=new BlockPos(9,64,9),LOCAL=new BlockPos(8,66,8),
            WRONG=new BlockPos(9,64,8);
    private static final Map<BlockPos,Integer> BLOCKS=Map.of(DIRECT,state("stone"),NESTED,state("dirt"),LOCAL,state("granite"),WRONG,state("andesite"));
    private static int state(String name){return R.blockStates().decode(new StringTag("minecraft:"+name));}
    private static Stack stack(String name){return new Stack(StockItemData.id("minecraft:"+name),1,List.of());}
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static void check(boolean b,String why){if(!b)throw new AssertionError(why);}
    private static String completed(String partial,String expected,String tool){
        var reply=StockCoordinateSuggestions.suggestions(new PlayCommandSuggestions.Request(92,partial),2).orElseThrow();
        eq(reply.suggestions(),List.of(expected));eq(reply.start()+reply.length(),partial.length());
        check(StockCoordinateSuggestions.suggestions(new PlayCommandSuggestions.Request(92,partial),1).isEmpty(),"suggestion eligibility");
        return partial.substring(1,reply.start())+reply.suggestions().getFirst()+" "+tool;
    }
    private static String feedback(List<byte[]> packets)throws Exception{
        eq(packets.size(),1);var tag=(CompoundTag)PlayChatPresentation.decodeSystem(packets.getFirst()).content();
        if(tag.children().get("extra") instanceof ListTag l)tag=(CompoundTag)l.elements().getFirst();
        return ((StringTag)tag.children().get("translate")).value();
    }
    private static final class InventoryAccess implements PreparedCohortService.CommandAccess {
        final UUID player;final StockPlayInventoryOwner inventory=new StockPlayInventoryOwner(null,0,()->true);
        final List<Stack> inserted=new ArrayList<>();final List<byte[]> packets=new ArrayList<>();
        InventoryAccess(UUID player)throws IOException{this.player=player;inventory.ingress().attach();inventory.broadcastCommandInventory(ignored->{});}
        @Override public boolean give(List<UUID> players,Stack item,int count){throw new AssertionError("not a give handler");}
        @Override public int insertLoot(List<UUID> players,Stack item)throws IOException{
            eq(players,List.of(player));var plan=inventory.prepareGive(item,item.count());check(plan.overflow().isEmpty(),"fixture inventory space");
            plan.commit();inventory.broadcastCommandInventory(packets::add);inserted.add(item);return 1;
        }
    }
    public static void main(String[] args)throws Exception{
        String configured=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(configured==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        Path assets=Path.of(configured);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var temp=Files.createTempDirectory("stock-loot-coordinate-owner");Path root=temp.resolve("world");
        try{
            StockWorldInitializer.createFlat(root,assets,42);
            var source=StockLocalCommandInputTest.player(new Vec3(8.5,65,8.5),0,0);
            var access=new InventoryAccess(source.id());
            try(var save=SavedWorldStart.open(root)){
                save.registry(registry);
                try(var owner=LocatorStockWorldFixture.factory(assets,registry,new LiveBlockPublications(),new TickRate()).open(save)){
                    owner.bindEntityIds(new AtomicInteger(1000)::incrementAndGet);
                    owner.bindFunctionRunner(ignored->{});
                    var level=owner.level(DIM);var holds=new ArrayList<AutoCloseable>();
                    try{
                        for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)holds.add(level.holdSpawn(new ChunkPos(x,z)));
                        for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)StockLocalBlockCommandOwnerTest.load(level,new ChunkPos(x,z));
                        var world=owner.liveHooks(DIM).orElseThrow().world();
                        for(var e:BLOCKS.entrySet())if(world.state(e.getKey()).orElseThrow()!=e.getValue())world.replace(e.getKey(),e.getValue()).orElseThrow();
                        var direct=completed("/loot give @s mine 8 64","8 64 ~","minecraft:diamond_pickaxe");
                        check(StockLootRecipeCommands.execute(direct,1,true,source,List.of(source),owner,access).isEmpty(),"denied direct");
                        eq(access.inserted,List.of());
                        eq(feedback(StockLootRecipeCommands.execute(direct,2,true,source,List.of(source),owner,access).orElseThrow()),"commands.drop.success.single_with_table");
                        eq(access.inserted,List.of(stack("cobblestone")));
                        var nested=completed("/execute positioned 9 65 9 run loot give @s mine 9 64","9 64 ~","minecraft:diamond_shovel");
                        // Existing execute dispatcher passes the transformed
                        // source, current roster and unchanged permission.
                        StockExecuteCommand.Dispatcher dispatch=(command,who,players)->StockLootRecipeCommands.execute(command,2,true,who,players,owner,access);
                        check(StockExecuteCommand.execute(nested,1,true,source,List.of(source),owner,dispatch).isEmpty(),"denied nested");
                        eq(access.inserted,List.of(stack("cobblestone")));
                        eq(feedback(StockExecuteCommand.execute(nested,2,true,source,List.of(source),owner,dispatch).orElseThrow()),"commands.drop.success.single_with_table");
                        eq(access.inserted,List.of(stack("cobblestone"),stack("dirt")));
                        var local=completed("/execute anchored eyes run loot give @s mine ^ ^","^ ^ ^","minecraft:diamond_pickaxe");
                        eq(feedback(StockExecuteCommand.execute(local,2,true,source,List.of(source),owner,dispatch).orElseThrow()),"commands.drop.success.single_with_table");
                        eq(access.inserted,List.of(stack("cobblestone"),stack("dirt"),stack("granite")));
                        check(access.packets.size()>=3,"actual owner inventory packets");
                        for(var e:BLOCKS.entrySet())eq(world.state(e.getKey()).orElseThrow(),e.getValue());
                    }finally{for(var hold:holds)hold.close();}
                }
            }
            // Native loot mine reads, rather than breaks, the selected saved
            // block. Both actual positions and the control remain physical.
            Path region=root.resolve("dimensions/minecraft/overworld/region");
            try(var file=AnvilRegionFile.openReadOnly(region,CENTER.regionX(),CENTER.regionZ())){
                var doc=ChunkNbtDocument.readFrom(file,CENTER).orElseThrow();
                var view=SavedChunkFeed.decodeStock(doc,new SavedChunkFeed.Dimension(-64,24,true)).world();
                for(var e:BLOCKS.entrySet()){var at=e.getKey();eq(view.block(at.x(),at.y(),at.z()),e.getValue());}
            }
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
        System.out.println("stock loot-mine coordinate owner: 3 actual packet spans→direct/positioned/local anchored native loot reads, 2 permission refusals, 3 inventory insertions and unchanged physical Anvil blocks");
    }
}
