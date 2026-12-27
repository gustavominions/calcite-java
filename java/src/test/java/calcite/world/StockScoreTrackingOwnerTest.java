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

/** Native create/set_display/remove packet order from the actual exclusive stock owner. */
public final class StockScoreTrackingOwnerTest {
    private static final int HOLDERS=1024;
    private static final String KEY="data/minecraft/scoreboard.dat";
    private static final String DISPLAY="commands.scoreboard.objectives.display.set",CLEAR="commands.scoreboard.objectives.display.cleared",
            ADD="commands.scoreboard.objectives.add.success",REMOVE="commands.scoreboard.objectives.remove.success";
    private static final class Access implements PreparedCohortService.CommandAccess {
        final List<byte[]> packets=new ArrayList<>();
        public boolean give(List<UUID> ids,ScalarItemStacks.Stack stack,int count){throw new AssertionError();}
        @Override public void broadcast(List<byte[]> packets){this.packets.addAll(packets);}
    }
    private static void eq(Object got,Object wanted){if(!Objects.equals(got,wanted))throw new AssertionError("values differ: "+got+" != "+wanted);}
    private static CompoundTag row(Object... pairs){
        var fields=new LinkedHashMap<String,Tag>();for(int i=0;i<pairs.length;i+=2)fields.put((String)pairs[i],(Tag)pairs[i+1]);return new CompoundTag(fields);
    }
    private static String h(int n){return "#h"+n;}
    private static CompoundTag fixture(){
        var objectives=new ArrayList<Tag>();var scores=new ArrayList<Tag>();
        for(String n:List.of("a","b","c","d"))objectives.add(row("Name",new StringTag(n),"DisplayName",new StringTag(n.toUpperCase(Locale.ROOT)),"CriteriaName",new StringTag("dummy")));
        for(int i=0;i<HOLDERS;i++)for(String o:List.of("a","b","c"))
            scores.add(i==42&&o.equals("c")?row("Name",new StringTag(h(i)),"Objective",new StringTag(o),"Score",new IntTag(i+1),
                    "display",new StringTag("styled"),"format",row("type",new StringTag("minecraft:blank"))):
                    row("Name",new StringTag(h(i)),"Objective",new StringTag(o),"Score",new IntTag(i+1)));
        // Deliberately non-protocol insertion order. Removing an objective
        // must nevertheless clear/stop slots in native protocol order.
        return row("Objectives",new ListTag(10,objectives),"PlayerScores",new ListTag(10,scores),
                "DisplaySlots",row("sidebar.team.red",new StringTag("b"),"below_name",new StringTag("b"),
                        "sidebar",new StringTag("a"),"list",new StringTag("a")));
    }
    private static SetObjective add(String objective){
        return new SetObjective(objective,new Add(new ObjectiveView(new StringTag(objective.toUpperCase(Locale.ROOT)),Render.INTEGER,Optional.empty())));
    }
    private static SetObjective remove(String objective){return new SetObjective(objective,Remove.INSTANCE);}
    private static SetDisplayObjective display(DisplaySlot slot,String objective){return new SetDisplayObjective(slot,Optional.ofNullable(objective));}
    private static SetScore score(String holder,String objective,int value){
        boolean styled=holder.equals(h(42))&&objective.equals("c");
        return new SetScore(holder,objective,value,styled?Optional.of(new StringTag("styled")):Optional.empty(),
                styled?Optional.of(Blank.INSTANCE):Optional.empty());
    }
    private static List<Packet> start(String objective,DisplaySlot slot,List<String> holderOrder,Packet prefix){
        var result=new ArrayList<Packet>();if(prefix!=null)result.add(prefix);
        result.add(add(objective));result.add(display(slot,objective));
        for(String holder:holderOrder)result.add(score(holder,objective,Integer.parseInt(holder.substring(2))+1));
        return result;
    }
    private static CompoundTag feedback(List<byte[]> replies)throws Exception{
        var tag=(CompoundTag)PlayChatPresentation.decodeSystem(replies.getFirst()).content();
        if(tag.children().get("extra") instanceof ListTag extra)tag=(CompoundTag)extra.elements().getFirst();
        return tag;
    }
    private static List<String> holderIterator(StockScoreboardCommands board,Access access)throws Exception{
        var tag=feedback(board.execute("scoreboard players list",2,true,null,List.of(),access).orElseThrow());
        Tag value=((ListTag)tag.children().get("with")).elements().get(1);
        var result=new ArrayList<>(StockScoreListingFixture.holderNames(value));
        // Native Scoreboard.holders reverses OpenHashMap's iterator;
        // scores_of uses the iterator itself.
        Collections.reverse(result);return result;
    }
    private static final class Runner {
        final StockScoreboardCommands board;
        final SavedWorldStart owner;
        final Path file;
        final Access access=new Access();final boolean candidate;
        int count,tick;long bytes;
        Runner(SavedWorldStart owner,Path file,boolean candidate)throws Exception{this.owner=owner;this.file=file;this.candidate=candidate;board=StockScoreboardCommands.open(owner);}
        void run(String command,String expectedKey,boolean change,List<? extends Packet> expected)throws Exception{
            byte[] before=Files.exists(file)?Files.readAllBytes(file):null;
            owner.rescueTick(++tick);
            var tag=feedback(board.execute(command,2,true,null,List.of(),access).orElseThrow(()->new AssertionError(command)));
            eq(tag.children().get("translate"),new StringTag(expectedKey));
            if(candidate){
                eq(access.packets.size(),expected.size());
                for(int i=0;i<expected.size();i++){
                    byte[] body=access.packets.get(i);
                    if(!Arrays.equals(body,expected.get(i).encode()))throw new AssertionError(command+" "+i+" "+PlayScoreboardPackets.decode(body)+" != "+expected.get(i));
                    eq(PlayScoreboardPackets.decode(body),expected.get(i));
                }
            }
            for(byte[] body:access.packets){count++;bytes+=body.length;}
            access.packets.clear();eq(!Arrays.equals(before,Files.exists(file)?Files.readAllBytes(file):null),change);
        }
    }
    private static void nativeCommands(Path temp,boolean candidate)throws Exception{
        Path root=Files.createDirectory(temp.resolve("native")),logs=Files.createDirectory(temp.resolve("native-logs"));
        SavedWorldStartTest.setUp(root);Path file=root.resolve(KEY);byte[] last;
        eq(HexFormat.of().formatHex(add("k").encode()),"6d016b000800014b0000");
        eq(HexFormat.of().formatHex(display(DisplaySlot.SIDEBAR,"k").encode()),"6501016b");
        eq(HexFormat.of().formatHex(score("Bot","k",0).encode()),"7103426f74016b000000");
        eq(HexFormat.of().formatHex(remove("k").encode()),"6d016b01");
        try(var owner=SavedWorldStart.openWithRescueJournal(root,logs,"world",8L<<20)){
            var r=new Runner(owner,file,candidate);
            // Exact source test/scoreboard.calx::commands shown/hidden
            // sequence, exercised through the real stock command owner.
            r.run("scoreboard objectives add k dummy \"K\"",ADD,true,List.of());
            r.run("scoreboard players set Bot k 0",candidate?"commands.scoreboard.players.set.success.multiple":"commands.scoreboard.players.set.success.single",true,List.of());
            r.run("scoreboard objectives setdisplay sidebar k",DISPLAY,true,List.of(add("k"),display(DisplaySlot.SIDEBAR,"k"),score("Bot","k",0)));
            r.run("scoreboard objectives setdisplay list k",DISPLAY,true,List.of(display(DisplaySlot.LIST,"k")));
            r.run("scoreboard players set Bot k 5","commands.scoreboard.players.set.success.single",true,List.of(score("Bot","k",5)));
            r.run("scoreboard players set Bot k 5","commands.scoreboard.players.set.success.single",false,List.of());
            r.run("scoreboard objectives setdisplay sidebar",CLEAR,true,List.of(display(DisplaySlot.SIDEBAR,null)));
            r.run("scoreboard objectives setdisplay list",CLEAR,true,List.of(remove("k")));
            r.run("scoreboard objectives setdisplay sidebar k",DISPLAY,true,List.of(add("k"),display(DisplaySlot.SIDEBAR,"k"),score("Bot","k",5)));
            r.run("scoreboard players reset Bot k","commands.scoreboard.players.reset.specific.single",true,List.of(new ResetScore("Bot",Optional.empty())));
            r.run("scoreboard players reset Bot k","commands.scoreboard.players.reset.specific.single",false,List.of());
            r.run("scoreboard players set #a k 0",candidate?"commands.scoreboard.players.set.success.multiple":"commands.scoreboard.players.set.success.single",true,List.of(score("#a","k",0)));
            r.run("scoreboard players set #b k 0",candidate?"commands.scoreboard.players.set.success.multiple":"commands.scoreboard.players.set.success.single",true,List.of(score("#b","k",0)));
            r.run("scoreboard objectives add t trigger \"T\"",ADD,true,List.of());
            r.run("scoreboard players enable #a t","commands.scoreboard.players.enable.success.single",true,List.of());
            r.run("scoreboard objectives remove k",REMOVE,true,List.of(remove("k")));
            var holderList=holderIterator(r.board,r.access);eq(new HashSet<>(holderList),Set.of("#a","#b"));
            eq(owner.scoreReader().score("#a","t"),OptionalInt.of(0));eq(owner.scoreReader().score("#b","k"),OptionalInt.empty());
            last=Files.readAllBytes(file);StockStorageLootJournalWitness.verifyKey(logs,file,KEY,14);if(candidate)eq(r.count,14);
        }
        try(var owner=SavedWorldStart.open(root)){
            eq(Arrays.equals(last,Files.readAllBytes(file)),true);
            eq(owner.scoreReader().score("#a","t"),OptionalInt.of(0));
        }
    }
    public static void main(String[] args)throws Exception{
        boolean candidate=args.length==0||!args[0].equals("baseline");
        var temp=Files.createTempDirectory("stock-score-tracking-owner");
        try{
            nativeCommands(temp,candidate);
            Path root=Files.createDirectory(temp.resolve("world")),logs=Files.createDirectory(temp.resolve("rescue"));
            SavedWorldStartTest.setUp(root);Path file=root.resolve(KEY);
            WorldTimeFiles.writeSavedData(WorldTimeFiles.Image.capture(file),fixture(),ignored->{});
            var digest=MessageDigest.getInstance("SHA-256");String seededDigest;byte[] finalBytes;int packets;long bytes;
            try(var owner=SavedWorldStart.openWithRescueJournal(root,logs,"world",32L<<20)){
                var r=new Runner(owner,file,candidate);var order=holderIterator(r.board,r.access);eq(order.size(),HOLDERS);
                r.run("scoreboard objectives setdisplay list a","commands.scoreboard.objectives.display.alreadySet",false,List.of());
                r.run("scoreboard objectives setdisplay list b",DISPLAY,true,List.of(display(DisplaySlot.LIST,"b"),display(DisplaySlot.LIST,"b")));digest.update(Files.readAllBytes(file));
                r.run("scoreboard objectives setdisplay sidebar c",DISPLAY,true,start("c",DisplaySlot.SIDEBAR,order,remove("a")));digest.update(Files.readAllBytes(file));
                r.run("scoreboard objectives setdisplay below_name c",DISPLAY,true,List.of(display(DisplaySlot.BELOW_NAME,"c"),display(DisplaySlot.BELOW_NAME,"c")));digest.update(Files.readAllBytes(file));
                // Old objective stays tracked. Native sends the slot before
                // Add, then again in getStartTrackingPackets.
                r.run("scoreboard objectives setdisplay sidebar.team.red d",DISPLAY,true,start("d",DisplaySlot.TEAM_RED,List.of(),display(DisplaySlot.TEAM_RED,"d")));digest.update(Files.readAllBytes(file));
                r.run("scoreboard objectives setdisplay list",CLEAR,true,List.of(remove("b")));digest.update(Files.readAllBytes(file));
                r.run("scoreboard objectives setdisplay sidebar",CLEAR,true,List.of(display(DisplaySlot.SIDEBAR,null)));digest.update(Files.readAllBytes(file));
                r.run("scoreboard objectives setdisplay below_name",CLEAR,true,List.of(remove("c")));digest.update(Files.readAllBytes(file));
                r.run("scoreboard objectives setdisplay sidebar a",DISPLAY,true,start("a",DisplaySlot.SIDEBAR,order,null));digest.update(Files.readAllBytes(file));
                r.run("scoreboard objectives setdisplay list a",DISPLAY,true,List.of(display(DisplaySlot.LIST,"a")));digest.update(Files.readAllBytes(file));
                r.run("scoreboard objectives setdisplay below_name a",DISPLAY,true,List.of(display(DisplaySlot.BELOW_NAME,"a")));digest.update(Files.readAllBytes(file));
                r.run("scoreboard objectives remove a",REMOVE,true,List.of(display(DisplaySlot.LIST,null),display(DisplaySlot.SIDEBAR,null),remove("a")));digest.update(Files.readAllBytes(file));
                r.run("scoreboard objectives remove b",REMOVE,true,List.of());digest.update(Files.readAllBytes(file));
                r.run("scoreboard objectives remove d",REMOVE,true,List.of(remove("d")));digest.update(Files.readAllBytes(file));
                seededDigest=HexFormat.of().formatHex(digest.digest());packets=r.count;bytes=r.bytes;
                eq(seededDigest,"f6a9200ba21a147b7c03e2394a494d327da40e3cc0688f8bc077fb47c640dd49");
                eq(packets,candidate?2069:13391);eq(bytes,candidate?26307L:170785L);
                // Fresh create keeps the existing Map.of row field order,
                // and is silent even while another objective is tracked.
                r.run("scoreboard objectives setdisplay list c",DISPLAY,true,start("c",DisplaySlot.LIST,order,null));
                r.run("scoreboard objectives add new dummy",ADD,true,List.of());
                r.run("scoreboard objectives remove new",REMOVE,true,List.of());
                r.run("scoreboard objectives setdisplay list c","commands.scoreboard.objectives.display.alreadySet",false,List.of());
                r.run("scoreboard objectives setdisplay sidebar c",DISPLAY,true,List.of(display(DisplaySlot.SIDEBAR,"c")));
                finalBytes=Files.readAllBytes(file);StockStorageLootJournalWitness.verifyKey(logs,file,KEY,17);
                eq(r.board.execute("scoreboard objectives setdisplay sidebar",1,true,null,List.of(),r.access).isPresent(),false);
                if(Files.getFileStore(file).supportsFileAttributeView("posix")){
                    var mode=Files.getPosixFilePermissions(file);
                    try{
                        Files.setPosixFilePermissions(file,Set.of(PosixFilePermission.OWNER_READ));
                        if(!Files.isWritable(file))for(String command:List.of("scoreboard objectives setdisplay sidebar","scoreboard objectives remove c")){
                            owner.rescueTick(++r.tick);
                            try{r.board.execute(command,2,true,null,List.of(),r.access);throw new AssertionError("readonly accepted");}
                            catch(IOException refused){}
                            eq(r.access.packets.size(),0);eq(Arrays.equals(finalBytes,Files.readAllBytes(file)),true);
                            eq(owner.scoreReader().score(h(42),"c"),OptionalInt.of(43));
                            var tracked=r.board.snapshot().stream().map(p->{try{return PlayScoreboardPackets.decode(p);}catch(IOException e){throw new AssertionError(e);}})
                                    .filter(p->p instanceof SetDisplayObjective).toList();
                            eq(new HashSet<>(tracked),Set.of(display(DisplaySlot.LIST,"c"),display(DisplaySlot.SIDEBAR,"c")));
                        }
                    }finally{Files.setPosixFilePermissions(file,mode);}
                }
            }
            try(var owner=SavedWorldStart.open(root)){
                eq(Arrays.equals(finalBytes,Files.readAllBytes(file)),true);
                var board=StockScoreboardCommands.open(owner);
                for(int i=0;i<HOLDERS;i++){
                    eq(owner.scoreReader().score(h(i),"a"),OptionalInt.empty());
                    eq(owner.scoreReader().score(h(i),"b"),OptionalInt.empty());
                    eq(owner.scoreReader().score(h(i),"c"),OptionalInt.of(i+1));
                }
                var shown=board.joinSnapshot().stream().map(p->{try{return PlayScoreboardPackets.decode(p);}catch(IOException e){throw new AssertionError(e);}})
                        .filter(p->p instanceof SetScore s&&s.holder().equals(h(42))).toList();
                eq(shown,List.of(score(h(42),"c",43)));
            }
            System.out.println("3072 initial scores, 14 seeded slot/objective commands, "+packets+" packet bodies / "+bytes+" bytes; 14 native fixture +17 exact journal records and cold; seeded physical SHA256 "+seededDigest);
        }finally{try(var walk=Files.walk(temp)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
