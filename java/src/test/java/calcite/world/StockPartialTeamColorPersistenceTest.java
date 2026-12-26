package calcite.world;

import calcite.runtime.PreparedCohortService;
import calcite.runtime.StockScoreboardCommands;
import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayTeamPackets;
import calcite.wire.ScalarItemStacks;
import java.nio.file.*;
import java.util.*;
import java.util.zip.GZIPOutputStream;

/** Native PlayerTeam.Packed optional TeamColor, limited to already supported static teams. */
public final class StockPartialTeamColorPersistenceTest {
    private static final String FILE="data/minecraft/scoreboard.dat";
    private static final StringTag EXTRA=new StringTag("keep opaque root and payload");
    private static final class Access implements PreparedCohortService.CommandAccess{
        final List<byte[]> packets=new ArrayList<>();
        public boolean give(List<UUID> players,ScalarItemStacks.Stack item,int count){throw new AssertionError();}
        public void broadcast(List<byte[]> bodies){packets.addAll(bodies);}
    }
    private static CompoundTag team(String name,Tag color,String member){
        var fields=new LinkedHashMap<String,Tag>();
        fields.put("Name",new StringTag(name));
        fields.put("DisplayName",new StringTag(name));
        if(color!=null)fields.put("TeamColor",color);
        fields.put("Players",new ListTag(8,List.of(new StringTag(member))));
        return new CompoundTag(fields);
    }
    private static CompoundTag mixed(){
        // Native test/scoreboard.calx unread() includes mauve: it keeps the
        // team, omitting TeamColor. Here membership/policy is otherwise
        // valid, to isolate this optional presentation field.
        return new CompoundTag(Map.of("Teams",new ListTag(10,List.of(
                team("mauve",new StringTag("mauve"),"Alpha"),
                team("badtype",new IntTag(5),"Beta"),
                team("keeper",new StringTag("red"),"Gamma"))),
                "fixture:payload",EXTRA));
    }
    private static void write(Path path,CompoundTag data)throws Exception{
        var root=new CompoundTag(Map.of("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),
                "data",data,"fixture:root",EXTRA));
        try(var gzip=new GZIPOutputStream(Files.newOutputStream(path))){
            gzip.write(NbtCodec.writeNamed(new Named("partial team color",root)));
        }
    }
    private static void eq(Object want,Object got){
        if(!Objects.equals(want,got))throw new AssertionError("expected "+want+", got "+got);
    }
    private static void shown(StockScoreboardCommands board,PlayTeamPackets.Color keeper)throws Exception{
        var rows=new HashMap<String,PlayTeamPackets.Add>();
        for(var packet:board.joinSnapshot()){
            var row=PlayTeamPackets.decode(packet);
            if(!(row.action() instanceof PlayTeamPackets.Add add))throw new AssertionError("expected team Add");
            rows.put(row.name(),add);
            assert Arrays.equals(packet,row.encode());
        }
        eq(Set.of("mauve","badtype","keeper"),rows.keySet());
        eq(Optional.empty(),rows.get("mauve").parameters().color());
        eq(Optional.empty(),rows.get("badtype").parameters().color());
        eq(Optional.of(keeper),rows.get("keeper").parameters().color());
        eq(List.of("Alpha"),rows.get("mauve").players());
        eq(List.of("Beta"),rows.get("badtype").players());
        eq(List.of("Gamma"),rows.get("keeper").players());
        for(var t:rows.values()){
            assert t.parameters().options()==3;
            eq(PlayTeamPackets.Visibility.ALWAYS,t.parameters().visibility());
            eq(PlayTeamPackets.Collision.ALWAYS,t.parameters().collision());
        }
        eq(-1,board.locatorTeamColor("Alpha"));eq(-1,board.locatorTeamColor("Beta"));
    }
    private static void packed(Path file)throws Exception{
        var doc=WorldTimeFiles.document(WorldTimeFiles.Image.capture(file));
        eq("partial team color",doc.name());
        var root=(CompoundTag)doc.tag();eq(EXTRA,root.children().get("fixture:root"));
        var data=(CompoundTag)root.children().get("data");eq(EXTRA,data.children().get("fixture:payload"));
        var rows=(ListTag)data.children().get("Teams");
        var byName=new HashMap<String,Tag>();
        for(var row:rows.elements())byName.put(((StringTag)((CompoundTag)row).children().get("Name")).value(),row);
        eq(Map.of("mauve",team("mauve",null,"Alpha"),"badtype",team("badtype",null,"Beta"),
                "keeper",team("keeper",new StringTag("blue"),"Gamma")),byName);
    }
    private static void run(StockScoreboardCommands board,Access access,String command)throws Exception{
        assert board.execute(command,4,true,null,List.of(),access).isPresent();
    }
    private static void refuse(Path world,Path file,CompoundTag bad)throws Exception{
        write(file,new CompoundTag(Map.of("Teams",new ListTag(10,List.of(bad)))));
        var before=Files.readAllBytes(file);
        try(var owner=SavedWorldStart.open(world)){
            var board=StockScoreboardCommands.open(owner);var access=new Access();
            assert board.joinSnapshot().isEmpty();
            assert board.execute("team modify guarded color red",4,true,null,List.of(),access).isEmpty();
            assert access.packets.isEmpty()&&Arrays.equals(before,Files.readAllBytes(file));
        }
    }
    public static void main(String[] args)throws Exception{
        var scratch=Files.createTempDirectory("stock-team-color-partial");
        try{
            var world=Files.createDirectory(scratch.resolve("world"));var logs=Files.createDirectory(scratch.resolve("logs"));
            SavedWorldStartTest.setUp(world);var file=world.resolve(FILE);
            // Explicit non-default policy, unknown fields or malformed Players
            // still invalidate the old bounded owner. This is no policy expansion.
            var base=team("guarded",new StringTag("mauve"),"Guarded");
            for(var invalid:List.of(Map.entry("AllowFriendlyFire", (Tag)new ByteTag((byte)0)),
                    Map.entry("CollisionRule",(Tag)new StringTag("never")),
                    Map.entry("fixture:unknown",(Tag)EXTRA),
                    Map.entry("Players",(Tag)new IntTag(1)))){
                var fields=new LinkedHashMap<>(base.children());fields.put(invalid.getKey(),invalid.getValue());
                refuse(world,file,new CompoundTag(fields));
            }
            write(file,mixed());var before=Files.readAllBytes(file);byte[] after;
            try(var owner=SavedWorldStart.openWithRescueJournal(world,logs,"world",16L<<20)){
                var board=StockScoreboardCommands.open(owner);var access=new Access();
                shown(board,PlayTeamPackets.Color.RED);
                eq(0xff5555,board.locatorTeamColor("Gamma"));
                assert Arrays.equals(before,Files.readAllBytes(file));
                run(board,access,"team list");
                run(board,access,"team modify mauve color reset");
                assert access.packets.isEmpty()&&Arrays.equals(before,Files.readAllBytes(file));
                owner.rescueTick(86);
                run(board,access,"team modify keeper color blue");
                eq(1,access.packets.size());
                var packet=PlayTeamPackets.decode(access.packets.getFirst());
                eq("keeper",packet.name());
                eq(Optional.of(PlayTeamPackets.Color.BLUE),((PlayTeamPackets.Update)packet.action()).parameters().color());
                shown(board,PlayTeamPackets.Color.BLUE);eq(0x5555ff,board.locatorTeamColor("Gamma"));
                packed(file);
                after=Files.readAllBytes(file);
                var journal=RescueJournalFrames.read(Files.readAllBytes(logs.resolve("journal-1.bin")));
                assert journal.problem()==null&&journal.torn()==0&&journal.batches().size()==1;
                var batch=journal.batches().getFirst();assert batch.tick()==86&&batch.records().size()==1;
                var record=batch.records().getFirst();eq(FILE,record.key());
                assert Arrays.equals(after,record.payload());
            }
            Files.write(file,before);
            try(var owner=SavedWorldStart.openWithRescueJournal(world,logs,"world",16L<<20)){
                assert Arrays.equals(after,Files.readAllBytes(file));
                var board=StockScoreboardCommands.open(owner);
                shown(board,PlayTeamPackets.Color.BLUE);packed(file);
            }
            System.out.println("stock partial team color: native optional enum default, static sibling Add/Update, unchanged unsupported policy gates, exact durable journal and cold reopen");
        }finally{try(var paths=Files.walk(scratch)){for(var path:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(path);}}
    }
}
