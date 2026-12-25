package calcite.runtime;

import calcite.game.*;
import calcite.wire.*;
import java.nio.file.*;
import java.util.*;
import java.io.IOException;

/** Native scoreboard source order plus actual trigger responses, membership lifecycle. */
public final class StockTriggerSuggestionOrderTest {
    private static final List<String> INITIAL=List.of("Foo","foo","FOO","fOo","Bar","bar","BAR","Kills","kills","KILLS","Deaths","deaths","locked","dummy");
    private static final List<String> REMOVED=List.of("Bar","bar","BAR","Kills","kills","KILLS","Deaths","deaths");
    private static final List<String> READD=List.of("bar","BAR","Bar");
    private static final List<String> LOAD=List.of("Foo","foo","FOO","fOo","locked","dummy","bar","BAR","Bar");
    private static final class Access implements PreparedCohortService.CommandAccess {
        int broadcasts;
        public boolean give(List<UUID> ids,ScalarItemStacks.Stack stack,int count){throw new AssertionError();}
        public void broadcast(List<byte[]> packets){broadcasts++;}
    }
    private static PreparedCohortService.Player player(int id) {
        var pos=new Vec3(1,64,0);var zero=new Vec3(0,0,0);
        var physics=new AuthoritativeMovement.Physics(pos,zero,false,false,false,false,null,false);
        var motion=new AuthoritativeMovement.Snapshot(physics,new AuthoritativeMovement.Angles(0,0),
                AuthoritativeMovement.Profile.SURVIVAL,pos,pos,zero,0,0,0,false,0,true,false);
        return new PreparedCohortService.Player(new UUID(0,id),"peer"+id,id,"minecraft:overworld",motion);
    }
    private static final PreparedCohortService.Player PLAYER=player(1);
    private static final Access ACCESS=new Access();

    private static void run(StockScoreboardCommands board,String command)throws Exception {
        if(board.execute(command,2,true,PLAYER,List.of(PLAYER),ACCESS).isEmpty())throw new AssertionError(command);
    }
    private static void add(StockScoreboardCommands board,String name)throws Exception {
        run(board,"scoreboard objectives add "+name+(name.equals("dummy")?" dummy":" trigger"));
        if(name.equals("locked")||name.equals("dummy"))run(board,"scoreboard players set peer1 "+name+" 0");
        else run(board,"scoreboard players enable peer1 "+name);
    }
    private static void check(ObjectiveSuggestionNames names,StockScoreboardCommands board,String source,String output)throws Exception {
        String actualSource=String.join("|",names.names().stream().filter(n->!n.equals("locked")&&!n.equals("dummy")).toList());
        if(!actualSource.equals(source))throw new AssertionError("map order: "+actualSource);
        var response=board.triggerSuggestions(PLAYER,new PlayCommandSuggestions.Request(73,"/trigger "));
        if(response.start()!=9||response.length()!=0||!String.join("|",response.suggestions()).equals(output))
            throw new AssertionError(response);
        var empty=board.triggerSuggestions(player(2),new PlayCommandSuggestions.Request(73,"/trigger "));
        if(empty.start()!=0||empty.length()!=0||!empty.suggestions().isEmpty())throw new AssertionError("locked/other holder");
        var reader=new PacketReader(response.encode());
        if(reader.varInt()!=PlayCommandSuggestions.RESPONSE||reader.varInt()!=73||reader.varInt()!=9||
                reader.varInt()!=0||reader.varInt()!=response.suggestions().size())throw new AssertionError("header");
        for(String choice:response.suggestions())if(!reader.string(32767).equals(choice)||reader.bool())
            throw new AssertionError("body");
        reader.finish();
    }
    public static void main(String[] args)throws Exception {
        var root=Files.createTempDirectory("stock-trigger-order");
        try{
            var board=StockScoreboardCommands.open(root);
            var names=ObjectiveSuggestionNames.from(List.of());
            for(String name:INITIAL){add(board,name);names=names.added(name);}
            check(names,board,"BAR|FOO|bar|Bar|fOo|Deaths|kills|KILLS|deaths|Kills|foo|Foo","BAR|bar|Bar|Deaths|deaths|fOo|foo|FOO|Foo|Kills|kills|KILLS");
            for(int i=0;i<26;i++)for(String name:List.of("Tag"+i,"tag"+i)){add(board,name);names=names.added(name);}
            check(names,board,"Tag22|tag16|Tag10|tag5|tag17|Tag11|Tag21|Tag23|Tag12|Tag24|Tag20|tag25|kills|deaths|Foo|tag9|tag24|Tag7|FOO|Tag25|Tag15|tag19|Tag13|Tag9|tag3|tag7|Tag5|tag15|tag13|Deaths|KILLS|tag11|tag1|tag20|Tag3|BAR|bar|Tag19|Tag18|Tag2|Tag4|Tag1|Tag16|tag22|Bar|Tag17|tag21|tag23|Tag14|tag12|Tag6|Tag8|foo|Kills|Tag0|tag14|tag10|tag18|tag8|tag6|tag2|fOo|tag4|tag0","bar|BAR|Bar|deaths|Deaths|fOo|FOO|Foo|foo|KILLS|Kills|kills|Tag0|tag0|Tag1|tag1|tag10|Tag10|tag11|Tag11|tag12|Tag12|Tag13|tag13|tag14|Tag14|tag15|Tag15|tag16|Tag16|Tag17|tag17|Tag18|tag18|Tag19|tag19|tag2|Tag2|tag20|Tag20|Tag21|tag21|tag22|Tag22|tag23|Tag23|tag24|Tag24|Tag25|tag25|Tag3|tag3|Tag4|tag4|Tag5|tag5|tag6|Tag6|Tag7|tag7|Tag8|tag8|Tag9|tag9");
            for(int i=0;i<26;i++)for(String name:List.of("Tag"+i,"tag"+i)){
                run(board,"scoreboard objectives remove "+name);names=names.removed(name);
            }
            for(String name:REMOVED){run(board,"scoreboard objectives remove "+name);names=names.removed(name);}
            check(names,board,"FOO|fOo|foo|Foo","fOo|foo|FOO|Foo");
            for(String name:READD){add(board,name);names=names.added(name);}
            check(names,board,"BAR|FOO|bar|Bar|fOo|foo|Foo","BAR|bar|Bar|fOo|foo|FOO|Foo");
            // Fail a write in a disposable fixture, then ensure the projection
            // comes back to the committed order rather than the failed add.
            var file=StockCommandFiles.directory(root).resolve("scoreboard.dat");
            byte[] saved=Files.readAllBytes(file);
            Files.delete(file);Files.createDirectory(file);
            var marker=Files.createFile(file.resolve("blocked"));
            int broadcasts=ACCESS.broadcasts;
            try {
                run(board,"scoreboard objectives add Rejected trigger");
                throw new AssertionError("save was not refused");
            }catch(IOException refused){}
            if(ACCESS.broadcasts!=broadcasts)throw new AssertionError("failed save published");
            check(names,board,"BAR|FOO|bar|Bar|fOo|foo|Foo","BAR|bar|Bar|fOo|foo|FOO|Foo");
            Files.delete(marker);Files.delete(file);Files.write(file,saved);
            board=StockScoreboardCommands.open(root);
            names=ObjectiveSuggestionNames.from(LOAD);
            check(names,board,"BAR|FOO|bar|Bar|fOo|foo|Foo","BAR|bar|Bar|fOo|foo|FOO|Foo");
            System.out.println("Five native owner orders, resize/shrink/readd/load and refused-save projection rollback passed");
        }finally{
            try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}
        }
    }
}
