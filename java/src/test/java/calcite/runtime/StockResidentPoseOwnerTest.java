package calcite.runtime;

import calcite.LocatorStockWorldFixture;
import calcite.game.BlockPos;
import calcite.game.Vec3;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;

/** Actual resident pose sources share existing held block owner without
 * masquerading as a player. Native realm, rotation and anchor are tested. */
public final class StockResidentPoseOwnerTest {
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static ListTag vector(double x,double y,double z){return new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)));}
    private static CompoundTag pig(int n,String tag,double x,double y,float yaw){
        return new CompoundTag(Map.of("id",new StringTag("minecraft:pig"),"UUID",LiveItemEntities.uuidTag(new UUID(1789,n)),
                "Pos",vector(x,y,8.5),"Motion",vector(0,0,0),"Rotation",new ListTag(5,List.of(new FloatTag(yaw),new FloatTag(0))),
                "Health",new FloatTag(10),"NoAI",new ByteTag((byte)1),"NoGravity",new ByteTag((byte)1),
                "Tags",new ListTag(8,List.of(new StringTag(tag)))));
    }
    private static int state(String id){return VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:"+id));}
    private static String key(List<byte[]> packets)throws Exception{
        eq(packets.size(),1);var tag=(CompoundTag)PlayChatPresentation.decodeSystem(packets.getFirst()).content();
        if(tag.children().get("extra") instanceof ListTag list)tag=(CompoundTag)list.elements().getFirst();
        return ((StringTag)tag.children().get("translate")).value();
    }
    public static void main(String[] args)throws Exception{
        String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(config==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(config);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var temp=Files.createTempDirectory("stock-resident-pose");var root=temp.resolve("world");
        var rows=List.of(pig(1,"a",8.5,80.25,0),pig(2,"b",12.5,80.6,90));
        var expected=new LinkedHashMap<BlockPos,Integer>();
        expected.put(new BlockPos(9,80,8),state("stone"));expected.put(new BlockPos(12,80,9),state("cobblestone"));
        expected.put(new BlockPos(8,80,10),state("dirt"));expected.put(new BlockPos(4,80,4),state("sandstone"));
        expected.put(new BlockPos(11,81,8),state("mossy_cobblestone"));
        expected.put(new BlockPos(8,81,8),state("oak_planks"));expected.put(new BlockPos(9,81,8),state("oak_planks"));
        expected.put(new BlockPos(8,82,8),state("oak_planks"));expected.put(new BlockPos(9,82,8),state("oak_planks"));
        try{
            StockWorldInitializer.createFlat(root,assets,42);
            var disk=new ItemEntityAnvil(root.resolve("dimensions/minecraft/overworld/entities"));disk.initializeIfAbsent(CENTER,rows,0,()->{});
            var file=StockCommandFiles.directory(root).resolve("scoreboard.dat");
            StockCommandFiles.write(file,StockCommandFiles.root(new CompoundTag(Map.of("Objectives",new ListTag(10,List.of(
                    new CompoundTag(Map.of("Name",new StringTag("check"),"DisplayName",new StringTag("check")))))))));
            try(var save=SavedWorldStart.open(root)){
                save.registry(registry);var board=StockScoreboardCommands.open(save);
                try(var owner=LocatorStockWorldFixture.factory(assets,registry,new LiveBlockPublications(),new TickRate()).open(save)){
                    owner.bindEntityIds(new StockEntityIds(),12345L);
                    var level=owner.level(DIM);var holds=new ArrayList<AutoCloseable>();
                    try{
                        for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)holds.add(level.holdSpawn(new ChunkPos(x,z)));
                        for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)StockLocalBlockCommandOwnerTest.load(level,new ChunkPos(x,z));
                        var items=owner.liveItems(DIM).orElseThrow();items.activate(CENTER);
                        for(var at:TicketedStockWorld.publishedFullEntityCut(level))items.activate(at);
                        var live=owner.liveHooks(DIM).orElseThrow().world();
                        var source=StockLocalCommandInputTest.player(new Vec3(4.5,80,4.5),0,0);
                        var access=new PreparedCohortService.CommandAccess(){
                            public boolean give(List<UUID> p,ScalarItemStacks.Stack item,int count){throw new AssertionError();}
                            public void broadcast(List<byte[]> packets){}
                        };
                        StockExecuteCommand.Dispatcher no=(command,p,players)->{throw new AssertionError("arbitrary resident dispatcher");};
                        java.util.function.Function<String,List<byte[]>> run=command->{
                            try{return StockExecuteCommand.execute(command,2,true,source,List.of(source),owner,access,null,board,no).orElseThrow();}
                            catch(java.io.IOException e){throw new java.io.UncheckedIOException(e);}
                        };
                        String a="@e[type=pig,tag=a]",b="@e[type=pig,tag=b]";
                        eq(key(run.apply("execute at "+a+" run setblock ^1 ^ ^ stone")),"commands.setblock.success");
                        eq(key(run.apply("execute in minecraft:the_nether at "+b+" run setblock ^1 ^ ^ cobblestone")),"commands.setblock.success");
                        eq(key(run.apply("execute positioned as "+a+" rotated as "+b+" run setblock ^2 ^ ^ dirt")),"commands.setblock.success");
                        eq(key(run.apply("execute at "+a+" run execute if block ^1 ^ ^ stone")),"commands.execute.conditional.pass");
                        eq(key(run.apply("execute as "+a+" run setblock ~ ~ ~ sandstone")),"commands.setblock.success");
                        eq(key(run.apply("execute as "+b+" at @s anchored eyes run setblock ^ ^ ^1 mossy_cobblestone")),"commands.setblock.success");
                        eq(key(run.apply("execute as "+a+" at @s run fill ~ ~1 ~ ~1 ~1 ~ oak_planks")),"commands.fill.success");
                        eq(key(run.apply("execute as "+a+" at @s run clone ~ ~1 ~ ~1 ~1 ~ ~ ~2 ~ replace normal")),"commands.clone.success");
                        eq(key(run.apply("execute as "+a+" at @s store success score @s check run execute if block ~ ~2 ~ oak_planks")),"commands.execute.conditional.pass");
                        eq(board.residentSelectorFilter(new StockResidentScoreFilter(null,false,Map.of("check",new StockResidentScoreFilter.Range(1,1)))).test(new UUID(1789,1)),true);
                        for(var row:expected.entrySet())eq(live.state(row.getKey()).orElseThrow(),row.getValue());
                        eq(StockExecuteCommand.execute("execute at "+a+" run setblock ~ ~ ~ stone",1,true,source,List.of(source),owner,access,null,board,no),Optional.empty());
                        eq(StockExecuteCommand.execute("execute at "+a+" run give @s stone",2,true,source,List.of(source),owner,access,null,board,no),Optional.empty());
                        eq(StockExecuteCommand.execute("execute as "+a+" at @s run say no",2,true,source,List.of(source),owner,access,null,board,no),Optional.empty());
                        for(var row:expected.entrySet())eq(live.state(row.getKey()).orElseThrow(),row.getValue());
                    }finally{for(var h:holds)h.close();}
                }
            }
            try(var region=AnvilRegionFile.openReadOnly(root.resolve("dimensions/minecraft/overworld/region"),0,0)){
                var doc=ChunkNbtDocument.readFrom(region,CENTER).orElseThrow();
                var world=SavedChunkFeed.decodeStock(doc,new SavedChunkFeed.Dimension(-64,24,true)).world();
                for(var row:expected.entrySet()){var p=row.getKey();eq(world.block(p.x(),p.y(),p.z()),row.getValue());}
            }
            eq(disk.read(CENTER).entities(),rows);
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
