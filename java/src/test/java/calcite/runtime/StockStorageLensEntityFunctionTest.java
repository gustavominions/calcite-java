package calcite.runtime;

import calcite.LocatorStockWorldFixture;
import calcite.game.Vec3;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;

public final class StockStorageLensEntityFunctionTest {
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final String SELECT="@e[type=item,predicate=lent:five]", ONE="@e[type=item,limit=1,predicate=lent:five]";
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static ListTag vector(double x,double y,double z){return new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)));}
    private static CompoundTag item()throws Exception{
        var fields=new LinkedHashMap<String,Tag>();
        fields.put("id",new StringTag("minecraft:item"));fields.put("UUID",LiveItemEntities.uuidTag(new UUID(1788,1)));
        fields.put("Pos",vector(8.5,80,8.5));fields.put("Motion",vector(0,0,0));
        fields.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        fields.put("NoGravity",new ByteTag((byte)1));fields.put("Age",new ShortTag((short)7));fields.put("PickupDelay",new ShortTag((short)20));
        fields.put("Health",new ShortTag((short)5));fields.put("Item",StockItemData.toSavedPlay(new ScalarItemStacks.Stack(StockItemData.id("minecraft:stone"),3,List.of())));
        return new CompoundTag(fields);
    }
    private static void put(Path pack,String name,String text)throws Exception{var p=pack.resolve(name);Files.createDirectories(p.getParent());Files.writeString(p,text);}
    private static final class Runner{
        final PreparedCohortService.TicketedWorld world;final StockDataCommands storage;final StockScoreboardCommands board;
        final StockFunctionCommands functions=new StockFunctionCommands();final PreparedCohortService.Player player;
        Runner(PreparedCohortService.TicketedWorld world,SavedWorldStart save,Path root)throws Exception{
            this.world=world;storage=new StockDataCommands(root);storage.bind(save);board=StockScoreboardCommands.open(save);
            player=StockLocalCommandInputTest.player(new Vec3(8,80,8),0,0);
        }
        Optional<List<byte[]>> run(String command,int permission,boolean feedback,PreparedCohortService.Player source)throws java.io.IOException{
            var peers=source==null?List.<PreparedCohortService.Player>of():List.of(source);
            var function=functions.execute(command,permission,feedback,world.functions(),(line,level)->run(line,level,false,source),
                    (target,path)->storage.functionArguments(target,path,source,peers,world));
            if(function.isPresent())return function;
            var execute=StockExecuteCommand.execute(command,permission,feedback,source,peers,world,null,storage,board,
                    (nested,p,players)->run(nested,permission,feedback,p));
            if(execute.isPresent())return execute;
            return storage.execute(command,permission,feedback,source,peers);
        }
        void run(String command)throws Exception{if(run(command,2,true,player).isEmpty())throw new AssertionError(command);}
        CompoundTag data(String id)throws Exception{return storage.functionArguments("storage "+id,null,player,List.of(player),world).orElseThrow();}
    }
    public static void main(String[] args)throws Exception{
        String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(config==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(config);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var temp=Files.createTempDirectory("stock-storage-lens-entity");var root=temp.resolve("world");
        try{
            StockWorldInitializer.createFlat(root,assets,42);
            var disk=new ItemEntityAnvil(root.resolve("dimensions/minecraft/overworld/entities"));disk.initializeIfAbsent(CENTER,List.of(item()),0,()->{});
            var initial=disk.read(CENTER).entities();var pack=root.resolve("datapacks/lent");
            put(pack,"pack.mcmeta","{\"pack\":{\"description\":\"native lens entity\",\"min_format\":[129,0],\"max_format\":[129,0]}}");
            put(pack,"data/lent/predicate/five.json","{\"type\":\"minecraft:int_value_check\",\"value\":{\"type\":\"minecraft:storage\",\"storage\":\"lent:box\",\"path\":\"v\"},\"test\":5}");
            put(pack,"data/lent/function/test.mcfunction","data modify storage lent:box v set value 5\nexecute if data storage lent:box v run execute if entity "+SELECT+" run data modify storage lent:other saw set value 1\n");
            put(pack,"data/lent/function/given.mcfunction","data modify storage lent:box v set value 5\nfunction lent:take with entity "+ONE+" Item\n");
            put(pack,"data/lent/function/take.mcfunction","$data modify storage lent:other took set value \"$(id)\"\n");
            try(var save=SavedWorldStart.open(root)){
                save.registry(registry);eq(save.dataPacks().stockCommandEntityLensOnly(),true);
                try(var owner=LocatorStockWorldFixture.factory(assets,registry,new LiveBlockPublications(),new TickRate()).open(save)){
                    owner.bindEntityIds(new StockEntityIds(),12345L);var level=owner.level(DIM);var holds=new ArrayList<AutoCloseable>();
                    try{
                        for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)holds.add(level.holdSpawn(new ChunkPos(x,z)));
                        for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)StockLocalBlockCommandOwnerTest.load(level,new ChunkPos(x,z));
                        var items=owner.liveItems(DIM).orElseThrow();for(var at:TicketedStockWorld.publishedFullEntityCut(level))items.activate(at);
                        eq(owner.storageLensItemCut(false).orElseThrow().count(),1L);
                        eq(owner.selectorStockCount("minecraft:item",List.of()).isEmpty(),true);
                        var r=new Runner(owner,save,root);r.run("data modify storage lent:box v set value 4");
                        eq(r.storage.functionArguments("entity "+ONE,"Item",r.player,List.of(r.player),owner),Optional.empty());
                        r.run("function lent:test");eq(r.data("lent:other").children().get("saw"),new IntTag(1));
                        var count=r.run("execute if entity "+SELECT,2,true,r.player).orElseThrow();
                        eq(count.size(),1);
                        var msg=(CompoundTag)PlayChatPresentation.decodeSystem(count.getFirst()).content();
                        eq(msg.children().get("translate"),new StringTag("commands.execute.conditional.pass_count"));
                        var numbers=(ListTag)msg.children().get("with");
                        eq(calcite.command.BlockSavedText.unwrap(numbers.elements().getFirst()),new IntTag(1));
                        var inverted=r.run("execute unless entity @e[type=item,predicate=!lent:five]",2,true,null).orElseThrow();
                        eq(inverted.size(),1);
                        r.run("data modify storage lent:box v set value 4");r.run("function lent:given");
                        eq(r.data("lent:other").children().get("took"),new StringTag("minecraft:stone"));
                        r.run("data modify storage lent:box v set value 4");
                        var falseRead=r.run("execute if entity "+SELECT+" run data modify storage lent:other impossible set value 1",2,true,r.player);
                        eq(falseRead.isPresent(),true);eq(r.data("lent:other").children().containsKey("impossible"),false);
                        r.run("data modify storage lent:other took set value \"reset\"");
                        r.run("function lent:given",2,false,null);eq(r.data("lent:other").children().get("took"),new StringTag("minecraft:stone"));
                        eq(r.storage.functionArguments("entity "+ONE,"UUID",r.player,List.of(r.player),owner),Optional.empty());
                        eq(r.run("execute if entity "+SELECT,1,true,r.player),Optional.empty());
                    }finally{for(var h:holds)h.close();}
                }
            }
            eq(disk.read(CENTER).entities(),initial);
            try(var save=SavedWorldStart.open(root)){
                var data=new StockDataCommands(root);data.bind(save);
                eq(data.functionArguments("storage lent:other",null,null,List.of()).orElseThrow().children().get("took"),new StringTag("minecraft:stone"));
            }
            System.out.println("native #1788 lent:test and lent:given exact same-function committed predicate/entity macro; physical item unchanged; cold command storage");
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
