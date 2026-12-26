package calcite.world;
import calcite.runtime.PreparedCohortService;
import calcite.runtime.StockScoreboardCommands;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

public final class StockTeamSuggestionsOwnerTest {
    static final String HASH="347ed5852aa5e0d9fe690c8ce18fb9f7094ddc3f396ec76f61d7d353e1e88b05";
    static final String KEY="data/minecraft/scoreboard.dat";
    static final String[] NAMES={"red","Red","RED","blue","Blue","dark_blue","dark.red","Alpha","team_alpha","team.alpha",
        "t01","t02","t03","t04","t05","t06","t07","t08","t09","t10"};
    record Row(String prefix,String typed){}
    static final List<Row> ROWS=List.of(
        new Row("/team list ",""),new Row("/team list ","red"),new Row("/team list ","RED"),
        new Row("/team remove ","b"),new Row("/team empty ","blue"),new Row("/team join ","alpha"),
        new Row("/team modify ","team."),new Row("/team join ","unknown"),new Row("/team list ","0"),
        new Row("team remove ","BL"),new Row("/execute as \"あ\" run team modify ","r"),
        new Row("/team modify red color ",""),new Row("/team modify red color ","r"),
        new Row("/team modify red color ","red"),new Row("/team modify red color ","RED"),
        new Row("/team modify red color ","dark_"),new Row("/team modify red color ","reset"),
        new Row("/team modify red color ","re"),new Row("/team modify red color ","RESET"),new Row("/team modify red color ","x")
    );
    static final class Access implements PreparedCohortService.CommandAccess{
        int packets;
        public boolean give(List<UUID> ids,ScalarItemStacks.Stack item,int count){throw new AssertionError();}
        public void broadcast(List<byte[]> bodies){packets+=bodies.size();}
    }
    static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    static void run(StockScoreboardCommands board,String command,String key,Access access)throws Exception{
        var result=board.execute(command,2,true,null,List.of(),access).orElseThrow();
        var tag=(CompoundTag)PlayChatPresentation.decodeSystem(result.getFirst()).content();
        if(tag.children().get("extra") instanceof ListTag extra)tag=(CompoundTag)extra.elements().getFirst();
        eq(tag.children().get("translate"),new StringTag(key));
    }
    static void emit(StockScoreboardCommands board,Row row,StringBuilder trace)throws Exception{
        var request=new PlayCommandSuggestions.Request(18,row.prefix()+row.typed());
        var reply=board.suggestions(null,request,2);
        if(!reply.suggestions().isEmpty()){eq(reply.start(),row.prefix().length());eq(reply.length(),row.typed().length());}
        trace.append(reply.start()+":"+(reply.start()+reply.length())+":"+String.join("|",reply.suggestions())+"\n");
        var packet=new PacketReader(reply.encode());
        eq(packet.varInt(),PlayCommandSuggestions.RESPONSE);eq(packet.varInt(),18);
        eq(packet.varInt(),reply.start());eq(packet.varInt(),reply.length());eq(packet.varInt(),reply.suggestions().size());
        for(var name:reply.suggestions()){eq(packet.string(32767),name);eq(packet.bool(),false);}
        packet.finish();
    }
    static void stage(StockScoreboardCommands board,Path file,StringBuilder trace)throws Exception{
        byte[] before=Files.readAllBytes(file);
        for(var row:ROWS)emit(board,row,trace);
        for(int permission:List.of(0,1,5))for(var row:ROWS){
            var request=new PlayCommandSuggestions.Request(21,row.prefix()+row.typed());
            eq(board.suggestions(null,request,permission).suggestions(),List.of());
        }
        for(String input:List.of("/team add ","/team leave ","/team modify red friendlyFire ","/team modify red collisionRule ","/say team list "))
            eq(board.suggestions(null,new PlayCommandSuggestions.Request(22,input),2).suggestions(),List.of());
        if(!Arrays.equals(before,Files.readAllBytes(file)))throw new AssertionError("suggestion wrote scoreboard");
    }
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("team-suggestions");var trace=new StringBuilder();var access=new Access();
        try{
            Path world=Files.createDirectory(root.resolve("world"));Path logs=Files.createDirectory(root.resolve("logs"));
            SavedWorldStartTest.setUp(world);Path file=world.resolve(KEY);
            try(var save=SavedWorldStart.openWithRescueJournal(world,logs,"world",16L<<20)){
                var board=StockScoreboardCommands.open(save);
                emit(board,new Row("/team list ",""),trace);
                for(String n:NAMES)run(board,"team add "+n,"commands.team.add.success",access);
                stage(board,file,trace);
                run(board,"team remove Red","commands.team.remove.success",access);
                run(board,"team add Green","commands.team.add.success",access);
                stage(board,file,trace);
            }
            try(var reopened=SavedWorldStart.openWithRescueJournal(world,logs,"world",16L<<20)){
                var board=StockScoreboardCommands.open(reopened);stage(board,file,trace);
                run(board,"team modify red color blue","commands.team.option.color.success",access);
            }
            if(access.packets==0)throw new AssertionError("no real team owner packets");
        }finally{try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        if(args.length==1&&args[0].equals("--witness"))System.out.print(trace);
        eq(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(trace.toString().getBytes(StandardCharsets.US_ASCII))),HASH);
        if(args.length==0)System.out.println("61 native team completion rows exact; real journaled add/remove/reopen and color command: "+HASH);
    }
}
