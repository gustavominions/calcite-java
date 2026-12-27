package calcite.world;

import calcite.runtime.PreparedCohortService;
import calcite.runtime.StockScoreboardCommands;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayScoreboardPackets.*;
import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermission;
import java.security.MessageDigest;
import java.util.*;

/** Native touch/set_value/score_changed through the real stock scoreboard owner. */
public final class StockScoreDeltaOwnerTest {
    private static final int HOLDERS=2048;
    private static final String KEY="data/minecraft/scoreboard.dat";
    private static final StringTag DISPLAY=new StringTag("Shown"),FORMAT_TEXT=new StringTag("x");
    private static final Fixed FORMAT=new Fixed(FORMAT_TEXT);
    private static final class Access implements PreparedCohortService.CommandAccess {
        final List<byte[]> packets=new ArrayList<>();
        public boolean give(List<UUID> ids,ScalarItemStacks.Stack stack,int count){throw new AssertionError();}
        @Override public void broadcast(List<byte[]> packets){this.packets.addAll(packets);}
    }
    private static CompoundTag row(Object... pairs){
        var fields=new LinkedHashMap<String,Tag>();for(int i=0;i<pairs.length;i+=2)fields.put((String)pairs[i],(Tag)pairs[i+1]);return new CompoundTag(fields);
    }
    private static String h(int n){return "#h"+n;}
    private static CompoundTag fixture(){
        var objectives=new ArrayList<Tag>();var scores=new ArrayList<Tag>();
        for(String o:List.of("points","other","hidden","readonly"))
            objectives.add(row("Name",new StringTag(o),"DisplayName",new StringTag(o),"CriteriaName",new StringTag(o.equals("readonly")?"health":"dummy")));
        for(int i=0;i<HOLDERS;i++)for(String o:List.of("points","other","hidden")){
            if(i==42&&o.equals("points"))
                scores.add(row("Name",new StringTag(h(i)),"Objective",new StringTag(o),"Score",new IntTag(i+1),
                        "display",DISPLAY,"format",row("type",new StringTag("minecraft:fixed"),"value",FORMAT_TEXT),"fixture",new IntTag(9)));
            else scores.add(row("Name",new StringTag(h(i)),"Objective",new StringTag(o),"Score",new IntTag(i+1)));
        }
        return row("Objectives",new ListTag(10,objectives),"PlayerScores",new ListTag(10,scores),
                "DisplaySlots",row("sidebar",new StringTag("points"),"below_name",new StringTag("points"),"list",new StringTag("other")));
    }
    private static void eq(Object got,Object wanted){if(!Objects.equals(got,wanted))throw new AssertionError("values differ: "+got+" != "+wanted);}
    private static SetScore score(String holder,String objective,int value){
        boolean styled=holder.equals(h(42))&&objective.equals("points");
        return new SetScore(holder,objective,value,styled?Optional.of(DISPLAY):Optional.empty(),
                styled?Optional.of(FORMAT):Optional.empty());
    }
    private static CompoundTag feedback(List<byte[]> replies)throws Exception{
        var tag=(CompoundTag)PlayChatPresentation.decodeSystem(replies.getFirst()).content();
        if(tag.children().get("extra") instanceof ListTag extra)tag=(CompoundTag)extra.elements().getFirst();
        return tag;
    }
    private static List<String> holderOrder(StockScoreboardCommands board,Access access)throws Exception{
        var tag=feedback(board.execute("scoreboard players list",2,true,null,List.of(),access).orElseThrow());
        Tag value=((ListTag)tag.children().get("with")).elements().get(1);
        return StockScoreListingFixture.holderNames(value);
    }
    private static final class Runner {
        final StockScoreboardCommands board;
        final SavedWorldStart owner;
        final Path file;
        final Access access=new Access();
        final boolean candidate;
        long bytes;int packets,tick;
        Runner(SavedWorldStart owner,Path file,boolean candidate)throws Exception{
            this.owner=owner;this.file=file;this.candidate=candidate;board=StockScoreboardCommands.open(owner);
        }
        void run(String command,String expectedKey,boolean change,List<SetScore> expected)throws Exception{
            byte[] before=Files.readAllBytes(file);
            owner.rescueTick(++tick);
            var tag=feedback(board.execute(command,2,true,null,List.of(),access).orElseThrow(()->new AssertionError(command)));
            eq(tag.children().get("translate"),new StringTag(expectedKey));
            if(candidate){
                eq(access.packets.size(),expected.size());
                for(int i=0;i<expected.size();i++){
                    var actual=access.packets.get(i);
                    eq(Arrays.equals(actual,expected.get(i).encode()),true);
                    eq(PlayScoreboardPackets.decode(actual),expected.get(i));
                }
            }
            for(var p:access.packets){packets++;bytes+=p.length;}
            access.packets.clear();
            eq(!Arrays.equals(before,Files.readAllBytes(file)),change);
        }
    }
    private static final String SET="commands.scoreboard.players.set.success.single",ADD="commands.scoreboard.players.add.success.single",
            REMOVE="commands.scoreboard.players.remove.success.single";
    public static void main(String[] args)throws Exception{
        boolean candidate=args.length==0||!args[0].equals("baseline");
        var temp=Files.createTempDirectory("stock-score-delta-owner");
        try{
            Path root=Files.createDirectory(temp.resolve("world")),logs=Files.createDirectory(temp.resolve("rescue"));
            SavedWorldStartTest.setUp(root);Path file=root.resolve(KEY);
            WorldTimeFiles.writeSavedData(WorldTimeFiles.Image.capture(file),fixture(),ignored->{});
            var trace=MessageDigest.getInstance("SHA-256");String seededDigest;byte[] finalBytes;
            int packets;long bytes;
            try(var owner=SavedWorldStart.openWithRescueJournal(root,logs,"world",32L<<20)){
                var r=new Runner(owner,file,candidate);var order=holderOrder(r.board,r.access);
                eq(order.size(),HOLDERS);
                // Score packet bodies transcribed from native ScoreSent
                // fields in protocol 779. The codec's byte sequence is
                // pinned independently of this owner.
                eq(HexFormat.of().formatHex(score(h(42),"points",45).encode()),"71042368343206706f696e74732d0108000553686f776e010208000178");
                eq(HexFormat.of().formatHex(score(h(17),"points",Integer.MAX_VALUE).encode()),"71042368313706706f696e7473ffffffff070000");
                r.run("scoreboard players set "+h(42)+" points 43",SET,false,List.of());
                r.run("scoreboard players add "+h(42)+" points 2",ADD,true,List.of(score(h(42),"points",45)));trace.update(Files.readAllBytes(file));
                r.run("scoreboard players remove "+h(42)+" points 5",REMOVE,true,List.of(score(h(42),"points",40)));trace.update(Files.readAllBytes(file));
                r.run("scoreboard players set "+h(17)+" points 2147483647",SET,true,List.of(score(h(17),"points",Integer.MAX_VALUE)));trace.update(Files.readAllBytes(file));
                r.run("scoreboard players add "+h(17)+" points 1",ADD,true,List.of(score(h(17),"points",Integer.MIN_VALUE)));trace.update(Files.readAllBytes(file));
                r.run("scoreboard players set "+h(8)+" hidden 99",SET,true,List.of());trace.update(Files.readAllBytes(file));
                r.run("scoreboard players set "+h(8)+" hidden 99",SET,false,List.of());
                r.run("scoreboard players set "+h(9)+" other 123",SET,true,List.of(score(h(9),"other",123)));trace.update(Files.readAllBytes(file));
                r.run("scoreboard players add * points 0","commands.scoreboard.players.add.success.multiple",false,List.of());
                var expected=order.stream().filter(n->!n.equals(h(0))).map(n->score(n,"points",1)).toList();
                r.run("scoreboard players set * points 1","commands.scoreboard.players.set.success.multiple",true,expected);trace.update(Files.readAllBytes(file));
                r.run("scoreboard players set * points 1","commands.scoreboard.players.set.success.multiple",false,List.of());
                seededDigest=HexFormat.of().formatHex(trace.digest());
                packets=r.packets;bytes=r.bytes;
                eq(seededDigest,"d9d8c2157f2f821715fdbe05904f443e9f3462abaa8eca4cbdae217faebfd2f4");
                eq(packets,candidate?2052:45133);
                eq(bytes,candidate?35864L:803538L);
                // Fresh zero is a real new score, even where numeric value
                // is zero; the following identical set is a no-op. The
                // native zero-set tracker counts no nonzero holders even
                // when a fresh physical score is made and shown.
                String zeroKey=candidate?"commands.scoreboard.players.set.success.multiple":SET;
                r.run("scoreboard players set #fresh points 0",zeroKey,true,List.of(score("#fresh","points",0)));
                r.run("scoreboard players set #fresh points 0",zeroKey,false,List.of());
                eq(owner.scoreReader().score("#fresh","points"),OptionalInt.of(0));
                eq(owner.scoreReader().score(h(42),"points"),OptionalInt.of(1));
                eq(owner.scoreReader().score(h(8),"hidden"),OptionalInt.of(99));
                eq(owner.scoreReader().score(h(9),"other"),OptionalInt.of(123));
                finalBytes=Files.readAllBytes(file);StockStorageLootJournalWitness.verifyKey(logs,file,KEY,8);
                eq(r.board.execute("scoreboard players set "+h(1)+" points 2",1,true,null,List.of(),r.access).isPresent(),false);
                r.board.execute("scoreboard players set "+h(1)+" readonly 2",2,true,null,List.of(),r.access).orElseThrow();
                eq(r.access.packets.size(),0);eq(Arrays.equals(finalBytes,Files.readAllBytes(file)),true);
                if(Files.getFileStore(file).supportsFileAttributeView("posix")){
                    var mode=Files.getPosixFilePermissions(file);
                    try{
                        Files.setPosixFilePermissions(file,Set.of(PosixFilePermission.OWNER_READ));
                        if(!Files.isWritable(file)){
                            owner.rescueTick(++r.tick);
                            try{r.board.execute("scoreboard players add "+h(42)+" points 7",2,true,null,List.of(),r.access);throw new AssertionError("readonly accepted");}catch(IOException refused){}
                            eq(owner.scoreReader().score(h(42),"points"),OptionalInt.of(1));
                            eq(r.access.packets.size(),0);eq(Arrays.equals(finalBytes,Files.readAllBytes(file)),true);
                        }
                    }finally{Files.setPosixFilePermissions(file,mode);}
                }
            }
            try(var owner=SavedWorldStart.open(root)){
                eq(Arrays.equals(finalBytes,Files.readAllBytes(file)),true);var r=new Runner(owner,file,candidate);
                for(int i=0;i<HOLDERS;i++)eq(owner.scoreReader().score(h(i),"points"),OptionalInt.of(1));
                eq(owner.scoreReader().score("#fresh","points"),OptionalInt.of(0));
                var shown=r.board.joinSnapshot().stream().map(p->{try{return PlayScoreboardPackets.decode(p);}catch(IOException e){throw new AssertionError(e);}})
                        .filter(p->p instanceof SetScore s&&s.holder().equals(h(42))&&s.objective().equals("points")).toList();
                eq(shown,List.of(score(h(42),"points",1)));
            }
            System.out.println("6144 initial score rows, 11 seeded commands, "+packets+" packet bodies / "+bytes+" bytes before fresh; 8 exact journal records incl fresh zero and cold; seeded physical SHA256 "+seededDigest);
        }finally{try(var walk=Files.walk(temp)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
