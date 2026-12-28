package calcite.runtime;

import calcite.LocatorStockWorldFixture;
import calcite.game.Vec3;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;

/** Execute as actual held stock residents without synthesizing a player.
 * Native read/data/score terminals and callback results survive cold save. */
public final class StockResidentActorOwnerTest {
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static UUID id(int n){return new UUID(1789,n);}
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static ListTag vector(double x,double y,double z){return new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)));}
    private static CompoundTag pig(int n,String name,double x,float health){
        var fields=new LinkedHashMap<String,Tag>();
        fields.put("id",new StringTag("minecraft:pig"));fields.put("UUID",LiveItemEntities.uuidTag(id(n)));
        fields.put("Pos",vector(x,80,8));fields.put("Motion",vector(0,0,0));
        fields.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        fields.put("Health",new FloatTag(health));fields.put("NoAI",new ByteTag((byte)1));fields.put("NoGravity",new ByteTag((byte)1));
        fields.put("CustomName",new StringTag(name));fields.put("Tags",new ListTag(8,List.of(new StringTag("m"))));
        return new CompoundTag(fields);
    }
    private static CompoundTag objective(String name){return new CompoundTag(Map.of("Name",new StringTag(name),"DisplayName",new StringTag(name)));}
    private static CompoundTag score(String who,String objective,int value){return new CompoundTag(Map.of("Name",new StringTag(who),"Objective",new StringTag(objective),"Score",new IntTag(value)));}
    private static CompoundTag content(byte[] packet)throws Exception{
        return (CompoundTag)PlayChatPresentation.decodeSystem(packet).content();
    }
    private static List<Tag> args(CompoundTag msg){return ((ListTag)msg.children().get("with")).elements();}
    private static Tag numeric(Tag v){return v instanceof CompoundTag c?c.children().get(""):v;}
    private static String key(CompoundTag tag){return ((StringTag)tag.children().get("translate")).value();}
    private static void checkScore(StockScoreboardCommands board,UUID id,String obj,int expected){
        eq(board.residentSelectorFilter(new StockResidentScoreFilter(null,false,Map.of(obj,new StockResidentScoreFilter.Range(expected,expected)))).test(id),true);
    }
    public static void main(String[] args)throws Exception{
        String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(config==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(config);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var temp=Files.createTempDirectory("stock-resident-actor");var root=temp.resolve("world");
        var rows=List.of(pig(1,"Alpha",8.5,6.5f),pig(2,"Beta",10.5,9));
        try{
            StockWorldInitializer.createFlat(root,assets,42);
            var disk=new ItemEntityAnvil(root.resolve("dimensions/minecraft/overworld/entities"));disk.initializeIfAbsent(CENTER,rows,0,()->{});
            var team=new CompoundTag(Map.of("Name",new StringTag("red"),"DisplayName",new StringTag("red"),"TeamColor",new StringTag("red"),
                    "MemberNamePrefix",new StringTag("R:"),"Players",new ListTag(8,List.of(new StringTag(id(1).toString())))));
            var data=new CompoundTag(Map.of("Objectives",new ListTag(10,List.of(objective("points"),objective("healths"),objective("check"))),
                    "Teams",new ListTag(10,List.of(team)),"DisplaySlots",new CompoundTag(Map.of("sidebar",new StringTag("points"))),
                    "PlayerScores",new ListTag(10,List.of(score(id(1).toString(),"points",1),score(id(2).toString(),"points",5),score("Alpha","points",99)))));
            Path file=StockCommandFiles.directory(root).resolve("scoreboard.dat");StockCommandFiles.write(file,StockCommandFiles.root(data));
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
                        var source=StockLocalCommandInputTest.player(new Vec3(8,80,8),0,0);
                        var published=new ArrayList<byte[]>();
                        var access=new PreparedCohortService.CommandAccess(){
                            public boolean give(List<UUID> p,ScalarItemStacks.Stack item,int count){throw new AssertionError();}
                            public void broadcast(List<byte[]> packets){published.addAll(packets);}
                        };
                        StockExecuteCommand.Dispatcher no=(command,p,players)->{throw new AssertionError("arbitrary resident dispatcher");};
                        java.util.function.Function<String,List<byte[]>> run=command->{
                            try{return StockExecuteCommand.execute(command,2,true,source,List.of(source),owner,access,null,board,no).orElseThrow();}
                            catch(java.io.IOException e){throw new java.io.UncheckedIOException(e);}
                        };
                        String base="execute as @e[type=pig,tag=m] ";
                        var whole=run.apply(base+"run data get entity @s");eq(whole.size(),2);
                        eq(key(content(whole.getFirst())),"commands.data.entity.query");
                        var shown=(CompoundTag)args(content(whole.getFirst())).get(0);
                        eq(shown.children().get("color"),new StringTag("red"));
                        eq(((CompoundTag)shown.children().get("hover_event")).children().get("uuid"),LiveItemEntities.uuidTag(id(1)));
                        var actors=owner.selectorLivingPicks(DIM,"minecraft:pig",List.of("m"),null,null).orElseThrow();
                        var actual=owner.residentCommandActor(actors.getFirst(),true).orElseThrow();
                        eq(actual.data().children().containsKey("id"),false);eq(actual.data().children().get("Health"),new FloatTag(6.5f));
                        eq(actual.data().children().get("Pos"),vector(8.5,80,8));
                        var get=run.apply(base+"store result score @s healths run data get entity @s Health 2");eq(get.size(),2);
                        eq(key(content(get.getFirst())),"commands.data.entity.get");eq(numeric(args(content(get.getFirst())).get(3)),new IntTag(13));
                        eq(numeric(args(content(get.getLast())).get(3)),new IntTag(18));
                        checkScore(board,id(1),"healths",13);checkScore(board,id(2),"healths",18);
                        var add=run.apply(base+"run scoreboard players add @s points 3");eq(add.size(),2);
                        eq(key(content(add.getFirst())),"commands.scoreboard.players.add.success.single");
                        var scoreName=(CompoundTag)args(content(add.getFirst())).get(2);
                        eq(((CompoundTag)scoreName.children().get("hover_event")).children().get("value"),new StringTag(id(1).toString()));
                        eq(published.size(),2);
                        for(int i=0;i<2;i++){
                            var packet=(PlayScoreboardPackets.SetScore)PlayScoreboardPackets.decode(published.get(i));
                            eq(packet.holder(),id(i+1).toString());eq(packet.score(),i==0?4:8);
                        }
                        published.clear();
                        var score=run.apply(base+"run scoreboard players get @s points");eq(score.size(),2);
                        eq(numeric(args(content(score.getFirst())).get(1)),new IntTag(4));eq(numeric(args(content(score.getLast())).get(1)),new IntTag(8));
                        var check=run.apply(base+"store success score @s check run execute if score @s points matches 5..");
                        eq(check.size(),2);eq(key(content(check.getLast())),"commands.execute.conditional.pass");
                        checkScore(board,id(1),"check",0);checkScore(board,id(2),"check",1);
                        checkScore(board,id(1),"points",4);checkScore(board,id(2),"points",8);
                        eq(StockExecuteCommand.execute(base+"run data get entity @s",1,true,source,List.of(source),owner,access,null,board,no),Optional.empty());
                        eq(StockExecuteCommand.execute(base+"run data merge entity @s {Health:0f}",2,true,source,List.of(source),owner,access,null,board,no),Optional.empty());
                        eq(StockExecuteCommand.execute(base+"run say no",2,true,source,List.of(source),owner,access,null,board,no),Optional.empty());
                    }finally{for(var h:holds)h.close();}
                }
            }
            try(var save=SavedWorldStart.open(root)){
                var board=StockScoreboardCommands.open(save);
                checkScore(board,id(1),"healths",13);checkScore(board,id(2),"healths",18);
                checkScore(board,id(1),"points",4);checkScore(board,id(2),"points",8);
                checkScore(board,id(1),"check",0);checkScore(board,id(2),"check",1);
                var scores=board.getFixedOutcome("scoreboard players get #missing points",2,false).orElseThrow();eq(scores.success(),false);
            }
            eq(disk.read(CENTER).entities(),rows);
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
