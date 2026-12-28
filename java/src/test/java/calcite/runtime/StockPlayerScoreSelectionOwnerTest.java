package calcite.runtime;
import calcite.command.StockPlayerSelectors;
import calcite.game.Vec3;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;

/** Read-only native player scoreboard tests against the real persisted board
 * and admitted cohort order. Different UUID-holder scores must not match. */
public final class StockPlayerScoreSelectionOwnerTest{
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static PreparedCohortService.Player who(String name,int n,int x,String dim,long join,long entered,float health){
        var p=StockLocalCommandInputTest.player(new Vec3(x,80,8),0,0);
        return new PreparedCohortService.Player(new UUID(1789,n),name,n,dim,p.motion(),0,20,5,0,health,null,0,join,entered);
    }
    private static CompoundTag team(String name,String... players){return new CompoundTag(Map.of("Name",new StringTag(name),"DisplayName",new StringTag(name),
            "Players",new ListTag(8,Arrays.stream(players).map(n->(Tag)new StringTag(n)).toList())));}
    private static CompoundTag objective(String name){return new CompoundTag(Map.of("Name",new StringTag(name),"DisplayName",new StringTag(name)));}
    private static CompoundTag score(String who,String objective,int n){return new CompoundTag(Map.of("Name",new StringTag(who),
            "Objective",new StringTag(objective),"Score",new IntTag(n)));}
    private static int count(List<byte[]> packets)throws Exception{
        eq(packets.size(),1);var tag=(CompoundTag)PlayChatPresentation.decodeSystem(packets.getFirst()).content();
        if(tag.children().get("extra") instanceof ListTag list){
            tag=(CompoundTag)list.elements().getFirst();eq(tag.children().get("translate"),new StringTag("commands.execute.conditional.fail"));return 0;
        }
        eq(tag.children().get("translate"),new StringTag("commands.execute.conditional.pass_count"));
        return ((IntTag)((ListTag)tag.children().get("with")).elements().getFirst()).value();
    }
    public static void main(String[] args)throws Exception{
        String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(config==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(config);var rootParent=Files.createTempDirectory("stock-player-score");var root=rootParent.resolve("world");
        String dim="minecraft:overworld",other="minecraft:the_nether";
        var A=who("A",1,8,dim,1,2,20);var B=who("B",2,10,dim,2,3,20);
        var C=who("C",3,10,dim,3,1,20);var D=who("D",4,8,other,4,4,20);var E=who("E",5,8,dim,5,5,0);
        var roster=List.of(E,B,A,C,D);
        try{
            StockWorldInitializer.createFlat(root,assets,42);
            var data=new CompoundTag(Map.of("Objectives",new ListTag(10,List.of(objective("kills"),objective("rank"))),
                    "Teams",new ListTag(10,List.of(team("red","B","C","D","E"),team("blue","A"))),
                    "PlayerScores",new ListTag(10,List.of(score("A","kills",1),score("B","kills",3),score("C","kills",3),
                            score("D","kills",3),score("E","kills",3),score("B","rank",2),score("C","rank",2),score("E","rank",2),
                            score(A.id().toString(),"kills",999)))));
            Path file=StockCommandFiles.directory(root).resolve("scoreboard.dat");StockCommandFiles.write(file,StockCommandFiles.root(data));
            byte[] before=Files.readAllBytes(file);
            try(var save=SavedWorldStart.open(root)){
                var board=StockScoreboardCommands.open(save);
                StockExecuteCommand.Dispatcher no=(command,source,players)->{throw new AssertionError("new execution target");};
                var cases=Map.ofEntries(Map.entry("@a",5),Map.entry("@e[type=player]",4),Map.entry("@a[team=red]",4),
                        Map.entry("@e[type=player,team=red]",3),Map.entry("@e[type=player,team=red,distance=..4]",2),
                        Map.entry("@a[team=red,scores={kills=3,rank=2}]",3),Map.entry("@e[type=player,team=red,scores={kills=3,rank=2}]",2),
                        Map.entry("@a[scores={kills=999}]",0),Map.entry("@a[scores={missing=0}]",0),Map.entry("@a[team=blue,limit=1]",1),
                        Map.entry("@s[team=blue,scores={kills=1}]",1),Map.entry("@a[team=red,sort=nearest,limit=2]",2));
                for(var row:cases.entrySet()){
                    var result=StockExecuteCommand.execute("execute if entity "+row.getKey(),2,true,A,roster,null,null,null,board,no);
                    if(result.isEmpty())throw new AssertionError(row.getKey());
                    eq(count(result.orElseThrow()),row.getValue());
                }
                var filter=board.playerSelectorFilter(new StockResidentScoreFilter("red",false,Map.of("kills",new StockResidentScoreFilter.Range(3,3))));
                var cut=new StockPlayerSelectors.Cut(roster);
                eq(cut.selectWhere("@e[type=player,sort=nearest,distance=..4,limit=2]",A,A,filter),List.of(C,B));
                eq(cut.selectWhere("@a[sort=arbitrary,limit=2]",A,A,filter),List.of(B,C));
                eq(StockExecuteCommand.execute("execute if entity @a[team=red]",1,true,A,roster,null,null,null,board,no),Optional.empty());
                eq(StockExecuteCommand.execute("execute as @a[team=red] run say no",2,true,A,roster,null,null,null,board,no).isEmpty(),false);
                // Existing unsupported target returns a refusal packet, never dispatches.
                eq(StockExecuteCommand.execute("execute if entity @a[team=red]",2,true,A,roster,null,no),Optional.empty());
            }
            if(!Arrays.equals(before,Files.readAllBytes(file)))throw new AssertionError("selector dirtied scoreboard");
        }finally{try(var paths=Files.walk(rootParent)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
