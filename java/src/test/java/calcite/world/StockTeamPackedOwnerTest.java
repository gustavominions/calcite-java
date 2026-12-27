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

/** Large real team owner: cached immutable rows must not affect durable or wire outputs. */
public final class StockTeamPackedOwnerTest {
    private static final int MEMBERS=4096;
    private static final String KEY="data/minecraft/scoreboard.dat";
    private static final class Access implements PreparedCohortService.CommandAccess {
        final List<byte[]> packets=new ArrayList<>();
        public boolean give(List<UUID> ids,ScalarItemStacks.Stack stack,int count){throw new AssertionError();}
        @Override public void broadcast(List<byte[]> packets){this.packets.addAll(packets);}
    }
    private static CompoundTag row(Object... pairs){
        var fields=new LinkedHashMap<String,Tag>();for(int i=0;i<pairs.length;i+=2)fields.put((String)pairs[i],(Tag)pairs[i+1]);return new CompoundTag(fields);
    }
    private static CompoundTag team(String name,int start,int count,boolean opaque){
        var names=new ArrayList<Tag>();for(int i=start;i<start+count;i++)names.add(new StringTag("#member"+i));
        var data=row("Name",new StringTag(name),"DisplayName",new StringTag(name),"Players",new ListTag(8,names));
        if(!opaque)return data;
        var f=new LinkedHashMap<>(data.children());f.put("CollisionRule",new StringTag("never"));return new CompoundTag(f);
    }
    private static void eq(Object got,Object wanted){if(!Objects.equals(got,wanted))throw new AssertionError("values differ: "+(got instanceof Tag?got.getClass().getSimpleName():got)+" != "+(wanted instanceof Tag?wanted.getClass().getSimpleName():wanted));}
    private static CompoundTag stored(Path path)throws IOException{
        return (CompoundTag)((CompoundTag)WorldTimeFiles.document(WorldTimeFiles.Image.capture(path)).tag()).children().get("data");
    }
    private static CompoundTag find(CompoundTag data,String name){
        for(Tag t:((ListTag)data.children().get("Teams")).elements())if(new StringTag(name).equals(((CompoundTag)t).children().get("Name")))return (CompoundTag)t;
        throw new AssertionError(name);
    }
    private static ListTag names(CompoundTag team){return (ListTag)team.children().get("Players");}
    private static void packets(MessageDigest trace,List<byte[]> packets)throws Exception{
        for(byte[] body:packets){eq(Arrays.equals(body,PlayTeamPackets.decode(body).encode()),true);trace.update(body);}
    }
    private static void command(StockScoreboardCommands board,Access access,String command,String key,int count,MessageDigest trace)throws Exception{
        var replies=board.execute(command,2,true,null,List.of(),access).orElseThrow(()->new AssertionError(command));
        var tag=(CompoundTag)PlayChatPresentation.decodeSystem(replies.getFirst()).content();
        if(tag.children().get("extra") instanceof ListTag extra)tag=(CompoundTag)extra.elements().getFirst();
        eq(tag.children().get("translate"),new StringTag(key));eq(access.packets.size(),count);
        packets(trace,access.packets);access.packets.clear();
    }
    public static void main(String[] args)throws Exception{
        boolean candidate=args.length!=0;
        var temp=Files.createTempDirectory("stock-team-packed-owner");
        try{
            Path root=Files.createDirectory(temp.resolve("world")),logs=Files.createDirectory(temp.resolve("rescue"));
            SavedWorldStartTest.setUp(root);Path file=root.resolve(KEY);
            var rows=new ArrayList<Tag>();for(int i=0;i<4;i++)rows.add(team("t"+i,i*MEMBERS,MEMBERS,false));
            var opaque=team("opaque",4*MEMBERS,1,true);rows.add(opaque);
            WorldTimeFiles.writeSavedData(WorldTimeFiles.Image.capture(file),row("Teams",new ListTag(10,rows)),ignored->{});
            var trace=MessageDigest.getInstance("SHA-256");var access=new Access();byte[] finalBytes;
            try(var owner=SavedWorldStart.openWithRescueJournal(root,logs,"world",64L<<20)){
                var board=StockScoreboardCommands.open(owner);
                packets(trace,board.joinSnapshot());
                owner.rescueTick(1);command(board,access,"team modify t0 prefix \"p1\"","commands.team.option.prefix.success",1,trace);
                var first=board.chatData();trace.update(Files.readAllBytes(file));
                owner.rescueTick(2);command(board,access,"team modify t0 suffix \"s1\"","commands.team.option.suffix.success",1,trace);
                var second=board.chatData();trace.update(Files.readAllBytes(file));
                eq(names(find(first,"t0")),names(find(second,"t0")));
                if(candidate){
                    eq(names(find(first,"t0"))==names(find(second,"t0")),true);
                    for(String n:List.of("t1","t2","t3","opaque"))eq(find(first,n)==find(second,n),true);
                }
                owner.rescueTick(3);command(board,access,"team modify t0 displayName \"Title\"","commands.team.option.name.success",1,trace);
                trace.update(Files.readAllBytes(file));
                owner.rescueTick(4);command(board,access,"team modify t0 color red","commands.team.option.color.success",1,trace);
                trace.update(Files.readAllBytes(file));
                byte[] before=Files.readAllBytes(file);
                owner.rescueTick(5);command(board,access,"team modify t0 prefix \"p1\"","commands.team.option.prefix.success",1,trace);
                eq(Arrays.equals(before,Files.readAllBytes(file)),true);
                owner.rescueTick(6);command(board,access,"team join t1 #member0","commands.team.join.success.single",2,trace);
                var moved=board.chatData();trace.update(Files.readAllBytes(file));
                eq(names(find(moved,"t0")).elements().size(),MEMBERS-1);eq(names(find(moved,"t1")).elements().size(),MEMBERS+1);
                eq(names(find(first,"t0")).elements().size(),MEMBERS);eq(names(find(first,"t1")).elements().size(),MEMBERS);
                eq(names(find(moved,"t1")).elements().contains(new StringTag("#member0")),true);
                owner.rescueTick(7);command(board,access,"team leave #member0","commands.team.leave.success.single",1,trace);
                trace.update(Files.readAllBytes(file));
                owner.rescueTick(8);command(board,access,"team join t0 #member0","commands.team.join.success.single",1,trace);
                trace.update(Files.readAllBytes(file));
                owner.rescueTick(9);command(board,access,"team modify t1 prefix \"other\"","commands.team.option.prefix.success",1,trace);
                trace.update(Files.readAllBytes(file));
                owner.rescueTick(10);command(board,access,"team remove t2","commands.team.remove.success",1,trace);
                trace.update(Files.readAllBytes(file));
                var committed=board.chatData();eq(find(committed,"opaque"),opaque);
                eq(names(find(committed,"t0")).elements().size(),MEMBERS);eq(names(find(committed,"t1")).elements().size(),MEMBERS);
                eq(names(find(committed,"t3")).elements().size(),MEMBERS);
                eq(committed.children().get("Teams"),stored(file).children().get("Teams"));
                finalBytes=Files.readAllBytes(file);StockStorageLootJournalWitness.verifyKey(logs,file,KEY,9);
                eq(board.execute("team modify opaque prefix \"refused\"",2,true,null,List.of(),access).isPresent(),false);
                eq(board.execute("team modify t0 suffix \"refused\"",1,true,null,List.of(),access).isPresent(),false);
                if(Files.getFileStore(file).supportsFileAttributeView("posix")){
                    var mode=Files.getPosixFilePermissions(file);
                    try{
                        Files.setPosixFilePermissions(file,Set.of(PosixFilePermission.OWNER_READ));
                        if(!Files.isWritable(file)){
                            owner.rescueTick(11);
                            try{board.execute("team modify t0 suffix \"refused\"",2,true,null,List.of(),access);throw new AssertionError("readonly accepted");}
                            catch(IOException refused){}
                            eq(board.chatData().children().get("Teams"),committed.children().get("Teams"));
                            if(candidate)eq(find(board.chatData(),"t0")==find(committed,"t0"),true);
                        }
                    }finally{Files.setPosixFilePermissions(file,mode);}
                }
                eq(access.packets.size(),0);eq(Arrays.equals(finalBytes,Files.readAllBytes(file)),true);
                packets(trace,board.joinSnapshot());
            }
            try(var owner=SavedWorldStart.open(root)){
                var board=StockScoreboardCommands.open(owner);
                eq(Arrays.equals(finalBytes,Files.readAllBytes(file)),true);eq(board.chatData().children().get("Teams"),stored(file).children().get("Teams"));
                packets(trace,board.joinSnapshot());
            }
            String digest=HexFormat.of().formatHex(trace.digest());
            eq(digest,"403f47e7d8b16ea49aed8a313ff35acd2af2e852973c9d86b20b997c7f0f0ee9");
            System.out.println("16384 mutable members +1 opaque, 10 actual commands, 11 action packets, 9 exact journal records and cold; raw packet/file trace SHA256 "+digest);
        }finally{try(var walk=Files.walk(temp)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
