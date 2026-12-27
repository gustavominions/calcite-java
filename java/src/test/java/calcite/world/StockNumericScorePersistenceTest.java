package calcite.world;

import calcite.runtime.PreparedCohortService;
import calcite.runtime.StockScoreboardCommands;
import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayScoreboardPackets;
import calcite.wire.ScalarItemStacks;
import java.nio.file.*;
import java.util.*;
import java.util.zip.GZIPOutputStream;

/** Native Score.Packed Codec.INT (world/scoreboard.calx), actual stock scoreboard owner. */
public final class StockNumericScorePersistenceTest {
    private static final String FILE="data/minecraft/scoreboard.dat";
    private static final StringTag EXTRA=new StringTag("preserve opaque fields");
    private record Vector(String name,Tag score,int expected){}
    private static final List<Vector> VECTORS=List.of(
            new Vector("byte",new ByteTag((byte)-7),-7),
            new Vector("short",new ShortTag((short)-300),-300),
            new Vector("int",new IntTag(-5),-5),
            new Vector("long",new LongTag(0x1_0000_0007L),7),
            new Vector("longNegative",new LongTag(-0x1_0000_0007L),-7),
            new Vector("frac",new FloatTag(-1.9f),-1),
            new Vector("double",new DoubleTag(-2.9d),-2),
            new Vector("nan",new FloatTag(Float.NaN),0),
            new Vector("positive",new DoubleTag(Double.POSITIVE_INFINITY),Integer.MAX_VALUE),
            new Vector("negative",new DoubleTag(Double.NEGATIVE_INFINITY),Integer.MIN_VALUE),
            new Vector("bad",new StringTag("not a number"),0),
            new Vector("zero",new IntTag(0),0),
            new Vector("absent",null,0));
    private static final class Access implements PreparedCohortService.CommandAccess{
        final List<byte[]> packets=new ArrayList<>();
        public boolean give(List<UUID> players,ScalarItemStacks.Stack item,int count){throw new AssertionError();}
        public void broadcast(List<byte[]> bodies){packets.addAll(bodies);}
    }
    private static CompoundTag input(){
        var objective=new CompoundTag(Map.of("Name",new StringTag("points"),"DisplayName",new StringTag("Points")));
        var rows=new ArrayList<Tag>();
        for(var vector:VECTORS){
            var fields=new LinkedHashMap<String,Tag>();
            fields.put("Name",new StringTag(vector.name()));fields.put("Objective",new StringTag("points"));
            fields.put("fixture:score",EXTRA);
            if(vector.score()!=null)fields.put("Score",vector.score());
            rows.add(new CompoundTag(fields));
        }
        return new CompoundTag(Map.of("Objectives",new ListTag(10,List.of(objective)),
                "PlayerScores",new ListTag(10,rows),"DisplaySlots",new CompoundTag(Map.of("sidebar",new StringTag("points"))),
                "fixture:payload",EXTRA));
    }
    private static void write(Path file)throws Exception{
        var root=new CompoundTag(Map.of("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),"data",input(),"fixture:root",EXTRA));
        try(var zip=new GZIPOutputStream(Files.newOutputStream(file))){
            zip.write(NbtCodec.writeNamed(new Named("numeric scoreboard",root)));
        }
    }
    private static void eq(Object want,Object got){
        if(!Objects.equals(want,got))throw new AssertionError("expected "+want+", got "+got);
    }
    private static void values(List<byte[]> packets,int frac)throws Exception{
        var values=new HashMap<String,Integer>();
        for(byte[] packet:packets)if(PlayScoreboardPackets.decode(packet) instanceof PlayScoreboardPackets.SetScore row&&row.objective().equals("points"))
            values.put(row.holder(),row.score());
        var expected=new HashMap<String,Integer>();
        for(var row:VECTORS)expected.put(row.name(),row.name().equals("frac")?frac:row.expected());
        eq(expected,values);
    }
    private static void packed(Path file,int frac)throws Exception{
        var doc=WorldTimeFiles.document(WorldTimeFiles.Image.capture(file));
        eq("numeric scoreboard",doc.name());
        var root=(CompoundTag)doc.tag();eq(EXTRA,root.children().get("fixture:root"));
        var data=(CompoundTag)root.children().get("data");eq(EXTRA,data.children().get("fixture:payload"));
        var rows=(ListTag)data.children().get("PlayerScores");
        var byName=new HashMap<String,CompoundTag>();
        for(var val:rows.elements()){
            var row=(CompoundTag)val;byName.put(((StringTag)row.children().get("Name")).value(),row);
        }
        eq(VECTORS.size(),byName.size());
        for(var vector:VECTORS){
            var row=byName.get(vector.name());eq(EXTRA,row.children().get("fixture:score"));
            int value=vector.name().equals("frac")?frac:vector.expected();
            eq(value==0?null:new IntTag(value),row.children().get("Score"));
        }
    }
    private static void run(StockScoreboardCommands owner,Access access,String command)throws Exception{
        assert owner.execute(command,4,true,null,List.of(),access).isPresent();
    }
    public static void main(String[] args)throws Exception{
        var scratch=Files.createTempDirectory("stock-numeric-score");
        try{
            var world=Files.createDirectory(scratch.resolve("world"));
            var logs=Files.createDirectory(scratch.resolve("logs"));
            SavedWorldStartTest.setUp(world);
            var file=world.resolve(FILE);write(file);
            byte[] before=Files.readAllBytes(file),after;
            try(var owner=SavedWorldStart.openWithRescueJournal(world,logs,"world",16L<<20)){
                var score=StockScoreboardCommands.open(owner);
                values(score.snapshot(),-1);
                assert Arrays.equals(before,Files.readAllBytes(file));
                var access=new Access();
                // A value-equivalent command must not replace the captured
                // raw score rows or force a rescue publication.
                run(score,access,"scoreboard players set int points -5");
                assert Arrays.equals(before,Files.readAllBytes(file));
                eq(0,access.packets.size()); // native unchanged value sends nothing
                owner.rescueTick(84);
                run(score,access,"scoreboard players add frac points 2");
                values(score.snapshot(),1);
                // Native score_changed sends just the changed tracked row;
                // it does not remove/re-add objectives and unrelated scores.
                eq(1,access.packets.size());
                eq(new PlayScoreboardPackets.SetScore("frac","points",1,Optional.empty(),Optional.empty()),
                        PlayScoreboardPackets.decode(access.packets.getFirst()));
                packed(file,1);
                after=Files.readAllBytes(file);
                var report=RescueJournalFrames.read(Files.readAllBytes(logs.resolve("journal-1.bin")));
                assert report.problem()==null&&report.torn()==0&&report.batches().size()==1;
                var batch=report.batches().getFirst();assert batch.tick()==84&&batch.records().size()==1;
                var record=batch.records().getFirst();eq(FILE,record.key());
                assert Arrays.equals(after,record.payload());
            }
            Files.write(file,before);
            try(var owner=SavedWorldStart.openWithRescueJournal(world,logs,"world",16L<<20)){
                assert Arrays.equals(after,Files.readAllBytes(file));
                var score=StockScoreboardCommands.open(owner);values(score.snapshot(),1);
                packed(file,1);
                // Newly saved zero uses the native default omission too.
                var access=new Access();owner.rescueTick(85);
                run(score,access,"scoreboard players remove frac points 1");
                values(score.snapshot(),0);packed(file,0);
            }
            System.out.println("stock numeric scoreboard: 13 native number_int/default vectors, actual packet values, changed-only canonical score + exact journal and cold replay");
        }finally{try(var paths=Files.walk(scratch)){for(var path:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(path);}}
    }
}
