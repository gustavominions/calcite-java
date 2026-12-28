package calcite.runtime;

import calcite.LocatorStockWorldFixture;
import calcite.command.*;
import calcite.game.BlockPos;
import calcite.game.Vec3;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Native positioned over on actual held FULL chunks. No new ticket/load is requested by the command. */
public final class StockHeightmapCommandOwnerTest {
    private static final String DIM="minecraft:overworld";
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static int id(String name){return REG.blockStates().decode(new StringTag("minecraft:"+name));}
    private static void eq(Object actual,Object expected){if(!Objects.equals(actual,expected))throw new AssertionError(actual+" != "+expected);}
    private static String key(List<byte[]> packets)throws Exception{
        eq(packets.size(),1);
        var tag=(CompoundTag)PlayChatPresentation.decodeSystem(packets.getFirst()).content();
        if(tag.children().get("extra") instanceof ListTag list)tag=(CompoundTag)list.elements().getFirst();
        return ((StringTag)tag.children().get("translate")).value();
    }
    public static void main(String[] args)throws Exception{
        String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(config==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(config);var reg=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var temp=Files.createTempDirectory("stock-heightmap-command");Path root=temp.resolve("world");
        BlockPos write=new BlockPos(8,67,8);
        try{
            StockWorldInitializer.createFlat(root,assets,42);
            try(var save=SavedWorldStart.open(root)){
                save.registry(reg);
                try(var owner=LocatorStockWorldFixture.factory(assets,reg,new LiveBlockPublications(),new TickRate()).open(save)){
                    owner.bindEntityIds(new AtomicInteger()::incrementAndGet);
                    var level=owner.level(DIM);var holds=new ArrayList<AutoCloseable>();
                    try{
                        for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)holds.add(level.holdSpawn(new ChunkPos(x,z)));
                        for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)StockLocalBlockCommandOwnerTest.load(level,new ChunkPos(x,z));
                        var live=owner.liveHooks(DIM).orElseThrow().world();
                        for(var row:Map.of(new BlockPos(8,64,8),"stone",new BlockPos(8,66,8),"water",
                                new BlockPos(9,64,8),"stone",new BlockPos(9,68,8),"oak_leaves",
                                new BlockPos(10,64,8),"stone",new BlockPos(10,70,8),"short_grass").entrySet())
                            if(live.state(row.getKey()).orElseThrow()!=id(row.getValue()))live.replace(row.getKey(),id(row.getValue())).orElseThrow();
                        String partial="/execute positioned over ";
                        var suggestion=StockScalarSuggestions.suggestions(new PlayCommandSuggestions.Request(42,partial),2).orElseThrow();
                        eq(suggestion.start(),25);eq(suggestion.suggestions(),List.of("motion_blocking","motion_blocking_no_leaves","ocean_floor","world_surface"));
                        eq(StockScalarSuggestions.suggestions(new PlayCommandSuggestions.Request(42,partial),1),Optional.empty());
                        var seen=new ArrayList<PreparedCohortService.Player>();
                        StockExecuteCommand.Dispatcher probe=(command,who,players)->{seen.add(who);return Optional.of(List.of());};
                        String[] names={"world_surface","ocean_floor","motion_blocking","motion_blocking_no_leaves"};
                        int[][] heights={{67,65,67,67},{69,69,69,65},{71,65,65,65}};
                        for(int c=0;c<3;c++){
                            var source=StockLocalCommandInputTest.player(new Vec3(8+c+.25,23.0,8.75),30,15);
                            for(int n=0;n<names.length;n++){
                                String command="execute positioned over "+names[n]+" run probe";
                                eq(StockExecuteCommand.execute(command,1,true,source,List.of(source),owner,probe),Optional.empty());
                                eq(StockExecuteCommand.execute(command,2,true,source,List.of(source),owner,probe).orElseThrow(),List.of());
                                var got=seen.removeFirst();
                                eq(got.motion().position(),new Vec3(8+c+.25,heights[c][n],8.75));
                                eq(got.motion().facing(),source.motion().facing());
                            }
                        }
                        var source=StockLocalCommandInputTest.player(new Vec3(8.25,23,8.75),30,15);
                        eq(StockExecuteCommand.execute("execute anchored eyes positioned over world_surface run probe",2,true,source,List.of(source),owner,probe).orElseThrow(),List.of());
                        if(seen.removeFirst().commandLocalAnchorLift()<=0)throw new AssertionError("native Over preserves anchor");
                        var far=StockLocalCommandInputTest.player(new Vec3(100000,23,100000),0,0);
                        eq(key(StockExecuteCommand.execute("execute positioned over world_surface run probe",2,true,far,List.of(far),owner,probe).orElseThrow()),"argument.pos.unloaded");
                        eq(seen,List.of());eq(level.editable(new ChunkPos(6250,6250)),Optional.empty());
                        String completed=partial.substring(1)+suggestion.suggestions().getLast()+" run setblock ~ ~ ~ cobblestone";
                        eq(key(StockExecuteCommand.execute(completed,2,true,source,List.of(source),owner,
                                (command,who,players)->StockWorldCommands.execute(command,2,true,who,owner)).orElseThrow()),"commands.setblock.success");
                        eq(live.state(write).orElseThrow(),id("cobblestone"));
                    }finally{for(var h:holds)h.close();}
                }
            }
            var chunk=new ChunkPos(0,0);
            try(var region=AnvilRegionFile.openReadOnly(root.resolve("dimensions/minecraft/overworld/region"),0,0)){
                var doc=ChunkNbtDocument.readFrom(region,chunk).orElseThrow();
                var world=SavedChunkFeed.decodeStock(doc,new SavedChunkFeed.Dimension(-64,24,true)).world();
                eq(world.block(write.x(),write.y(),write.z()),id("cobblestone"));
            }
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
        System.out.println("native positioned over: 12 actual FULL heightmap reads across water/leaves/plants, preserved facing and anchor, unloaded refusal, completed nested block edit and cold Anvil reopen");
    }
}
