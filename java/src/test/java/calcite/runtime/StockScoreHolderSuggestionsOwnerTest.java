package calcite.runtime;

import calcite.game.*;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Actual committed holder/trigger owner, current player roster, and native provider ranges. */
public final class StockScoreHolderSuggestionsOwnerTest {
    private static final PreparedCohortService.Player ALICE=player("Alice",1,100,10),
            BOB=player("Bob",2,101,11),BLUE=player("Blue_Fox",3,102,12);
    private static final List<PreparedCohortService.Player> ROSTER=List.of(BLUE,ALICE,BOB);
    private static final class Access implements PreparedCohortService.CommandAccess{
        int broadcasts;
        public boolean give(List<UUID> ids,ScalarItemStacks.Stack stack,int count){throw new AssertionError("no give");}
        public void broadcast(List<byte[]> packets){broadcasts++;}
    }
    private static final Access ACCESS=new Access();
    private static PreparedCohortService.Player player(String name,int id,long join,long entry){
        var pos=new Vec3(id,64,0);var zero=new Vec3(0,0,0);
        var physics=new AuthoritativeMovement.Physics(pos,zero,false,false,false,false,null,false);
        var motion=new AuthoritativeMovement.Snapshot(physics,new AuthoritativeMovement.Angles(0,0),
                AuthoritativeMovement.Profile.SURVIVAL,pos,pos,zero,0,0,0,false,0,true,false);
        return new PreparedCohortService.Player(new UUID(0,id),name,id,"minecraft:overworld",motion).withSelectorOrder(join,entry);
    }
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static void command(StockScoreboardCommands board,String command)throws IOException{
        check(board.execute(command,2,true,ALICE,ROSTER,ACCESS).isPresent(),"actual stock executor "+command);
    }
    private static void score(StockScoreboardCommands board,String holder,String objective,boolean locked)throws IOException{
        command(board,locked?"scoreboard players set "+holder+" "+objective+" 0":"scoreboard players enable "+holder+" "+objective);
    }
    private record Case(int stage,String command,int start,int length,List<String> choices){}
    private static List<Case> fixture()throws IOException{
        var rows=new ArrayList<Case>();
        try(var r=new BufferedReader(new InputStreamReader(Objects.requireNonNull(StockScoreHolderSuggestionsOwnerTest.class.getResourceAsStream("stock-score-holder-suggestions.tsv")),StandardCharsets.UTF_8))){
            for(String line;(line=r.readLine())!=null;){
                var p=line.split("\t",-1);
                rows.add(new Case(Integer.parseInt(p[0]),p[1],Integer.parseInt(p[2]),Integer.parseInt(p[3]),p[4].isEmpty()?List.of():List.of(p[4].split("\\|"))));
            }
        }
        check(rows.size()==84,"native rows");return rows;
    }
    private static void response(StockScoreboardCommands board,Case c,int permission,AtomicInteger pulls)throws IOException{
        var out=board.suggestions(ALICE,new PlayCommandSuggestions.Request(97,c.command),permission,()->{pulls.incrementAndGet();return ROSTER;});
        check(out.id()==97&&out.start()==c.start&&out.length()==c.length&&out.suggestions().equals(c.choices),
                "native response "+c.command+" actual "+out+" expected "+c);
        var r=new PacketReader(out.encode());
        check(r.varInt()==PlayCommandSuggestions.RESPONSE&&r.varInt()==97&&r.varInt()==c.start&&r.varInt()==c.length&&r.varInt()==c.choices.size(),"native response header");
        for(String value:c.choices)check(r.string(32767).equals(value)&&!r.bool(),"native entry without tooltip");
        r.finish();
    }
    public static void main(String[] args)throws Exception{
        var rows=fixture();var root=Files.createTempDirectory("stock-holder-suggestions");
        try{
            var board=StockScoreboardCommands.open(root);var path=StockCommandFiles.directory(root).resolve("scoreboard.dat");
            var pulls=new AtomicInteger();
            for(int stage=0;stage<3;stage++){
                if(stage==1){
                    for(String n:List.of("Open","open_red","Locked","Shared","AllOpen","Trigger","trigger","dark_blue"))command(board,"scoreboard objectives add "+n+" trigger");
                    command(board,"scoreboard objectives add dummy dummy");
                    score(board,"Alice","Open",false);score(board,"Alice","Locked",true);score(board,"Alice","Shared",false);
                    score(board,"Bob","Open",true);score(board,"Bob","Locked",false);score(board,"Bob","Shared",false);
                    score(board,"#npc","Open",false);score(board,"#npc","Locked",true);
                    for(String h:List.of("Alice","Bob","#npc"))score(board,h,"AllOpen",false);
                }else if(stage==2){
                    score(board,"ALICE","Locked",false);score(board,"Blue_Fox","Open",false);
                    var saved=StockCommandFiles.read(path);var data=(CompoundTag)saved.children().get("data");
                    var scores=(ListTag)data.children().get("PlayerScores");
                    check(scores.elements().stream().filter(CompoundTag.class::isInstance).map(CompoundTag.class::cast)
                            .noneMatch(s->new StringTag("ALICE").equals(s.children().get("Name"))),"case-insensitive holder uses committed online profile");
                    board=StockScoreboardCommands.open(root);
                }
                byte[] before=Files.exists(path)?Files.readAllBytes(path):null;
                var stamp=Files.exists(path)?Files.getLastModifiedTime(path):null;
                int broadcasts=ACCESS.broadcasts;
                for(var c:rows)if(c.stage==stage){
                    for(int permission=2;permission<=4;permission++)response(board,c,permission,pulls);
                    for(int permission=0;permission<2;permission++){
                        var empty=board.suggestions(ALICE,new PlayCommandSuggestions.Request(97,c.command),permission,()->{
                            throw new AssertionError("unprivileged roster loan");
                        });
                        check(empty.suggestions().isEmpty(),"unprivileged provider refusal");
                    }
                }
                check(ACCESS.broadcasts==broadcasts,"read-only suggestion broadcasts");
                if(before==null)check(!Files.exists(path),"suggestions never create score file");
                else check(Arrays.equals(before,Files.readAllBytes(path))&&stamp.equals(Files.getLastModifiedTime(path)),"exact read-only score file");
            }
            check(pulls.get()>0,"actual roster used");
            // These providers need broader selector/type, tooltip, UUID or
            // RNG semantics. No misleading generic completion or roster loan.
            for(String text:List.of("/scoreboard players enable @r ","/scoreboard players enable @e ","/scoreboard players enable @a[name=Alice] ",
                    "/scoreboard players enable 00000000-0000-0000-0000-000000000001 ","/scoreboard players set ","/scoreboard players set @",
                    "/scoreboard players set @p[","/scoreboard players operation Alice open += @","/scoreboard objectives remove Open ")){
                var empty=board.suggestions(ALICE,new PlayCommandSuggestions.Request(20,text),2,()->{throw new AssertionError("out of scope roster loan "+text);});
                check(empty.suggestions().isEmpty(),"provider scope "+text);
            }
            // Wildcard/fake/self enables need no connected player-list scan.
            for(String text:List.of("/scoreboard players enable * ","/scoreboard players enable #npc ","/scoreboard players enable @s "))
                check(!board.suggestions(ALICE,new PlayCommandSuggestions.Request(20,text),2,()->{throw new AssertionError("unneeded roster scan");}).suggestions().isEmpty(),"lazy actual holder context");
        }finally{try(var files=Files.walk(root)){for(var file:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(file);}}
        System.out.println("stock holder/enable completion: 84 exact native plain-name and trigger provider rows, actual joined roster and locked/wildcard state, case canonical owner save, cold reopen, no new selector authority");
    }
}
