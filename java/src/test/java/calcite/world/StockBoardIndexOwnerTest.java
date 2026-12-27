package calcite.world;

import calcite.runtime.PreparedCohortService;
import calcite.runtime.StockScoreboardCommands;
import calcite.wire.PlayChatPresentation;
import calcite.wire.ScalarItemStacks;
import calcite.wire.NbtCodec.*;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermission;
import java.util.*;
import java.io.IOException;
import java.security.MessageDigest;

/** Real saved scoreboard with large native-style team and holder indexes. */
public final class StockBoardIndexOwnerTest {
    private static final int MEMBERS=2048,TEAMS=16;
    private static boolean inspectIndexes=true;
    private static final String FILE="data/minecraft/scoreboard.dat";
    static String holder(int i){return "#holder"+i;}
    static String team(int i){return "team"+i;}
    private static void eq(Object got,Object wanted){if(!Objects.equals(got,wanted))throw new AssertionError(got+" != "+wanted);}
    private static void check(boolean ok,String label){if(!ok)throw new AssertionError(label);}
    private static Object field(Object owner,String name)throws Exception{
        var f=owner.getClass().getDeclaredField(name);f.setAccessible(true);return f.get(owner);
    }
    private static final class Access implements PreparedCohortService.CommandAccess {
        final List<byte[]> packets=new ArrayList<>();
        public boolean give(List<UUID> ids,ScalarItemStacks.Stack item,int count){throw new AssertionError();}
        public void broadcast(List<byte[]> rows){packets.addAll(rows);}
    }
    private static CompoundTag row(Object... pairs){
        var ordered=new LinkedHashMap<String,Tag>();
        for(int i=0;i<pairs.length;i+=2)ordered.put((String)pairs[i],(Tag)pairs[i+1]);
        return new CompoundTag(ordered);
    }
    private static void write(Path path)throws Exception{
        var objectives=new ArrayList<Tag>();
        for(String n:List.of("a","b","c"))
            objectives.add(row("Name",new StringTag(n),"DisplayName",new StringTag(n),"CriteriaName",new StringTag("dummy")));
        var scores=new ArrayList<Tag>();var teamRows=new ArrayList<Tag>();
        for(int i=0;i<MEMBERS;i++)for(String n:List.of("a","b","c"))
            scores.add(row("Name",new StringTag(holder(i)),"Objective",new StringTag(n),"Score",new IntTag(i+1)));
        for(int t=0;t<TEAMS;t++){
            var people=new ArrayList<Tag>();
            for(int i=t;i<MEMBERS;i+=TEAMS)people.add(new StringTag(holder(i)));
            teamRows.add(row("Name",new StringTag(team(t)),"DisplayName",new StringTag(team(t)),
                    "Players",new ListTag(8,people)));
        }
        var data=row("Objectives",new ListTag(10,objectives),"PlayerScores",new ListTag(10,scores),
                "Teams",new ListTag(10,teamRows));
        WorldTimeFiles.writeSavedData(WorldTimeFiles.Image.capture(path),data,ignored->{});
    }

    private static void checkIndexes(StockScoreboardCommands board,int scoreRows,int holderCount,int memberCount)throws Exception{
        if(!inspectIndexes)return; // compare pre-index packet and durable bytes
        var scores=(Map<?,?>)field(board,"scores");
        var byHolder=(Map<?,?>)field(board,"scoresByHolder");
        eq(scores.size(),scoreRows);eq(byHolder.size(),holderCount);
        var seen=new HashSet<Object>();
        for(var e:byHolder.entrySet()){
            for(var key:(Set<?>)e.getValue()){
                var holder=key.getClass().getDeclaredMethod("holder");holder.setAccessible(true);
                eq(holder.invoke(key),e.getKey());
                check(scores.containsKey(key)&&seen.add(key),"indexed real score row");
            }
        }
        eq(seen,scores.keySet());
        Object teams=field(board,"teams");
        var table=(Map<?,?>)field(teams,"teams");
        var reverse=(Map<?,?>)field(teams,"teamOf");
        int size=0;
        for(var e:table.entrySet()){
            Object row=e.getValue();
            var members=field(row,"members");
            var inserted=(Set<?>)field(members,"inserted");
            for(var name:inserted)eq(reverse.get(name),e.getKey());
            size+=inserted.size();
        }
        eq(size,memberCount);eq(reverse.size(),memberCount);
    }

