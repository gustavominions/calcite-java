package calcite.world;

import calcite.game.AuthoritativeMovement;
import calcite.game.Vec3;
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

/** Native reset_all/reset_one/unlock packets on the existing physical scoreboard owner. */
public final class StockScoreResetUnlockOwnerTest {
    private static final int HOLDERS=512;
    private static final String KEY="data/minecraft/scoreboard.dat";
    private static final PreparedCohortService.Player ALICE=player("Alice",1),BOB=player("Bob",2);
    private static final List<PreparedCohortService.Player> PLAYERS=List.of(ALICE,BOB);
    private static PreparedCohortService.Player player(String name,int id){
        var pos=new Vec3(id,64,0);var zero=new Vec3(0,0,0);
        var physics=new AuthoritativeMovement.Physics(pos,zero,true,false,false,false,null,false);
        var motion=new AuthoritativeMovement.Snapshot(physics,new AuthoritativeMovement.Angles(0,0),
                AuthoritativeMovement.Profile.SURVIVAL,pos,pos,zero,0,0,0,false,0,true,false);
        return new PreparedCohortService.Player(new UUID(0,id),name,id,"minecraft:overworld",motion).withSelectorOrder(id,id);
    }
    private static final class Access implements PreparedCohortService.CommandAccess {
        final List<byte[]> packets=new ArrayList<>();
        public boolean give(List<UUID> ids,ScalarItemStacks.Stack stack,int count){throw new AssertionError();}
        @Override public void broadcast(List<byte[]> packets){this.packets.addAll(packets);}
    }
    private static CompoundTag row(Object... pairs){
        var fields=new LinkedHashMap<String,Tag>();for(int i=0;i<pairs.length;i+=2)fields.put((String)pairs[i],(Tag)pairs[i+1]);return new CompoundTag(fields);
    }
    private static String h(int n){return "#h"+n;}
    private static CompoundTag scoreRow(String holder,String objective,int score,boolean locked){
        return locked?row("Name",new StringTag(holder),"Objective",new StringTag(objective),"Score",new IntTag(score),"Locked",new ByteTag((byte)1)):
                row("Name",new StringTag(holder),"Objective",new StringTag(objective),"Score",new IntTag(score));
    }
    private static CompoundTag fixture(){
        var objectives=new ArrayList<Tag>();var scores=new ArrayList<Tag>();
        for(String o:List.of("points","other","hidden","quest","hiddenquest","legacy"))
            objectives.add(row("Name",new StringTag(o),"DisplayName",new StringTag(o),
                    "CriteriaName",new StringTag(o.endsWith("quest")?"trigger":"dummy")));
        for(int i=0;i<HOLDERS;i++)for(String o:List.of("points","other","hidden","quest"))
            scores.add(scoreRow(h(i),o,i+1,i==1&&o.equals("quest")));
        scores.add(scoreRow("#onlyhidden","hidden",7,false));scores.add(scoreRow("#onlypoints","points",7,false));
        scores.add(scoreRow("#locked","quest",9,true));scores.add(scoreRow("#hiddenlocked","hiddenquest",4,true));
        scores.add(scoreRow("#rollback","quest",11,true));scores.add(scoreRow("Alice","quest",3,false));scores.add(scoreRow("Bob","quest",4,true));
        scores.add(scoreRow("#legacy","legacy",1,false));
        return row("Objectives",new ListTag(10,objectives),"PlayerScores",new ListTag(10,scores),
                "DisplaySlots",row("sidebar",new StringTag("points"),"list",new StringTag("other"),"below_name",new StringTag("quest")));
    }
    private static void eq(Object got,Object wanted){if(!Objects.equals(got,wanted))throw new AssertionError("values differ: "+got+" != "+wanted);}
    private static ResetScore reset(String holder,String objective){return new ResetScore(holder,Optional.ofNullable(objective));}
    private static SetScore fresh(String holder,String objective){return new SetScore(holder,objective,0,Optional.empty(),Optional.empty());}
    private static CompoundTag feedback(List<byte[]> replies)throws Exception{
        var tag=(CompoundTag)PlayChatPresentation.decodeSystem(replies.getFirst()).content();
        if(tag.children().get("extra") instanceof ListTag extra)tag=(CompoundTag)extra.elements().getFirst();
        return tag;
    }
    private static Tag argument(CompoundTag tag,int i){
        Tag v=((ListTag)tag.children().get("with")).elements().get(i);
        return v instanceof CompoundTag wrapper&&wrapper.children().containsKey("")?wrapper.children().get(""):v;
    }
    private static List<String> holderOrder(StockScoreboardCommands board,Access access)throws Exception{
        var tag=feedback(board.execute("scoreboard players list",2,true,ALICE,PLAYERS,access).orElseThrow());
        return StockScoreListingFixture.holderNames(((ListTag)tag.children().get("with")).elements().get(1));
    }
    private static CompoundTag row(Path file,String holder,String objective)throws Exception{
        var root=(CompoundTag)WorldTimeFiles.document(WorldTimeFiles.Image.capture(file)).tag();
        var data=(CompoundTag)root.children().get("data");
        for(Tag t:((ListTag)data.children().get("PlayerScores")).elements()){
            var record=(CompoundTag)t;
            if(new StringTag(holder).equals(record.children().get("Name"))&&new StringTag(objective).equals(record.children().get("Objective")))return record;
        }
        return null;
    }
    private static final class Runner {
        final StockScoreboardCommands board;
        final SavedWorldStart owner;
        final Path file;
        final Access access=new Access();final boolean candidate;
        int count,tick;long bytes;
        Runner(SavedWorldStart owner,Path file,boolean candidate)throws Exception{this.owner=owner;this.file=file;this.candidate=candidate;board=StockScoreboardCommands.open(owner);}
        CompoundTag run(String command,String expectedKey,boolean change,List<? extends Packet> expected)throws Exception{
            byte[] before=Files.readAllBytes(file);owner.rescueTick(++tick);
            var tag=feedback(board.execute(command,2,true,ALICE,PLAYERS,access).orElseThrow(()->new AssertionError(command)));
            eq(tag.children().get("translate"),new StringTag(expectedKey));
            if(candidate&&expected!=null){
                eq(access.packets.size(),expected.size());
                for(int i=0;i<expected.size();i++){
                    byte[] body=access.packets.get(i);eq(Arrays.equals(body,expected.get(i).encode()),true);
                    eq(PlayScoreboardPackets.decode(body),expected.get(i));
                }
            }
            for(byte[] body:access.packets){count++;bytes+=body.length;}
            access.packets.clear();eq(!Arrays.equals(before,Files.readAllBytes(file)),change);
            return tag;
        }
    }
    private static final String ONE="commands.scoreboard.players.reset.specific.single",ALL="commands.scoreboard.players.reset.all.single",
            ENABLE="commands.scoreboard.players.enable.success.single",ENABLED="commands.scoreboard.players.enable.failed";
    public static void main(String[] args)throws Exception{
        boolean candidate=args.length==0||!args[0].equals("baseline");
        var temp=Files.createTempDirectory("stock-score-reset-unlock");
        try{
            Path root=Files.createDirectory(temp.resolve("world")),logs=Files.createDirectory(temp.resolve("rescue"));
            SavedWorldStartTest.setUp(root);Path file=root.resolve(KEY);
            WorldTimeFiles.writeSavedData(WorldTimeFiles.Image.capture(file),fixture(),ignored->{});
            var digest=MessageDigest.getInstance("SHA-256");String seededDigest;int packets;long bytes;
            byte[] finalBytes;
            try(var owner=SavedWorldStart.openWithRescueJournal(root,logs,"world",32L<<20)){
                var r=new Runner(owner,file,candidate);
                eq(HexFormat.of().formatHex(reset(h(42),"points").encode()),"5104236834320106706f696e7473");
                eq(HexFormat.of().formatHex(reset(h(17),null).encode()),"51042368313700");
                eq(HexFormat.of().formatHex(fresh("#freshq","quest").encode()),"710723667265736871057175657374000000");
                r.run("scoreboard players reset "+h(42)+" points",ONE,true,List.of(reset(h(42),"points")));digest.update(Files.readAllBytes(file));
                r.run("scoreboard players reset "+h(42)+" points",ONE,false,List.of());
                r.run("scoreboard players reset "+h(42)+" hidden",ONE,true,List.of());digest.update(Files.readAllBytes(file));
                // Even a sole untracked score resets all for that holder
                // when some other objective is shown globally.
                r.run("scoreboard players reset #onlyhidden hidden",ONE,true,List.of(reset("#onlyhidden",null)));digest.update(Files.readAllBytes(file));
                r.run("scoreboard players reset #onlypoints points",ONE,true,List.of(reset("#onlypoints",null)));digest.update(Files.readAllBytes(file));
                r.run("scoreboard players reset "+h(17),ALL,true,List.of(reset(h(17),null)));digest.update(Files.readAllBytes(file));
                r.run("scoreboard players reset #absent",ALL,false,List.of());
                r.run("scoreboard players enable #locked quest",ENABLE,true,List.of());digest.update(Files.readAllBytes(file));
                eq(row(file,"#locked","quest").children().containsKey("Locked"),false);
                r.run("scoreboard players enable #locked quest",ENABLED,false,List.of());
                r.run("scoreboard players enable #hiddenlocked hiddenquest",ENABLE,true,List.of());digest.update(Files.readAllBytes(file));
                var one=r.run("scoreboard players enable @a quest",ENABLE,true,List.of());digest.update(Files.readAllBytes(file));
                // Native count-single feedback refers to the one changed
                // holder, not an already unlocked first holder.
                if(candidate)eq(argument(one,1),row("text",new StringTag("Bob"),
                        "click_event",row("action",new StringTag("suggest_command"),"command",new StringTag("/tell Bob ")),
                        "hover_event",row("action",new StringTag("show_text"),"value",new StringTag("Bob")),
                        "insertion",new StringTag("Bob")));
                eq(row(file,"Bob","quest").children().containsKey("Locked"),false);
                var order=holderOrder(r.board,r.access);
                var expected=order.stream().filter(n->n.startsWith("#h")&&!n.equals("#hiddenlocked")
                        &&n.length()>2&&n.substring(2).chars().allMatch(Character::isDigit)&&!n.equals(h(42))&&!n.equals(h(17)))
                        .map(n->reset(n,"points")).toList();
                eq(expected.size(),HOLDERS-2);
                r.run("scoreboard players reset * points","commands.scoreboard.players.reset.specific.multiple",true,expected);digest.update(Files.readAllBytes(file));
                r.run("scoreboard players reset * hidden","commands.scoreboard.players.reset.specific.multiple",true,List.of());digest.update(Files.readAllBytes(file));
                r.run("scoreboard players enable "+h(1)+" quest",ENABLE,true,List.of());digest.update(Files.readAllBytes(file));
                seededDigest=HexFormat.of().formatHex(digest.digest());packets=r.count;bytes=r.bytes;
                eq(seededDigest,"643d8f4c54a46c0f1a0ec152239af695022f5162a92f41eb065a32520e86c055");
                eq(packets,candidate?514:18574);eq(bytes,candidate?7591L:311806L);
                // Fresh score rows have preexisting JVM-specific newScore
                // field ordering; same-run physical recovery is checked.
                r.run("scoreboard players enable #freshq quest",ENABLE,true,List.of(fresh("#freshq","quest")));
                r.run("scoreboard players enable #freshq quest",ENABLED,false,List.of());
                r.run("scoreboard players enable #freshhidden hiddenquest",ENABLE,true,List.of());
                eq(owner.scoreReader().score("#freshq","quest"),OptionalInt.of(0));
                eq(owner.scoreReader().score("#freshhidden","hiddenquest"),OptionalInt.of(0));
                // Ordinary objective removal leaves an empty holder in
                // the existing owner (not native dynamic orphan fields).
                // Both reset variants remove it without any physical write
                // and send the native all-holder reset if a slot is shown.
                r.run("scoreboard players set #legacy2 legacy 1","commands.scoreboard.players.set.success.single",true,List.of());
                r.run("scoreboard objectives remove legacy","commands.scoreboard.objectives.remove.success",true,null);
                eq(holderOrder(r.board,r.access).contains("#legacy"),true);
                r.run("scoreboard players reset #legacy",ALL,false,List.of(reset("#legacy",null)));
                eq(holderOrder(r.board,r.access).contains("#legacy"),false);
                r.run("scoreboard players reset #legacy2 points",ONE,false,List.of(reset("#legacy2",null)));
                eq(holderOrder(r.board,r.access).contains("#legacy2"),false);
                finalBytes=Files.readAllBytes(file);StockStorageLootJournalWitness.verifyKey(logs,file,KEY,15);
                eq(r.board.execute("scoreboard players reset "+h(0),1,true,ALICE,PLAYERS,r.access).isPresent(),false);
                r.run("scoreboard players enable "+h(0)+" points","commands.scoreboard.players.enable.invalid",false,List.of());
                if(Files.getFileStore(file).supportsFileAttributeView("posix")){
                    var mode=Files.getPosixFilePermissions(file);
                    try{
                        Files.setPosixFilePermissions(file,Set.of(PosixFilePermission.OWNER_READ));
                        if(!Files.isWritable(file))for(String command:List.of("scoreboard players reset "+h(0),"scoreboard players enable #rollback quest")){
                            owner.rescueTick(++r.tick);
                            try{r.board.execute(command,2,true,ALICE,PLAYERS,r.access);throw new AssertionError("readonly accepted");}catch(IOException refused){}
                            eq(r.access.packets.size(),0);eq(Arrays.equals(finalBytes,Files.readAllBytes(file)),true);
                            eq(owner.scoreReader().score(h(0),"quest"),OptionalInt.of(1));
                            eq(holderOrder(r.board,r.access).contains(h(0)),true);
                            eq(argument(feedback(r.board.execute("scoreboard players get "+h(0)+" quest",2,true,ALICE,PLAYERS,r.access).orElseThrow()),1),new IntTag(1));
                            eq(row(file,"#rollback","quest").children().get("Locked"),new ByteTag((byte)1));
                        }
                    }finally{Files.setPosixFilePermissions(file,mode);}
                }
            }
            try(var owner=SavedWorldStart.open(root)){
                eq(Arrays.equals(finalBytes,Files.readAllBytes(file)),true);
                for(int i=0;i<HOLDERS;i++){
                    eq(owner.scoreReader().score(h(i),"points"),OptionalInt.empty());
                    eq(owner.scoreReader().score(h(i),"hidden"),OptionalInt.empty());
                    eq(owner.scoreReader().score(h(i),"quest"),i==17?OptionalInt.empty():OptionalInt.of(i+1));
                }
                eq(owner.scoreReader().score("#onlyhidden","hidden"),OptionalInt.empty());
                eq(owner.scoreReader().score("#freshq","quest"),OptionalInt.of(0));
                eq(row(file,"Bob","quest").children().containsKey("Locked"),false);
            }
            // No shown objectives: even a last-holder removal and a
            // fresh trigger enable are durable and completely silent.
            Path quiet=Files.createDirectory(temp.resolve("quiet")),quietLogs=Files.createDirectory(temp.resolve("quiet-logs"));
            SavedWorldStartTest.setUp(quiet);Path quietFile=quiet.resolve(KEY);
            WorldTimeFiles.writeSavedData(WorldTimeFiles.Image.capture(quietFile),row("Objectives",new ListTag(10,List.of(
                    row("Name",new StringTag("points"),"DisplayName",new StringTag("points"),"CriteriaName",new StringTag("dummy")),
                    row("Name",new StringTag("quest"),"DisplayName",new StringTag("quest"),"CriteriaName",new StringTag("trigger")))),
                    "PlayerScores",new ListTag(10,List.of(scoreRow("#solo","points",1,false)))),ignored->{});
            try(var owner=SavedWorldStart.openWithRescueJournal(quiet,quietLogs,"world",8L<<20)){
                var r=new Runner(owner,quietFile,candidate);
                r.run("scoreboard players reset #solo points",ONE,true,List.of());
                r.run("scoreboard players enable #new quest",ENABLE,true,List.of());
                eq(r.count,0);StockStorageLootJournalWitness.verifyKey(quietLogs,quietFile,KEY,2);
            }
            try(var owner=SavedWorldStart.open(quiet)){
                eq(owner.scoreReader().score("#solo","points"),OptionalInt.empty());
                eq(owner.scoreReader().score("#new","quest"),OptionalInt.of(0));
            }
            System.out.println("2056 initial score rows, 14 seeded reset/unlock commands, "+packets+" packet bodies / "+bytes+" bytes; 15+2 exact journal records incl fresh, retained empty holder, untracked-only and cold; seeded physical SHA256 "+seededDigest);
        }finally{try(var walk=Files.walk(temp)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
