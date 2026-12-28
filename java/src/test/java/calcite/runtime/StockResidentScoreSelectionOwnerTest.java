package calcite.runtime;

import calcite.LocatorStockWorldFixture;
import calcite.game.Vec3;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Native entity_selects tests of the real UUID scoreboard holder, never a
 * resident execution target. Real Anvil + persisted scoreboard, cold re-open. */
public final class StockResidentScoreSelectionOwnerTest {
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static UUID id(int n){return new UUID(1789,n);}
    private static ListTag vector(double x,double y,double z){return new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)));}
    private static CompoundTag row(String type,int id,double x,float health){
        var f=new LinkedHashMap<String,Tag>();
        f.put("id",new StringTag("minecraft:"+type));f.put("UUID",LiveItemEntities.uuidTag(id(id)));
        f.put("Pos",vector(x,80,8));f.put("Motion",vector(0,0,0));
        f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        f.put("Tags",new ListTag(8,List.of(new StringTag("every"))));
        if(type.equals("pig")){f.put("Health",new FloatTag(health));f.put("NoAI",new ByteTag((byte)1));f.put("NoGravity",new ByteTag((byte)1));}
        else if(type.equals("small_fireball"))f.put("acceleration_power",new DoubleTag(.1));
        else if(type.equals("snowball"))f.put("Item",new CompoundTag(Map.of("id",new StringTag("minecraft:snowball"),"count",new IntTag(1))));
        return new CompoundTag(f);
    }
    private static CompoundTag team(String name,int... ids){
        return new CompoundTag(Map.of("Name",new StringTag(name),"DisplayName",new StringTag(name),
                "Players",new ListTag(8,Arrays.stream(ids).mapToObj(i->(Tag)new StringTag(id(i).toString())).toList())));
    }
    private static CompoundTag objective(String name){return new CompoundTag(Map.of("Name",new StringTag(name),"DisplayName",new StringTag(name)));}
    private static CompoundTag score(int who,String objective,int value){return new CompoundTag(Map.of("Name",new StringTag(id(who).toString()),
            "Objective",new StringTag(objective),"Score",new IntTag(value)));}
    private static int count(List<byte[]> packets)throws Exception{
        eq(packets.size(),1);var tag=(CompoundTag)PlayChatPresentation.decodeSystem(packets.getFirst()).content();
        if(tag.children().get("extra") instanceof ListTag list){
            tag=(CompoundTag)list.elements().getFirst();eq(tag.children().get("translate"),new StringTag("commands.execute.conditional.fail"));return 0;
        }
        eq(tag.children().get("translate"),new StringTag("commands.execute.conditional.pass_count"));
        var arg=((ListTag)tag.children().get("with")).elements().getFirst();
        if(arg instanceof IntTag n)return n.value();throw new AssertionError(arg);
    }
    public static void main(String[] args)throws Exception{
        String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(config==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(config);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var temp=Files.createTempDirectory("stock-resident-score");var root=temp.resolve("world");
        var rows=List.of(row("pig",1,8.5,10),row("pig",2,10.5,10),row("pig",3,12.5,10),
                row("pig",4,13.5,0),row("small_fireball",5,8.5,0),row("small_fireball",6,10.5,0),row("snowball",7,9.5,0));
        try{
            StockWorldInitializer.createFlat(root,assets,42);
            var disk=new ItemEntityAnvil(root.resolve("dimensions/minecraft/overworld/entities"));
            disk.initializeIfAbsent(CENTER,rows,0,()->{});
            var boardData=new CompoundTag(Map.of(
                    "Objectives",new ListTag(10,List.of(objective("kills"),objective("rank"))),
                    "Teams",new ListTag(10,List.of(team("red",1,4,5),team("blue",2,7))),
                    "PlayerScores",new ListTag(10,List.of(score(1,"kills",3),score(1,"rank",2),score(2,"kills",5),score(2,"rank",2),
                            score(4,"kills",3),score(4,"rank",2),score(5,"kills",3),score(5,"rank",2),score(7,"kills",5),score(7,"rank",2)))));
            var file=StockCommandFiles.directory(root).resolve("scoreboard.dat");
            StockCommandFiles.write(file,StockCommandFiles.root(boardData));byte[] before=Files.readAllBytes(file);
            for(int cold=0;cold<2;cold++)try(var save=SavedWorldStart.open(root)){
                save.registry(registry);var board=StockScoreboardCommands.open(save);
                try(var owner=LocatorStockWorldFixture.factory(assets,registry,new LiveBlockPublications(),new TickRate()).open(save)){
                    owner.bindEntityIds(new AtomicInteger()::incrementAndGet);
                    var level=owner.level(DIM);var holds=new ArrayList<AutoCloseable>();
                    try{
                        for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)holds.add(level.holdSpawn(new ChunkPos(x,z)));
                        for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)StockLocalBlockCommandOwnerTest.load(level,new ChunkPos(x,z));
                        var items=owner.liveItems(DIM).orElseThrow();
                        for(var at:TicketedStockWorld.publishedFullEntityCut(level))items.activate(at);
                        var source=StockLocalCommandInputTest.player(new Vec3(8.25,80,8.75),0,0);
                        StockExecuteCommand.Dispatcher no=(command,player,players)->{throw new AssertionError("new execution target");};
                        var cases=Map.ofEntries(Map.entry("pig,team=red",1),Map.entry("pig,team=blue",1),Map.entry("pig,team=!red",2),
                                Map.entry("pig,team=",1),Map.entry("pig,team=!",2),Map.entry("pig,scores={kills=3,rank=2}",1),
                                Map.entry("pig,scores={kills=..5,rank=2..}",2),Map.entry("pig,scores={kills=0}",0),
                                Map.entry("pig,scores={missing=..100}",0),Map.entry("pig,team=red,scores={kills=5}",0),
                                Map.entry("pig,team=blue,scores={kills=5},distance=..4",1),
                                Map.entry("pig,scores={kills=1..},sort=nearest,limit=1",1),
                                Map.entry("small_fireball,team=red,scores={kills=3}",1),
                                Map.entry("#impact_projectiles,scores={kills=3..},team=!",2),
                                Map.entry("#impact_projectiles,scores={kills=3..},team=",0),
                                Map.entry("#impact_projectiles,team=red",1));
                        for(var row:cases.entrySet()){
                            String command="execute if entity @e[type="+row.getKey()+"]";
                            var result=StockExecuteCommand.execute(command,2,true,source,List.of(source),owner,null,null,board,no);
                            if(result.isEmpty())throw new AssertionError(command);
                            eq(count(result.orElseThrow()),row.getValue());
                        }
                        eq(StockExecuteCommand.execute("execute if entity @e[type=pig,team=red]",1,true,source,List.of(source),owner,null,null,board,no),Optional.empty());
                        eq(StockExecuteCommand.execute("execute as @e[type=pig,team=red] run say no",2,true,source,List.of(source),owner,null,null,board,no),Optional.empty());
                        eq(StockExecuteCommand.execute("execute if entity @e[type=pig,team=red]",2,true,source,List.of(source),owner,no),Optional.empty());
                    }finally{for(var h:holds)h.close();}
                }
            }
            eq(disk.read(CENTER).entities(),rows);if(!Arrays.equals(before,Files.readAllBytes(file)))throw new AssertionError("selector dirtied scoreboard");
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