    private static void command(StockScoreboardCommands board,Access access,String command,String key,MessageDigest trace)throws Exception{
        var reply=board.execute(command,4,true,null,List.of(),access).orElseThrow(()->new AssertionError(command));
        var tag=(CompoundTag)PlayChatPresentation.decodeSystem(reply.getFirst()).content();
        if(tag.children().get("extra") instanceof ListTag extra)tag=(CompoundTag)extra.elements().getFirst();
        eq(((StringTag)tag.children().get("translate")).value(),key);
        // The command feedback's component Map.of field order is per-JVM;
        // its semantic key is asserted above. Digest exact team/objective
        // packet bodies and the deterministically seeded durable file.
        trace.update(key.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        for(var bytes:access.packets)trace.update(bytes);
        access.packets.clear();
    }

    public static void main(String[] args)throws Exception{
        inspectIndexes=args.length==0;
        Path scratch=Files.createTempDirectory("stock-board-index");
        try{
            Path root=Files.createDirectory(scratch.resolve("world")),logs=Files.createDirectory(scratch.resolve("journal"));
            SavedWorldStartTest.setUp(root);
            Path file=root.resolve(FILE);write(file);
            var trace=MessageDigest.getInstance("SHA-256");var access=new Access();byte[] finalBytes;
            try(var world=SavedWorldStart.openWithRescueJournal(root,logs,"world",32L<<20)){
                var board=StockScoreboardCommands.open(world);
                checkIndexes(board,6144,2048,2048);
                for(var bytes:board.joinSnapshot())trace.update(bytes);
                command(board,access,"scoreboard players list "+holder(42),"commands.scoreboard.players.list.entity.success",trace);
                world.rescueTick(1);
                command(board,access,"scoreboard players reset "+holder(42)+" a","commands.scoreboard.players.reset.specific.single",trace);
                checkIndexes(board,6143,2048,2048);
                world.rescueTick(2);
                var oldMembers=inspectIndexes?(Map<?,?>)field(field(board,"teams"),"teamOf"):null;
                command(board,access,"team join team1 "+holder(42),"commands.team.join.success.single",trace);
                if(inspectIndexes){
                    var nextMembers=(Map<?,?>)field(field(board,"teams"),"teamOf");
                    eq(nextMembers.get(holder(42)),"team1");eq(oldMembers.get(holder(42)),"team10");
                    check(oldMembers!=nextMembers,"membership edit detached the committed cut");
                }
                world.rescueTick(3);
                command(board,access,"team leave "+holder(42),"commands.team.leave.success.single",trace);
                checkIndexes(board,6143,2048,2047);
                world.rescueTick(4);
                command(board,access,"team remove team15","commands.team.remove.success",trace);
                checkIndexes(board,6143,2048,1919);
                world.rescueTick(5);
                command(board,access,"scoreboard objectives remove c","commands.scoreboard.objectives.remove.success",trace);
                checkIndexes(board,4095,2048,1919);
                world.rescueTick(6);
                command(board,access,"scoreboard players reset "+holder(100),"commands.scoreboard.players.reset.all.single",trace);
                checkIndexes(board,4093,2047,1919);
                finalBytes=Files.readAllBytes(file);trace.update(finalBytes);
                // The team index lives in the staged board, and the score
                // index restores from the committed image when a save fails.
                if(Files.getFileStore(file).supportsFileAttributeView("posix")){
                    var mode=Files.getPosixFilePermissions(file);
                    try{
                        Files.setPosixFilePermissions(file,Set.of(PosixFilePermission.OWNER_READ));
                        if(!Files.isWritable(file)){
                            world.rescueTick(7);
                            try{board.execute("scoreboard players reset "+holder(101),4,true,null,List.of(),access);
                                throw new AssertionError("refused index mutation");}catch(IOException expected){}
                            checkIndexes(board,4093,2047,1919);
                            check(access.packets.isEmpty()&&Arrays.equals(finalBytes,Files.readAllBytes(file)),"failed write changed state");
                            if(inspectIndexes)System.out.println("actual denied-write index rollback passed");
                        }
                    }finally{Files.setPosixFilePermissions(file,mode);}
                }
            }
            try(var world=SavedWorldStart.open(root)){
                var board=StockScoreboardCommands.open(world);checkIndexes(board,4093,2047,1919);
                check(Arrays.equals(finalBytes,Files.readAllBytes(file)),"cold bytes changed");
                for(var bytes:board.joinSnapshot())trace.update(bytes);
            }
            String sha=HexFormat.of().formatHex(trace.digest());
            eq(sha,"67d725a29f4076f8a54ceb60e9772e1ab952a26dfc74bdb29ad9ea897cb23391");
            System.out.println("2048 members, 6144 scores, staged move/leave/remove/reset/objective deletion and cold reopen; trace "+sha);
        }finally{
            try(var paths=Files.walk(scratch)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}
        }
    }
}
