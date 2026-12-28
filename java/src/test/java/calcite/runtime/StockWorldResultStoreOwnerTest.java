package calcite.runtime;

import calcite.LocatorStockWorldFixture;
import calcite.game.BlockPos;
import calcite.game.Vec3;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;

/** Native result/success callbacks consume the same actual held-world owner
 * even with feedback disabled, not a parsed translation or a fake player. */
public final class StockWorldResultStoreOwnerTest {
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static ListTag vector(double x,double y,double z){return new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)));}
    private static UUID id(int n){return new UUID(1789,n);}
    private static CompoundTag pig(int n,double x){
        return new CompoundTag(Map.of("id",new StringTag("minecraft:pig"),"UUID",LiveItemEntities.uuidTag(id(n)),
                "Pos",vector(x,80,8.5),"Motion",vector(0,0,0),"Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))),
                "Health",new FloatTag(10),"NoAI",new ByteTag((byte)1),"NoGravity",new ByteTag((byte)1),
                "Tags",new ListTag(8,List.of(new StringTag("m")))));
    }
    private static CompoundTag objective(String name){return new CompoundTag(Map.of("Name",new StringTag(name),"DisplayName",new StringTag(name)));}
    private static CompoundTag score(UUID who,String objective,int value){return new CompoundTag(Map.of("Name",new StringTag(who.toString()),"Objective",new StringTag(objective),"Score",new IntTag(value)));}
    private static int state(String id){return VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:"+id));}
    private static void check(StockScoreboardCommands board,String objective,int value){
        var filter=board.residentSelectorFilter(new StockResidentScoreFilter(null,false,Map.of(objective,new StockResidentScoreFilter.Range(value,value))));
        eq(filter.test(id(1)),true);eq(filter.test(id(2)),true);
    }
    public static void main(String[] args)throws Exception{
        String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(config==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(config);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var temp=Files.createTempDirectory("stock-world-result-store");var root=temp.resolve("world");
        var rows=List.of(pig(1,8.5),pig(2,12.5));
        try{
            StockWorldInitializer.createFlat(root,assets,42);
            var disk=new ItemEntityAnvil(root.resolve("dimensions/minecraft/overworld/entities"));disk.initializeIfAbsent(CENTER,rows,0,()->{});
            var names=List.of("setres","fillres","cloneres","setfail","fillfail","cloneguard","tickguard","unloaded","chain","bind","filtered","blocked","self");
            var boardData=new CompoundTag(Map.of("Objectives",new ListTag(10,names.stream().map(n->(Tag)objective(n)).toList()),
                    "DisplaySlots",new CompoundTag(Map.of("sidebar",new StringTag("fillres"))),
                    "PlayerScores",new ListTag(10,List.of(score(id(1),"cloneguard",7),score(id(2),"cloneguard",7),score(id(1),"tickguard",7),score(id(2),"tickguard",7)))));
            var file=StockCommandFiles.directory(root).resolve("scoreboard.dat");StockCommandFiles.write(file,StockCommandFiles.root(boardData));
            try(var save=SavedWorldStart.open(root)){
                save.registry(registry);var board=StockScoreboardCommands.open(save);
                var storage=new StockDataCommands(root);storage.bind(save);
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
                        var published=new ArrayList<byte[]>();
                        var access=new PreparedCohortService.CommandAccess(){
                            public boolean give(List<UUID> p,ScalarItemStacks.Stack item,int count){throw new AssertionError();}
                            public void broadcast(List<byte[]> packets){published.addAll(packets);}
                        };
                        StockExecuteCommand.Dispatcher no=(command,p,players)->{throw new AssertionError("arbitrary world dispatcher");};
                        java.util.function.Function<String,List<byte[]>> run=command->{
                            try{return StockExecuteCommand.execute(command,2,false,source,List.of(source),owner,access,storage,board,no).orElseThrow();}
                            catch(java.io.IOException e){throw new java.io.UncheckedIOException(e);}
                        };
                        String base="execute as @e[type=pig,tag=m] at @s store ";
                        eq(run.apply(base+"result score @s setres run setblock ~ ~1 ~ stone"),List.of());
                        check(board,"setres",1);
                        eq(run.apply(base+"result score @s fillres run fill ~ ~2 ~ ~1 ~2 ~ cobblestone"),List.of());
                        check(board,"fillres",2);
                        eq(published.size(),2);
                        for(int i=0;i<2;i++){
                            var p=(PlayScoreboardPackets.SetScore)PlayScoreboardPackets.decode(published.get(i));
                            eq(p.holder(),id(i+1).toString());eq(p.score(),2);
                        }
                        published.clear();
                        eq(run.apply(base+"result score @s cloneres run clone ~ ~2 ~ ~1 ~2 ~ ~ ~3 ~ replace normal"),List.of());
                        check(board,"cloneres",2);
                        // Existing valid native failures store zero even though
                        // feedback is disabled; unsupported same-state clone does not invent a result.
                        run.apply(base+"result score @s setfail run setblock ~ ~1 ~ stone");check(board,"setfail",0);
                        run.apply(base+"success score @s fillfail run fill ~ ~2 ~ ~1 ~2 ~ cobblestone");check(board,"fillfail",0);
                        run.apply(base+"result score @s cloneguard run clone ~ ~2 ~ ~1 ~2 ~ ~ ~3 ~ replace normal");check(board,"cloneguard",7);
                        run.apply(base+"success score @s unloaded run setblock 10000 80 10000 stone");check(board,"unloaded",0);
                        for(int x:List.of(8,12)){
                            eq(live.state(new BlockPos(x,81,8)).orElseThrow(),state("stone"));
                            eq(live.state(new BlockPos(x,82,8)).orElseThrow(),state("cobblestone"));
                            eq(live.state(new BlockPos(x+1,83,8)).orElseThrow(),state("cobblestone"));
                        }
                        eq(run.apply("execute store result storage fixture:counts result int 1 run fill ~ ~ ~ ~1 ~ ~ sandstone"),List.of());
                        eq(storage.getOutcome("data get storage fixture:counts result",2,false).orElseThrow().result(),2);
                        run.apply("execute store success storage fixture:counts success int 1 run fill ~ ~ ~ ~1 ~ ~ sandstone");
                        eq(storage.getOutcome("data get storage fixture:counts success",2,false).orElseThrow().result(),0);
                        String each="execute positioned 4 80 4 as @e[type=pig,tag=m] at @s anchored eyes positioned ~ ~ ~ rotated ~90 ~ ";
                        eq(run.apply(each+"if block ~ ~1 ~ stone if entity @s store result score @s chain store success storage fixture:counts chain int 1 run execute positioned ~ ~5 ~ run fill ~ ~ ~ ~1 ~ ~ dirt"),List.of());
                        check(board,"chain",2);
                        eq(storage.getOutcome("data get storage fixture:counts chain",2,false).orElseThrow().result(),1);
                        for(int x:List.of(8,12))for(int dx:new int[]{0,1})
                            eq(live.state(new BlockPos(x+dx,85,8)).orElseThrow(),state("dirt"));
                        // Callback binds the actor at its store step, not at
                        // the terminal or a newly manufactured player source.
                        eq(run.apply("execute as @e[type=pig,tag=m,sort=nearest,limit=1] store result score @s bind run execute as @e[type=pig,tag=m,sort=furthest,limit=1] store result score @s chain run scoreboard players add @s chain 3"),List.of());
                        var fiveBind=board.residentSelectorFilter(new StockResidentScoreFilter(null,false,Map.of("bind",new StockResidentScoreFilter.Range(5,5))));
                        eq(fiveBind.test(id(1)),true);eq(fiveBind.test(id(2)),false);
                        var fiveChain=board.residentSelectorFilter(new StockResidentScoreFilter(null,false,Map.of("chain",new StockResidentScoreFilter.Range(5,5))));
                        eq(fiveChain.test(id(1)),false);eq(fiveChain.test(id(2)),true);
                        eq(run.apply("execute as @e[type=pig,tag=m] if score @s chain matches 5.. store result score @s filtered store result storage fixture:counts health int 1 run data get entity @s Health 2"),List.of());
                        var health=board.residentSelectorFilter(new StockResidentScoreFilter(null,false,Map.of("filtered",new StockResidentScoreFilter.Range(20,20))));
                        eq(health.test(id(1)),false);eq(health.test(id(2)),true);
                        eq(storage.getOutcome("data get storage fixture:counts health",2,false).orElseThrow().result(),20);
                        eq(run.apply(each+"store result score @s blocked if block ~ ~1 ~ air run setblock ~ ~5 ~ dirt"),List.of());
                        var blocked=board.residentSelectorFilter(new StockResidentScoreFilter(null,false,Map.of("blocked",new StockResidentScoreFilter.Range(0,0))));
                        eq(blocked.test(id(1)),false);eq(blocked.test(id(2)),false);
                        eq(run.apply("execute as @e[type=pig,tag=m] store result score @s self run execute if entity @s"),List.of());
                        check(board,"self",1);
                        eq(StockExecuteCommand.execute(each+"store result score @s blocked run say no",2,true,source,List.of(source),owner,access,storage,board,no),Optional.empty());
                        var direct=StockWorldCommands.outcomeAt("setblock 4 85 4 dirt",2,false,StockCommandPose.player(source),owner,true).orElseThrow();
                        eq(direct.success(),true);eq(direct.result(),1);eq(direct.packets(),List.of());
                        eq(StockExecuteCommand.execute(base+"result score @s setres run setblock ~ ~1 ~ stone",1,true,source,List.of(source),owner,access,storage,board,no),Optional.empty());
                    }finally{for(var h:holds)h.close();}
                }
            }
            // A saved pending source block tick must fence the exact-result
            // clone even when the ordinary FULL holder is not tick-admitted.
            var tick=new CompoundTag(Map.of("i",new StringTag("minecraft:cobblestone"),"x",new IntTag(8),"y",new IntTag(82),
                    "z",new IntTag(8),"t",new IntTag(99),"p",new IntTag(0)));
            var tickRows=new ListTag(10,List.of(tick));
            try(var region=AnvilRegionFile.open(root.resolve("dimensions/minecraft/overworld/region"),0,0,false)){
                var doc=ChunkNbtDocument.readFrom(region,CENTER).orElseThrow();
                var fields=new LinkedHashMap<String,Tag>(doc.tag().children());fields.put("block_ticks",tickRows);
                doc.withTag(new CompoundTag(fields)).writeTo(region,AnvilCompression.DEFLATE,78);
            }
            try(var save=SavedWorldStart.open(root)){
                save.registry(registry);var board=StockScoreboardCommands.open(save);check(board,"setres",1);check(board,"fillres",2);check(board,"cloneres",2);
                check(board,"setfail",0);check(board,"fillfail",0);check(board,"cloneguard",7);check(board,"unloaded",0);
                var storage=new StockDataCommands(root);storage.bind(save);
                eq(storage.getOutcome("data get storage fixture:counts result",2,false).orElseThrow().result(),2);
                eq(storage.getOutcome("data get storage fixture:counts success",2,false).orElseThrow().result(),0);
                eq(storage.getOutcome("data get storage fixture:counts chain",2,false).orElseThrow().result(),1);
                eq(storage.getOutcome("data get storage fixture:counts health",2,false).orElseThrow().result(),20);
                check(board,"self",1);
                for(var objective:Map.of("bind",5,"chain",5,"filtered",20).entrySet()){
                    var filter=board.residentSelectorFilter(new StockResidentScoreFilter(null,false,Map.of(objective.getKey(),new StockResidentScoreFilter.Range(objective.getValue(),objective.getValue()))));
                    eq(filter.test(id(1)),objective.getKey().equals("bind"));eq(filter.test(id(2)),!objective.getKey().equals("bind"));
                }
                try(var owner=LocatorStockWorldFixture.factory(assets,registry,new LiveBlockPublications(),new TickRate()).open(save)){
                    owner.bindEntityIds(new StockEntityIds(),12345L);
                    var level=owner.level(DIM);var holds=new ArrayList<AutoCloseable>();
                    try{
                        for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)holds.add(level.holdSpawn(new ChunkPos(x,z)));
                        for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)StockLocalBlockCommandOwnerTest.load(level,new ChunkPos(x,z));
                        var items=owner.liveItems(DIM).orElseThrow();items.activate(CENTER);
                        for(var at:TicketedStockWorld.publishedFullEntityCut(level))items.activate(at);
                        var live=owner.liveHooks(DIM).orElseThrow().world();
                        eq(live.cloneSourceTicksAbsent(new BlockPos(8,82,8),new BlockPos(9,82,8)),false);
                        var source=StockLocalCommandInputTest.player(new Vec3(4.5,80,4.5),0,0);
                        var access=new PreparedCohortService.CommandAccess(){
                            public boolean give(List<UUID> p,ScalarItemStacks.Stack item,int count){throw new AssertionError();}
                            public void broadcast(List<byte[]> packets){}
                        };
                        StockExecuteCommand.Dispatcher no=(command,p,players)->{throw new AssertionError("arbitrary world dispatcher");};
                        var cmd="execute as @e[type=pig,tag=m] at @s store result score @s tickguard run clone ~ ~2 ~ ~1 ~2 ~ ~ ~4 ~ replace normal";
                        StockExecuteCommand.execute(cmd,2,false,source,List.of(source),owner,access,storage,board,no).orElseThrow();
                        eq(board.residentSelectorFilter(new StockResidentScoreFilter(null,false,Map.of("tickguard",new StockResidentScoreFilter.Range(7,7)))).test(id(1)),true);
                        eq(live.state(new BlockPos(8,84,8)).orElseThrow(),state("air"));
                    }finally{for(var h:holds)h.close();}
                }
            }
            try(var region=AnvilRegionFile.openReadOnly(root.resolve("dimensions/minecraft/overworld/region"),0,0)){
                var doc=ChunkNbtDocument.readFrom(region,CENTER).orElseThrow();
                eq(doc.tag().children().get("block_ticks"),tickRows);
                var world=SavedChunkFeed.decodeStock(doc,new SavedChunkFeed.Dimension(-64,24,true)).world();
                for(int x:List.of(8,12)){
                    eq(world.block(x,81,8),state("stone"));eq(world.block(x,82,8),state("cobblestone"));eq(world.block(x+1,83,8),state("cobblestone"));
                    eq(world.block(x,85,8),state("dirt"));eq(world.block(x+1,85,8),state("dirt"));
                }
                eq(world.block(4,80,4),state("sandstone"));eq(world.block(5,80,4),state("sandstone"));eq(world.block(4,85,4),state("dirt"));
            }
            eq(disk.read(CENTER).entities(),rows);
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
