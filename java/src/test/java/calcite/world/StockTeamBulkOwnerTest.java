package calcite.world;

import calcite.runtime.PreparedCohortService;
import calcite.runtime.StockScoreboardCommands;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermission;
import java.security.MessageDigest;
import java.util.*;

/** Actual existing operator wildcard join/leave and team empty with large staged membership. */
public final class StockTeamBulkOwnerTest {
    private static final int MEMBERS=1024, MOVED=512;
    private static final String KEY="data/minecraft/scoreboard.dat";
    private static final class Access implements PreparedCohortService.CommandAccess {
        final List<byte[]> packets=new ArrayList<>();
        public boolean give(List<UUID> ids,ScalarItemStacks.Stack item,int count){throw new AssertionError();}
        @Override public void broadcast(List<byte[]> packets){this.packets.addAll(packets);}
    }
    private static CompoundTag row(Object... pairs){
        var fields=new LinkedHashMap<String,Tag>();
        for(int i=0;i<pairs.length;i+=2)fields.put((String)pairs[i],(Tag)pairs[i+1]);return new CompoundTag(fields);
    }
    private static String holder(int i){return "#m"+i;}
    private static CompoundTag team(String name,int start,int count){
        var names=new ArrayList<Tag>();for(int i=start;i<start+count;i++)names.add(new StringTag(holder(i)));
        return count==0?row("Name",new StringTag(name),"DisplayName",new StringTag(name)):
                row("Name",new StringTag(name),"DisplayName",new StringTag(name),"Players",new ListTag(8,names));
    }
    private static CompoundTag find(CompoundTag data,String name){
        for(Tag t:((ListTag)data.children().get("Teams")).elements())if(new StringTag(name).equals(((CompoundTag)t).children().get("Name")))return (CompoundTag)t;
        throw new AssertionError(name);
    }
    private static List<String> names(CompoundTag data,String team){
        Tag raw=find(data,team).children().get("Players");
        return raw instanceof ListTag l?l.elements().stream().map(t->((StringTag)t).value()).toList():List.of();
    }
    private static void eq(Object got,Object wanted){if(!Objects.equals(got,wanted))throw new AssertionError("values differ");}
    private static void run(StockScoreboardCommands board,Access access,String command,String key,MessageDigest trace,List<PlayTeamPackets.Team> expected)throws Exception{
        var replies=board.execute(command,2,true,null,List.of(),access).orElseThrow(()->new AssertionError(command));
        var tag=(CompoundTag)PlayChatPresentation.decodeSystem(replies.getFirst()).content();
        if(tag.children().get("extra") instanceof ListTag extra)tag=(CompoundTag)extra.elements().getFirst();
        eq(tag.children().get("translate"),new StringTag(key));eq(access.packets.size(),expected.size());
        for(int i=0;i<expected.size();i++){
            byte[] actual=access.packets.get(i);
            if(!Arrays.equals(actual,expected.get(i).encode()))throw new AssertionError(command+" "+i+" "+PlayTeamPackets.decode(actual)+" != "+expected.get(i));
            trace.update(actual);
        }
        access.packets.clear();
    }
    private static List<PlayTeamPackets.Team> remove(String team,List<String> names){
        return names.stream().map(n->new PlayTeamPackets.Team(team,new PlayTeamPackets.RemovePlayers(List.of(n)))).toList();
    }
    private static List<PlayTeamPackets.Team> add(String team,List<String> names){
        return names.stream().map(n->new PlayTeamPackets.Team(team,new PlayTeamPackets.AddPlayers(List.of(n)))).toList();
    }
    private static List<String> holderOrder(StockScoreboardCommands board,Access access)throws Exception{
        // Read the existing, previously native-verified scoreboard holder
        // order. "Ascending" is native hash-slot traversal, not lexical.
        var out=board.execute("scoreboard players list",2,true,null,List.of(),access).orElseThrow();
        var tag=(CompoundTag)PlayChatPresentation.decodeSystem(out.getFirst()).content();
        if(tag.children().get("extra") instanceof ListTag extra)tag=(CompoundTag)extra.elements().getFirst();
        eq(tag.children().get("translate"),new StringTag("commands.scoreboard.players.list.success"));
        Tag v=((ListTag)tag.children().get("with")).elements().get(1);
        if(v instanceof CompoundTag wrapper)v=wrapper.children().get("");
        return List.of(((StringTag)v).value().split(", "));
    }
    private static void snapshot(StockScoreboardCommands board,MessageDigest trace)throws Exception{
        for(byte[] body:board.joinSnapshot()){eq(Arrays.equals(body,PlayTeamPackets.decode(body).encode()),true);trace.update(body);}
    }
    public static void main(String[] args)throws Exception{
        var temp=Files.createTempDirectory("stock-team-bulk-owner");
        try{
            Path root=Files.createDirectory(temp.resolve("world")),logs=Files.createDirectory(temp.resolve("rescue"));
            SavedWorldStartTest.setUp(root);Path file=root.resolve(KEY);
            var names=new ArrayList<String>();var scores=new ArrayList<Tag>();
            // 256 existing score holders from each team. Native wildcard
            // membership uses the same prior score-holder hash-slot order.
            for(int i=0;i<MOVED/2;i++)for(int t=0;t<2;t++){
                String h=holder(i+t*MEMBERS);names.add(h);
                scores.add(row("Name",new StringTag(h),"Objective",new StringTag("a"),"Score",new IntTag(i+1)));
            }
            var objective=row("Name",new StringTag("a"),"DisplayName",new StringTag("a"),"CriteriaName",new StringTag("dummy"));
            WorldTimeFiles.writeSavedData(WorldTimeFiles.Image.capture(file),row("Teams",new ListTag(10,List.of(team("t0",0,MEMBERS),team("t1",MEMBERS,MEMBERS),team("t2",0,0))),
                    "Objectives",new ListTag(10,List.of(objective)),"PlayerScores",new ListTag(10,scores)),ignored->{});
            var trace=MessageDigest.getInstance("SHA-256");var access=new Access();byte[] finalBytes;
            int actions;
            try(var owner=SavedWorldStart.openWithRescueJournal(root,logs,"world",32L<<20)){
                var board=StockScoreboardCommands.open(owner);snapshot(board,trace);var original=board.chatData();
                var ordered=holderOrder(board,access);
                eq(new HashSet<>(names),new HashSet<>(ordered));names.clear();names.addAll(ordered);
                var expected=new ArrayList<PlayTeamPackets.Team>();
                for(String h:names){
                    int i=Integer.parseInt(h.substring(2));String team=i<MEMBERS?"t0":"t1";
                    expected.add(new PlayTeamPackets.Team(team,new PlayTeamPackets.RemovePlayers(List.of(h))));
                    expected.add(new PlayTeamPackets.Team("t2",new PlayTeamPackets.AddPlayers(List.of(h))));
                }
                owner.rescueTick(1);run(board,access,"team join t2 *","commands.team.join.success.multiple",trace,expected);
                actions=expected.size();trace.update(Files.readAllBytes(file));
                var moved=board.chatData();
                eq(names(moved,"t0").size(),MEMBERS-MOVED/2);eq(names(moved,"t1").size(),MEMBERS-MOVED/2);
                eq(new HashSet<>(names(moved,"t2")),new HashSet<>(names));eq(names(original,"t0").size(),MEMBERS);eq(names(original,"t1").size(),MEMBERS);
                // Native team empty follows existing ordered membership,
                // not lexical order or the order of the move command.
                var emptyOrder=names(moved,"t0");
                owner.rescueTick(2);run(board,access,"team empty t0","commands.team.empty.success",trace,remove("t0",emptyOrder));
                actions+=emptyOrder.size();trace.update(Files.readAllBytes(file));eq(names(board.chatData(),"t0"),List.of());
                owner.rescueTick(3);run(board,access,"team leave *","commands.team.leave.success.multiple",trace,remove("t2",names));
                actions+=MOVED;trace.update(Files.readAllBytes(file));eq(names(board.chatData(),"t2"),List.of());
                owner.rescueTick(4);run(board,access,"team join t1 *","commands.team.join.success.multiple",trace,add("t1",names));
                actions+=MOVED;trace.update(Files.readAllBytes(file));eq(names(board.chatData(),"t1").size(),MEMBERS+MOVED/2);
                var committed=board.chatData();eq(names(moved,"t2").size(),MOVED);eq(names(moved,"t0").size(),MEMBERS-MOVED/2);
                finalBytes=Files.readAllBytes(file);StockStorageLootJournalWitness.verifyKey(logs,file,KEY,4);
                if(Files.getFileStore(file).supportsFileAttributeView("posix")){
                    var mode=Files.getPosixFilePermissions(file);
                    try{
                        Files.setPosixFilePermissions(file,Set.of(PosixFilePermission.OWNER_READ));
                        if(!Files.isWritable(file)){
                            owner.rescueTick(5);
                            try{board.execute("team empty t1",2,true,null,List.of(),access);throw new AssertionError("refused write accepted");}catch(IOException refused){}
                            eq(board.chatData().children().get("Teams"),committed.children().get("Teams"));
                        }
                    }finally{Files.setPosixFilePermissions(file,mode);}
                }
                eq(access.packets.size(),0);eq(Arrays.equals(finalBytes,Files.readAllBytes(file)),true);
                eq(board.execute("team empty t1",1,true,null,List.of(),access).isPresent(),false);
                snapshot(board,trace);
            }
            try(var owner=SavedWorldStart.open(root)){
                var board=StockScoreboardCommands.open(owner);
                eq(names(board.chatData(),"t0"),List.of());eq(names(board.chatData(),"t2"),List.of());
                eq(names(board.chatData(),"t1").size(),MEMBERS+MOVED/2);
                eq(Arrays.equals(finalBytes,Files.readAllBytes(file)),true);snapshot(board,trace);
            }
            String digest=HexFormat.of().formatHex(trace.digest());
            eq(digest,"2a12f1f4dd687cbfcc8dc44f4513faaa89fcda7110530242799d112b44c4020b");
            System.out.println("2048 initial members, 512 moved holders, 4 actual bulk commands, "+actions+" exact action packet bodies, 4 exact journal records and cold; trace SHA256 "+digest);
        }finally{try(var walk=Files.walk(temp)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
