package calcite.world;

import calcite.game.AuthoritativeMovement;
import calcite.game.Vec3;
import calcite.runtime.PreparedCohortService;
import calcite.runtime.StockScoreboardCommands;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayChatPresentation;
import calcite.wire.ScalarItemStacks;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;

/** Exact committed fixed-holder score lens semantics, including stale durable write refusal. */
public final class StockFixedScoreLensFenceTest {
    private static final String KEY="data/minecraft/scoreboard.dat";
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static final PreparedCohortService.Player SOURCE=source();
    private static PreparedCohortService.Player source(){
        var pos=new Vec3(0,64,0);var zero=new Vec3(0,0,0);
        var physics=new AuthoritativeMovement.Physics(pos,zero,true,false,false,false,null,false);
        var motion=new AuthoritativeMovement.Snapshot(physics,new AuthoritativeMovement.Angles(0,0),
                AuthoritativeMovement.Profile.SURVIVAL,pos,pos,zero,0,0,0,false,0,true,false);
        return new PreparedCohortService.Player(new UUID(0,1),"Peer",1,"minecraft:overworld",motion);
    }
    private static final PreparedCohortService.CommandAccess ACCESS=new PreparedCohortService.CommandAccess(){
        public boolean give(List<UUID> ids,ScalarItemStacks.Stack stack,int count){throw new AssertionError();}
        @Override public void broadcast(List<byte[]> packets){}
    };
    private static CompoundTag score(String holder,String objective,Tag tag){
        var fields=new LinkedHashMap<String,Tag>();
        fields.put("Name",new StringTag(holder));fields.put("Objective",new StringTag(objective));
        if(tag!=null)fields.put("Score",tag);
        return new CompoundTag(fields);
    }
    private static CompoundTag saved(Path file)throws Exception{
        var root=(CompoundTag)WorldTimeFiles.document(WorldTimeFiles.Image.capture(file)).tag();
        return (CompoundTag)root.children().get("data");
    }
    private static CompoundTag fixture(){
        var objective=new CompoundTag(Map.of("Name",new StringTag("o"),"CriteriaName",new StringTag("dummy"),"DisplayName",new StringTag("o")));
        var rows=List.<Tag>of(score("#b","o",new ByteTag((byte)-7)),score("#s","o",new ShortTag((short)32000)),
                score("#i","o",new IntTag(-123)),score("#l","o",new LongTag(4294967298L)),
                score("#f","o",new FloatTag(-1.75f)),score("#d","o",new DoubleTag(Double.NaN)),
                score("#z","o",null),score("#bad","o",new StringTag("no")),
                score("#dup","o",new IntTag(1)),score("#dup","o",new IntTag(9)),
                score("#orphan","missing",new IntTag(99)));
        var fields=new LinkedHashMap<String,Tag>();fields.put("Objectives",new ListTag(10,List.of(objective)));
        fields.put("PlayerScores",new ListTag(10,rows));fields.put("DisplaySlots",new CompoundTag(Map.of()));
        return new CompoundTag(fields);
    }
    private static void scoreFeedback(StockScoreboardCommands board,String holder,int expected)throws Exception{
        var replies=board.execute("scoreboard players get "+holder+" o",4,true,SOURCE,List.of(SOURCE),ACCESS).orElseThrow();
        var tag=(CompoundTag)PlayChatPresentation.decodeSystem(replies.getFirst()).content();
        eq(tag.children().get("translate"),new StringTag("commands.scoreboard.players.get.success"));
        Tag value=((ListTag)tag.children().get("with")).elements().get(1);
        if(value instanceof CompoundTag wrapper)value=wrapper.children().get("");
        eq(value,new IntTag(expected));
    }
    private static void values(SavedWorldStart.ScoreReader lens,StockScoreboardCommands board,Map<String,Integer> expected)throws Exception{
        for(var row:expected.entrySet()){
            eq(lens.score(row.getKey(),"o"),OptionalInt.of(row.getValue()));
            scoreFeedback(board,row.getKey(),row.getValue());
        }
        eq(lens.score("#orphan","missing"),OptionalInt.empty());
        eq(lens.score("#absent","o"),OptionalInt.empty());
    }
    public static void main(String[] args)throws Exception{
        var tmp=Files.createTempDirectory("stock-fixed-score-lens-fence");
        try{
            var world=Files.createDirectory(tmp.resolve("world"));SavedWorldStartTest.setUp(world);
            var logs=Files.createDirectory(tmp.resolve("rescue"));Path file=world.resolve(KEY);
            WorldTimeFiles.writeSavedData(WorldTimeFiles.Image.capture(file),fixture(),ignored->{});
            var expected=new LinkedHashMap<String,Integer>();
            expected.put("#b",-7);expected.put("#s",32000);expected.put("#i",-123);expected.put("#l",2);
            expected.put("#f",-1);expected.put("#d",0);expected.put("#z",0);expected.put("#bad",0);expected.put("#dup",9);
            SavedWorldStart.ScoreReader expired;
            try(var owner=SavedWorldStart.openWithRescueJournal(world,logs,"world",8L<<20)){
                var lens=owner.scoreReader();expired=lens;
                eq(lens.score("#i","o"),OptionalInt.of(-123)); // before command owner construction
                var board=StockScoreboardCommands.open(owner);
                byte[] before=Files.readAllBytes(file);values(lens,board,expected);
                eq(Arrays.equals(before,Files.readAllBytes(file)),true);
                owner.rescueTick(1);
                eq(board.execute("scoreboard players set #i o 7",4,true,SOURCE,List.of(SOURCE),ACCESS).isPresent(),true);
                expected.put("#i",7);values(lens,board,expected);
                var report=RescueJournalFrames.read(Files.readAllBytes(logs.resolve("journal-1.bin")));
                eq(report.problem(),null);eq(report.torn(),0);eq(report.batches().size(),1);
                eq(Arrays.equals(report.batches().getFirst().records().getFirst().payload(),Files.readAllBytes(file)),true);
                // An actual external stale-image difference leaves the
                // committed lookup and command state intact after refusal.
                var data=saved(file);var fields=new LinkedHashMap<>(data.children());
                var rows=new ArrayList<Tag>(((ListTag)fields.get("PlayerScores")).elements());
                for(int i=0;i<rows.size();i++){
                    var row=(CompoundTag)rows.get(i);
                    if(new StringTag("#i").equals(row.children().get("Name"))){
                        var changed=new LinkedHashMap<>(row.children());changed.put("Score",new IntTag(123));
                        rows.set(i,new CompoundTag(changed));
                    }
                }
                fields.put("PlayerScores",new ListTag(10,rows));
                WorldTimeFiles.writeSavedData(WorldTimeFiles.Image.capture(file),new CompoundTag(fields),ignored->{});
                byte[] external=Files.readAllBytes(file);
                owner.rescueTick(2);
                try{
                    board.execute("scoreboard players set #i o 99",4,true,SOURCE,List.of(SOURCE),ACCESS);
                    throw new AssertionError("stale score write accepted");
                }catch(IOException refused){}
                eq(Arrays.equals(external,Files.readAllBytes(file)),true);
                values(lens,board,expected);
                eq(RescueJournalFrames.read(Files.readAllBytes(logs.resolve("journal-1.bin"))).batches().size(),1);
            }
            try{expired.score("#i","o");throw new AssertionError("retired reader used");}
            catch(IOException|IllegalStateException refused){}
            try(var owner=SavedWorldStart.open(world)){
                var lens=owner.scoreReader();var board=StockScoreboardCommands.open(owner);
                expected.put("#i",123);values(lens,board,expected);
            }
            System.out.println("9 exact typed/duplicate fixed-holder score rows; actual committed index refresh, stale-write rollback, retired owner and cold external image");
        }finally{
            try(var files=Files.walk(tmp)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}
        }
    }
}
