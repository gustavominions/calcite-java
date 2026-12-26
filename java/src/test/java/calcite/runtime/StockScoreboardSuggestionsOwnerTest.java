package calcite.runtime;

import calcite.command.StockCommandTree;
import calcite.game.*;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Actual scoreboard owner, native argument providers and exact advertised subtree. */
public final class StockScoreboardSuggestionsOwnerTest {
    private static final List<String> INITIAL=List.of("Foo","foo","FOO","fOo","Bar","bar","BAR","Kills","kills","KILLS","Deaths","deaths",
            "dark_blue","team_red","Red","red","RED","dummy","trigger","score");
    private static final PreparedCohortService.Player PLAYER=player();
    private static final Access ACCESS=new Access();
    private static final class Access implements PreparedCohortService.CommandAccess{
        int broadcasts;
        public boolean give(List<UUID> ids,ScalarItemStacks.Stack stack,int count){throw new AssertionError("no give");}
        public void broadcast(List<byte[]> packets){broadcasts++;}
    }
    private static PreparedCohortService.Player player(){
        var pos=new Vec3(1,64,0);var zero=new Vec3(0,0,0);
        var physics=new AuthoritativeMovement.Physics(pos,zero,false,false,false,false,null,false);
        var motion=new AuthoritativeMovement.Snapshot(physics,new AuthoritativeMovement.Angles(0,0),
                AuthoritativeMovement.Profile.SURVIVAL,pos,pos,zero,0,0,0,false,0,true,false);
        return new PreparedCohortService.Player(new UUID(0,1),"peer1",1,"minecraft:overworld",motion);
    }
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static void command(StockScoreboardCommands board,String input)throws IOException{
        check(board.execute(input,2,true,PLAYER,List.of(PLAYER),ACCESS).isPresent(),"accepted stock executor "+input);
    }
    private record Case(int stage,String command,int start,int length,List<String> choices){}
    private static List<Case> fixture()throws IOException{
        var out=new ArrayList<Case>();
        try(var r=new BufferedReader(new InputStreamReader(Objects.requireNonNull(StockScoreboardSuggestionsOwnerTest.class.getResourceAsStream("stock-scoreboard-suggestions.tsv")),StandardCharsets.UTF_8))){
            for(String line;(line=r.readLine())!=null;){
                var p=line.split("\t",-1);
                check(p.length==5,"native fixture row");
                out.add(new Case(Integer.parseInt(p[0]),p[1],Integer.parseInt(p[2]),Integer.parseInt(p[3]),p[4].isEmpty()?List.of():List.of(p[4].split("\\|"))));
            }
        }
        check(out.size()==70,"native cases");return out;
    }
    private static int scoreboard(CommandTreePacket.Tree tree){
        for(int id:tree.nodes().get(tree.root()).children())if(tree.nodes().get(id).kind().equals(new CommandTreePacket.Literal("scoreboard")))return id;
        return -1;
    }
    private static void visit(CommandTreePacket.Tree tree,int id,List<Integer> order){
        order.add(id);for(int child:tree.nodes().get(id).children())visit(tree,child,order);
    }
    private static byte[] subtree(CommandTreePacket.Tree tree)throws IOException{
        int id=scoreboard(tree);check(id>=0&&tree.nodes().get(id).restricted(),"stock scoreboard requires op");
        var order=new ArrayList<Integer>();visit(tree,id,order);check(order.size()==70,"native scoreboard nodes");
        var index=new HashMap<Integer,Integer>();for(int i=0;i<order.size();i++)index.put(order.get(i),i+1);
        var nodes=new ArrayList<CommandTreePacket.Node>();nodes.add(new CommandTreePacket.Node(new CommandTreePacket.Root(),false,false,List.of(1),OptionalInt.empty()));
        for(int old:order){
            var n=tree.nodes().get(old);check(n.redirect().isEmpty(),"stock subtree no redirect");
            nodes.add(new CommandTreePacket.Node(n.kind(),n.executable(),n.restricted(),n.children().stream().map(index::get).toList(),OptionalInt.empty()));
        }
        return CommandTreePacket.write(new CommandTreePacket.Tree(nodes,0));
    }
    private static void tree()throws IOException{
        var resource=Objects.requireNonNull(StockScoreboardSuggestionsOwnerTest.class.getResourceAsStream("stock-scoreboard-tree.hex"));
        byte[] expected;
        try(resource){expected=HexFormat.of().parseHex(new String(resource.readAllBytes(),StandardCharsets.US_ASCII).strip());}
        for(int permission=0;permission<=4;permission++){
            var tree=CommandTreePacket.read(CommandTreePacket.write(StockCommandTree.player(permission)));
            if(permission<2)check(scoreboard(tree)<0,"unprivileged scoreboard tree");
            else check(Arrays.equals(expected,subtree(tree)),"exact native scoreboard tree wire "+permission);
        }
    }
    private static void checkResponse(StockScoreboardCommands board,Case c,int permission)throws IOException{
        var request=new PlayCommandSuggestions.Request(73,c.command);
        var out=board.suggestions(PLAYER,request,permission);
        check(out.id()==73&&out.start()==c.start&&out.length()==c.length&&out.suggestions().equals(c.choices),
                "native suggestion "+c.command+" count "+out.suggestions().size()+" expected "+c.choices.size()+
                " range "+out.start()+":"+out.length());
        var reader=new PacketReader(out.encode());
        check(reader.varInt()==PlayCommandSuggestions.RESPONSE&&reader.varInt()==73&&reader.varInt()==c.start&&reader.varInt()==c.length&&
                reader.varInt()==c.choices.size(),"wire response header");
        for(String expected:c.choices)check(reader.string(32767).equals(expected)&&!reader.bool(),"wire response entry");
        reader.finish();
    }
    public static void main(String[] args)throws Exception{
        tree();
        var stats=StatisticRegistry.VANILLA_26_4_1;
        var criteria=stats.criterionNames();
        check(criteria.size()==10145&&new HashSet<>(criteria).size()==10145&&criteria.stream().allMatch(c->stats.criterion(c).filter(c::equals).isPresent()),
                "every stock stat criterion is accepted by the existing registry owner");
        var fixture=fixture();var root=Files.createTempDirectory("stock-scoreboard-suggestion-owner");
        try{
            var board=StockScoreboardCommands.open(root);var file=StockCommandFiles.directory(root).resolve("scoreboard.dat");
            int rows=0,capped=0;
            for(int stage=0;stage<4;stage++){
                if(stage==1)for(String name:INITIAL)command(board,"scoreboard objectives add "+name+" dummy");
                if(stage==2){command(board,"scoreboard objectives remove Bar");command(board,"scoreboard objectives add Green dummy");}
                if(stage==3)board=StockScoreboardCommands.open(root);
                byte[] before=Files.exists(file)?Files.readAllBytes(file):null;
                var mtime=Files.exists(file)?Files.getLastModifiedTime(file):null;
                int broadcasts=ACCESS.broadcasts;
                for(var c:fixture)if(c.stage==stage){
                    for(int permission=2;permission<=4;permission++)checkResponse(board,c,permission);
                    for(int permission=0;permission<2;permission++){
                        var empty=board.suggestions(PLAYER,new PlayCommandSuggestions.Request(73,c.command),permission);
                        check(empty.length()==0&&empty.suggestions().isEmpty(),"unprivileged suggestion refusal");
                    }
                    rows++;if(c.choices.size()==1000)capped++;
                }
                check(ACCESS.broadcasts==broadcasts,"read-only suggestions do not broadcast");
                if(before==null)check(!Files.exists(file),"empty scoreboard read-only");
                else check(Arrays.equals(before,Files.readAllBytes(file))&&mtime.equals(Files.getLastModifiedTime(file)),"physical scoreboard read-only");
            }
            check(rows==70&&capped==2,"native complete/capped case coverage "+capped);
            for(String command:List.of("/scoreboard players enable peer1 ","/scoreboard players set ","/scoreboard objectives add ","/scoreboard objectives modify Foo displayname ",
                    "/scoreboard players get @a ","/execute if loaded 0 0 0 run scoreboard objectives remove ","/scoreboard players operation peer1 foo +== ",
                    "/team leave peer1 ","/help scoreboard ")){
                // Unsupported provider, malformed or unprojected command route
                // must not leak the generic objective/operation vocabulary.
                var empty=board.suggestions(PLAYER,new PlayCommandSuggestions.Request(73,command),2);
                check(empty.suggestions().isEmpty(),"scope refusal "+command);
            }
            int before=ACCESS.broadcasts;
            check(board.execute("scoreboard objectives add denied dummy",1,true,PLAYER,List.of(PLAYER),ACCESS).isEmpty()&&before==ACCESS.broadcasts,"execution permission unchanged");
            // Representative values from the advertised native providers
            // are executed by the same existing physical owner.
            command(board,"scoreboard objectives add stone_stat minecraft.mined:minecraft.stone");
            command(board,"scoreboard objectives add clock minecraft.custom:minecraft.play_time");
            command(board,"scoreboard players set peer1 Foo 7");
            command(board,"scoreboard players set peer2 foo 3");
            command(board,"scoreboard players operation peer1 Foo += peer2 foo");
            command(board,"scoreboard objectives setdisplay sidebar Foo");
            var saved=StockCommandFiles.read(file);var data=(CompoundTag)saved.children().get("data");
            var goals=(ListTag)data.children().get("Objectives");
            check(goals.elements().stream().filter(CompoundTag.class::isInstance).map(CompoundTag.class::cast).anyMatch(g->new StringTag("minecraft.mined:minecraft.stone").equals(g.children().get("CriteriaName"))),"real criterion mutation");
            var scores=(ListTag)data.children().get("PlayerScores");
            check(scores.elements().stream().filter(CompoundTag.class::isInstance).map(CompoundTag.class::cast).anyMatch(g->new StringTag("peer1").equals(g.children().get("Name"))&&new StringTag("Foo").equals(g.children().get("Objective"))&&new IntTag(10).equals(g.children().get("Score"))),"real operation 7+3");
            // All advertised scoreboard leaf families have a real
            // existing executor. Exercise representative supported data
            // for each, without pretending arbitrary dynamic components
            // or extra-selector behavior is implemented.
            for(String input:List.of("scoreboard objectives list","scoreboard objectives modify Foo displayname {text:Score}",
                    "scoreboard objectives modify Foo rendertype hearts","scoreboard objectives modify Foo rendertype integer",
                    "scoreboard objectives modify Foo displayautoupdate true","scoreboard objectives modify Foo numberformat blank",
                    "scoreboard objectives modify Foo numberformat fixed {text:fixed}","scoreboard objectives modify Foo numberformat styled {bold:true}",
                    "scoreboard objectives modify Foo numberformat","scoreboard objectives setdisplay sidebar",
                    "scoreboard players list","scoreboard players list peer1","scoreboard players get peer1 Foo",
                    "scoreboard players add peer1 Foo 2","scoreboard players remove peer1 Foo 1",
                    "scoreboard objectives add triggerLive trigger","scoreboard players enable peer1 triggerLive",
                    "scoreboard players display name peer1 Foo {text:visible}","scoreboard players display name peer1 Foo",
                    "scoreboard players display numberformat peer1 Foo blank","scoreboard players display numberformat peer1 Foo fixed {text:fixed}",
                    "scoreboard players display numberformat peer1 Foo styled {italic:true}","scoreboard players display numberformat peer1 Foo"))
                command(board,input);
            for(String op:List.of("=","+=","-=","*=","/=","%=","<",">","><"))
                command(board,"scoreboard players operation peer1 Foo "+op+" peer2 foo");
            command(board,"scoreboard players reset peer1 Foo");command(board,"scoreboard players reset peer1");
            command(board,"scoreboard objectives remove triggerLive");
            board=StockScoreboardCommands.open(root);
            var suggested=board.suggestions(PLAYER,new PlayCommandSuggestions.Request(73,"/scoreboard objectives remove stone_"),2);
            check(suggested.suggestions().equals(List.of("stone_stat")),"actual objective after cold reopen");
        }finally{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
        System.out.println("native scoreboard tree: 70 nodes, 70 native suggestion rows incl two 1000-cap responses, actual physical objective lifecycle and 7+3 operation; permission and read-only receipts exact");
    }
}
