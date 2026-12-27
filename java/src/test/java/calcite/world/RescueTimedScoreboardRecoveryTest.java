package calcite.world;

import calcite.runtime.PreparedCohortService;
import calcite.runtime.StockScoreboardCommands;
import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.nio.file.attribute.FileTime;
import java.util.*;

/** Cold timed recovery of bounded scalar scoreboard using its real command/save owner. */
public final class RescueTimedScoreboardRecoveryTest {
    private static final String KEY="data/minecraft/scoreboard.dat",COMMAND="data/fixture/command_storage.dat",LOG="journal-1.bin";
    private static final FileTime MARK=FileTime.fromMillis(99_000);
    private static final CompoundTag EARLY=new CompoundTag(Map.of("turn",new IntTag(1))),LATE=new CompoundTag(Map.of("turn",new IntTag(2)));
    private static final PreparedCohortService.CommandAccess ACCESS=new PreparedCohortService.CommandAccess(){
        public boolean give(List<UUID> players,ScalarItemStacks.Stack item,int count){throw new AssertionError();}
        public void broadcast(List<byte[]> packets){}
    };
    private record Fixture(Path world,Path logs,Path log,Path mark,byte[] journal,byte[] level,
                           Map<String,byte[]> old,Map<String,byte[]> next,List<byte[]> oldPackets,List<byte[]> nextPackets,
                           List<String> older){}
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("stock-timed-scoreboard");
        try{
            for(long time:List.of(98_000L,99_000L,100_000L))direct(root.resolve("time-"+time),time,false);
            direct(root.resolve("empty-scoreboard"),98_000,true);
            sourceSparse(root.resolve("source-sparse-earlier"),98_000);sourceSparse(root.resolve("source-sparse-later"),100_000);
            resumed(root.resolve("resume"),false);resumed(root.resolve("mixed-command"),true);
            for(long time:List.of(98_000L,99_000L,100_000L))teamDirect(root.resolve("teams-"+time),time,false,false);
            teamDirect(root.resolve("teams-empty"),98_000,true,false);
            teamDirect(root.resolve("teams-only"),98_000,false,true);
            allTeamColors(root.resolve("team-colors"));
            resumed(root.resolve("teams-resume"),false,true);resumed(root.resolve("teams-mixed-command"),true,true);
            for(String kind:List.of("teams","rich","criteria","duplicate-objective","orphan-score","numeric-score","display",
                    "journal-rich","missing","empty","other","all","unknown","unknown-retained","unknown-after-apply",
                    "lost-before-image","changed-before-image","witness","team-duplicate","team-duplicate-member",
                    "team-rich","team-color","team-policy","team-members","team-slot","journal-team-policy"))
                refused(root.resolve(kind),kind);
        }finally{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("RescueTimedScoreboardRecoveryTest: actual scalar objective/score/display writes; exact earlier/equal/later, empty and source-sparse copy/cold packets, plain default-policy teams and all 16 color slots, persisted mixed command cuts, 26 strict shape/integrity refusals");
    }
    private static void run(StockScoreboardCommands scores,String command)throws IOException{
        check(scores.execute(command,4,true,null,List.of(),ACCESS).isPresent(),"actual scoreboard command refused "+command);
    }
    private static Fixture fixture(Path parent,long mtime,boolean mixed,boolean emptyFinal)throws Exception{
        return fixture(parent,mtime,mixed,emptyFinal,false,false);
    }
    private static Fixture fixture(Path parent,long mtime,boolean mixed,boolean emptyFinal,boolean teams,boolean teamsOnly)throws Exception{
        Path world=Files.createDirectories(parent.resolve("world")),logs=Files.createDirectory(parent.resolve("rescue"));
        SavedWorldStartTest.setUp(world);
        var old=new LinkedHashMap<String,byte[]>();var next=new LinkedHashMap<String,byte[]>();
        List<byte[]> oldPackets,nextPackets;int batches=mixed?2:0;
        try(var owner=SavedWorldStart.openWithRescueJournal(world,logs,"world",16L<<20)){
            var command=mixed?owner.stockCommandStorage(world):null;
            if(command!=null){owner.rescueTick(10);command.write("fixture","score",EARLY);old.put(COMMAND,Files.readAllBytes(world.resolve(COMMAND)));}
            var scores=StockScoreboardCommands.open(owner);owner.rescueTick(11);
            if(!teamsOnly){
                var scalar=List.of("scoreboard objectives add points dummy","scoreboard objectives add reserve dummy",
                        "scoreboard players set peer points 7","scoreboard players set #fake reserve -2",
                        "scoreboard objectives setdisplay sidebar points","scoreboard objectives setdisplay list reserve");
                for(String cmd:scalar)run(scores,cmd);batches+=scalar.size();
            }
            if(teams){
                var team=List.of("team add red \"Red Team\"","team add blue \"Blue Team\"",
                        "team join red Alice","team join red #Aa","team join red #BB","team join blue bob",
                        "team modify red color red","team modify blue color dark_blue",
                        "team modify red prefix \"[R] \"","team modify blue suffix \" [B]\"");
                for(String cmd:team)run(scores,cmd);batches+=team.size();
                if(!teamsOnly){run(scores,"scoreboard objectives setdisplay sidebar.team.red points");batches++;}
            }
            old.put(KEY,Files.readAllBytes(world.resolve(KEY)));oldPackets=scores.joinSnapshot();
            if(command!=null){owner.rescueTick(20);command.write("fixture","score",LATE);next.put(COMMAND,Files.readAllBytes(world.resolve(COMMAND)));}
            owner.rescueTick(21);
            if(!teamsOnly){
                if(emptyFinal){
                    run(scores,"scoreboard objectives remove points");run(scores,"scoreboard objectives remove reserve");
                }else{
                    run(scores,"scoreboard players add peer points 2");
                    // Native canonical Score.Tag omits the zero default.
                    run(scores,"scoreboard players set #fake reserve 0");
                }
                batches+=2;
            }
            if(teams){
                var changes=emptyFinal?List.of("team remove red","team remove blue"):
                        List.of("team join blue Alice","team modify blue color reset",
                                "team modify red displayName \"Ruby\"","team modify red suffix \"!\"");
                for(String cmd:changes)run(scores,cmd);batches+=changes.size();
            }
            next.put(KEY,Files.readAllBytes(world.resolve(KEY)));nextPackets=scores.joinSnapshot();
        }
        check(oldPackets.size()>=(teamsOnly?2:6)&&(emptyFinal?nextPackets.isEmpty():!nextPackets.isEmpty()),"actual scoreboard packet projection incomplete");
        byte[] journal=Files.readAllBytes(logs.resolve(LOG)),level=Files.readAllBytes(world.resolve("level.dat"));
        var read=RescueJournalFrames.read(journal);check(read.problem()==null&&read.torn()==0&&read.batches().size()==batches,"actual scoreboard journal batch count");
        var latest=new LinkedHashMap<String,byte[]>();
        for(var frame:read.batches())for(var row:frame.records())latest.put(row.key(),row.payload());
        for(var row:next.entrySet())check(Arrays.equals(row.getValue(),latest.get(row.getKey())),"actual scoreboard after-image missing");
        for(var row:old.entrySet()){
            Files.write(world.resolve(row.getKey()),row.getValue());
            Files.setLastModifiedTime(world.resolve(row.getKey()),FileTime.fromMillis(row.getKey().equals(KEY)?mtime:98_000));
        }
        Path mark=world.resolve("rescue-past-"+read.header().id()+"-100");
        Files.createFile(mark);Files.setLastModifiedTime(mark,MARK);
        return new Fixture(world,logs,logs.resolve(LOG),mark,journal,level,old,next,oldPackets,nextPackets,
                mtime>MARK.toMillis()?List.of(KEY):List.of());
    }
    private static StockRescueReplay.Preview preview(Fixture f)throws IOException{
        var p=OfflineWorldRecovery.preview(f.world,f.logs,"world");
        check(p.files()==f.old.size()-f.older.size()&&p.records()==0&&p.older().equals(f.older),"native scalar scoreboard mtime selection differs");
        for(var row:f.old.entrySet())check(SavedWorldWritePlan.digest(row.getValue()).equals(p.timedFiles().get(row.getKey())),"scoreboard/file original witness differs");
        check(p.timedFiles().size()==f.old.size(),"scoreboard witness count");
        return p;
    }
    private static void packets(List<byte[]> expected,List<byte[]> actual){
        check(expected.size()==actual.size(),"cold scoreboard packet count differs");
        for(int i=0;i<expected.size();i++)check(Arrays.equals(expected.get(i),actual.get(i)),"cold scoreboard packet differs "+i);
    }
    private static void verify(Fixture f,Path world,SavedWorldStart owner)throws IOException{
        for(var key:f.old.keySet())check(Arrays.equals((f.older.contains(key)?f.old:f.next).get(key),Files.readAllBytes(world.resolve(key))),"wrong scalar scoreboard file "+key);
        packets(f.older.contains(KEY)?f.oldPackets:f.nextPackets,StockScoreboardCommands.open(owner).joinSnapshot());
        if(f.old.containsKey(COMMAND))check(owner.stockCommandStorage(world).read("fixture","score").equals(LATE),"mixed command read differs");
        check(Arrays.equals(f.level,Files.readAllBytes(world.resolve("level.dat"))),"level changed");
        check(Arrays.equals((f.older.contains(KEY)?f.old:f.next).get(KEY),Files.readAllBytes(world.resolve(KEY))),"scoreboard read rewrote file");
    }
    private static void start(Fixture f)throws IOException{
        try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){verify(f,f.world,owner);}
    }
    private static Path archive(Fixture f)throws IOException{
        Path archive;
        try(var files=Files.list(f.logs)){var list=files.filter(p->p.getFileName().toString().startsWith("applied-")).toList();check(list.size()==1,"archive missing");archive=list.getFirst();}
        check(Arrays.equals(f.journal,Files.readAllBytes(archive.resolve(LOG))),"journal archive changed");
        String witness=Files.readString(archive.resolve("timed-past.bin"));
        check(witness.contains("scoreboard-sha256=")&&witness.contains("scoreboard="+SavedWorldWritePlan.digest(f.old.get(KEY))+" "+KEY+"\n"),"scoreboard raw digest absent");
        for(var row:f.old.entrySet())check(Arrays.equals(row.getValue(),Files.readAllBytes(archive.resolve("replaced").resolve(row.getKey()))),"scoreboard original before-image differs");
        if(f.old.containsKey(COMMAND))check(witness.contains("command-storage-sha256="),"mixed command witness missing");
        return archive;
    }
    private static void direct(Path parent,long mtime,boolean empty)throws Exception{
        var f=fixture(parent,mtime,false,empty);preview(f);var copy=parent.resolve("copy");
        check(OfflineWorldRecovery.recover(f.world,f.logs,copy,"world",120).files()==(mtime>MARK.toMillis()?0:1),"scoreboard copy count differs");
        try(var owner=SavedWorldStart.open(copy)){verify(f,copy,owner);}
        check(Arrays.equals(f.old.get(KEY),Files.readAllBytes(f.world.resolve(KEY)))&&Arrays.equals(f.journal,Files.readAllBytes(f.log)),"copy mutated source");
        start(f);archive(f);
    }
    private static void teamDirect(Path parent,long mtime,boolean empty,boolean teamsOnly)throws Exception{
        var f=fixture(parent,mtime,false,empty,true,teamsOnly);preview(f);var copy=parent.resolve("copy");
        check(OfflineWorldRecovery.recover(f.world,f.logs,copy,"world",120).files()==(mtime>MARK.toMillis()?0:1),"team copy count differs");
        try(var owner=SavedWorldStart.open(copy)){verify(f,copy,owner);}
        check(Arrays.equals(f.old.get(KEY),Files.readAllBytes(f.world.resolve(KEY)))&&Arrays.equals(f.journal,Files.readAllBytes(f.log)),"team copy mutated source");
        start(f);archive(f);
    }
    /** Each native color and sidebar color slot is an actual stock command
     * save in the one marked ordinary journal. The retained primary also
     * spells the recognized true/default team policy explicitly, to prove
     * we do not need to normalize those bytes during cold recovery. */
    private static void allTeamColors(Path parent)throws Exception{
        Path world=Files.createDirectories(parent.resolve("world")),logs=Files.createDirectory(parent.resolve("rescue"));
        SavedWorldStartTest.setUp(world);byte[] old,next;List<byte[]> oldPackets,nextPackets;
        var colors=List.of("black","dark_blue","dark_green","dark_aqua","dark_red","dark_purple","gold","gray",
                "dark_gray","blue","green","aqua","red","light_purple","yellow","white");
        try(var owner=SavedWorldStart.openWithRescueJournal(world,logs,"world",16L<<20)){
            var scores=StockScoreboardCommands.open(owner);owner.rescueTick(11);
            run(scores,"team add colorful");run(scores,"scoreboard objectives add points dummy");
            run(scores,"scoreboard players set peer points 7");
            for(String color:colors){
                run(scores,"team modify colorful color "+color);
                run(scores,"scoreboard objectives setdisplay sidebar.team."+color+" points");
            }
            old=Files.readAllBytes(world.resolve(KEY));oldPackets=scores.joinSnapshot();
            owner.rescueTick(12);run(scores,"team modify colorful color reset");
            run(scores,"scoreboard objectives setdisplay sidebar.team.white");
            next=Files.readAllBytes(world.resolve(KEY));nextPackets=scores.joinSnapshot();
        }
        byte[] journal=Files.readAllBytes(logs.resolve(LOG)),level=Files.readAllBytes(world.resolve("level.dat"));
        var read=RescueJournalFrames.read(journal);
        check(read.problem()==null&&read.torn()==0&&read.batches().size()==37,"all-color actual journal count");
        var top=(CompoundTag)NbtCodec.readNamed(AnvilCompression.GZIP.decompress(old),NbtCodec.DEFAULT_LIMITS).tag();
        var data=new LinkedHashMap<>(((CompoundTag)top.children().get("data")).children());
        var rows=(ListTag)data.get("Teams");var team=new LinkedHashMap<>(((CompoundTag)rows.elements().getFirst()).children());
        team.put("AllowFriendlyFire",new ByteTag((byte)1));team.put("SeeFriendlyInvisibles",new ByteTag((byte)1));
        for(String flag:List.of("NameTagVisibility","DeathMessageVisibility","CollisionRule"))team.put(flag,new StringTag("always"));
        data.put("Teams",new ListTag(10,List.of(new CompoundTag(team))));
        old=AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of(
                "DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),"data",new CompoundTag(data))))));
        // Model the readable current vanilla-style explicit default fields.
        Files.write(world.resolve(KEY),old);Files.setLastModifiedTime(world.resolve(KEY),FileTime.fromMillis(100_000));
        Path mark=world.resolve("rescue-past-"+read.header().id()+"-100");
        Files.createFile(mark);Files.setLastModifiedTime(mark,MARK);
        var f=new Fixture(world,logs,logs.resolve(LOG),mark,journal,level,Map.of(KEY,old),Map.of(KEY,next),oldPackets,nextPackets,List.of(KEY));
        preview(f);start(f);archive(f);
    }
    // Native scoreboard.assemble omits empty lists/maps and objective_tag
    // omits dummy criteria. Use these actual command-generated values in
    // their source-shaped sparse envelope, not a claim of native byte output.
    private static byte[] sparse(byte[] image)throws IOException{
        var root=(CompoundTag)NbtCodec.readNamed(AnvilCompression.GZIP.decompress(image),NbtCodec.DEFAULT_LIMITS).tag();
        var data=new LinkedHashMap<>(((CompoundTag)root.children().get("data")).children());
        if(data.get("Objectives") instanceof ListTag objectives&&!objectives.elements().isEmpty()){
            var rows=new ArrayList<Tag>();
            for(var tag:objectives.elements()){
                var row=new LinkedHashMap<>(((CompoundTag)tag).children());
                if(new StringTag("dummy").equals(row.get("CriteriaName")))row.remove("CriteriaName");
                rows.add(new CompoundTag(row));
            }
            data.put("Objectives",new ListTag(10,rows));
        }
        data.entrySet().removeIf(row->row.getValue() instanceof ListTag list&&list.elements().isEmpty()
                ||row.getValue() instanceof CompoundTag compound&&compound.children().isEmpty());
        return AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of(
                "DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),"data",new CompoundTag(data))))));
    }
    private static void sourceSparse(Path parent,long mtime)throws Exception{
        var base=fixture(parent,mtime,false,true);
        var old=sparse(base.old.get(KEY));var next=sparse(base.next.get(KEY));
        Files.write(base.world.resolve(KEY),old);Files.setLastModifiedTime(base.world.resolve(KEY),FileTime.fromMillis(mtime));
        var read=RescueJournalFrames.read(base.journal);var rows=new ArrayList<RescueJournalFrames.Record>();
        for(var frame:read.batches())for(var row:frame.records())
            rows.add(new RescueJournalFrames.Record(row.kind(),row.tick(),row.key(),sparse(row.payload())));
        Files.delete(base.log);
        try(var log=RescueJournalFile.create(base.log,read.header())){log.append(35,rows);}
        var f=new Fixture(base.world,base.logs,base.log,base.mark,Files.readAllBytes(base.log),base.level,
                Map.of(KEY,old),Map.of(KEY,next),base.oldPackets,base.nextPackets,base.older);
        preview(f);
        Path copy=parent.resolve("copy");check(OfflineWorldRecovery.recover(f.world,f.logs,copy,"world",120).files()==
                (mtime>MARK.toMillis()?0:1),"source-shaped copy count");
        try(var owner=SavedWorldStart.open(copy)){verify(f,copy,owner);}
        start(f);archive(f);
    }
    private static Path begin(Fixture f)throws IOException{
        try(var c=FileChannel.open(f.world.resolve("session.lock"),StandardOpenOption.WRITE);var held=c.lock()){
            var attempt=NativeRecoveryAttempt.mark(f.world,f.logs,"world",held,Map.of(LOG,f.journal));
            check(attempt!=null,"timed scoreboard attempt absent");return attempt;
        }
    }
    private static void apply(Fixture f,StockRescueReplay.Preview p,Path attempt,boolean interrupt)throws Exception{
        try(var c=FileChannel.open(f.world.resolve("session.lock"),StandardOpenOption.WRITE);var held=c.lock()){
            var keep=NativeRecoveryAttempt.class.getDeclaredMethod("keep",Path.class,Path.class,Path.class);keep.setAccessible(true);
            var selection=new StockRescueReplay.TimedSelection(p.timedWitness(),Set.copyOf(f.older),p.timedFiles());
            try{
                var applied=StockRescueReplay.applyOwnedTimedReport(f.world,held,"world",Map.of(LOG,f.journal),150,target->{
                    if(interrupt&&target.getFileName().toString().equals("scoreboard.dat"))throw new IOException("fixture interrupted before scoreboard");
                    try{keep.invoke(null,f.world,attempt.resolve("replaced"),target);}
                    catch(java.lang.reflect.InvocationTargetException e){if(e.getCause() instanceof IOException io)throw io;throw new AssertionError(e);}
                    catch(ReflectiveOperationException e){throw new AssertionError(e);}
                },selection);
                check(!interrupt&&applied.older().equals(f.older),"completed scoreboard selection differs");
            }catch(IOException failure){if(!interrupt||!failure.getMessage().contains("fixture interrupted"))throw failure;}
        }
    }
    private static void split(Fixture f,Path attempt)throws IOException{
        Files.move(f.log,attempt.resolve(LOG),StandardCopyOption.ATOMIC_MOVE);
        RescueFilesystem.syncDirectory(attempt);RescueFilesystem.syncDirectory(f.logs);
    }
    private static void resumed(Path parent,boolean mixed)throws Exception{
        resumed(parent,mixed,false);
    }
    private static void resumed(Path parent,boolean mixed,boolean teams)throws Exception{
        var f=fixture(parent,98_000,mixed,false,teams,false);var p=preview(f);var attempt=begin(f);
        byte[] intent=Files.readAllBytes(attempt.resolve("attempt.bin")),proof=Files.readAllBytes(attempt.resolve("timed-past.bin"));
        apply(f,p,attempt,mixed);
        if(mixed){
            check(Arrays.equals(f.next.get(COMMAND),Files.readAllBytes(f.world.resolve(COMMAND))),"mixed command not published");
            check(Arrays.equals(f.old.get(KEY),Files.readAllBytes(f.world.resolve(KEY))),"interrupted cut wrote scoreboard");
        }else{
            Files.write(f.world.resolve(KEY),f.old.get(KEY));Files.setLastModifiedTime(f.world.resolve(KEY),FileTime.fromMillis(200_000));
        }
        split(f,attempt);start(f);var archived=archive(f);
        check(Arrays.equals(intent,Files.readAllBytes(archived.resolve("attempt.bin")))&&Arrays.equals(proof,Files.readAllBytes(archived.resolve("timed-past.bin"))),"resume changed source witness");
    }
    private static byte[] changed(Fixture f,String kind)throws IOException{
        var root=(CompoundTag)NbtCodec.readNamed(AnvilCompression.GZIP.decompress(f.old.get(KEY)),NbtCodec.DEFAULT_LIMITS).tag();
        var fields=new LinkedHashMap<>(((CompoundTag)root.children().get("data")).children());
        var objectives=new ArrayList<>(((ListTag)fields.get("Objectives")).elements());
        var scores=new ArrayList<>(((ListTag)fields.get("PlayerScores")).elements());
        switch(kind){
            case "teams" -> fields.put("Teams",new ListTag(10,List.of(new CompoundTag(Map.of("Name",new StringTag("team"))))));
            case "rich","criteria" -> {
                var row=new LinkedHashMap<>(((CompoundTag)objectives.getFirst()).children());
                if(kind.equals("rich"))row.put("DisplayName",new CompoundTag(Map.of("text",new StringTag("rich"))));
                else row.put("CriteriaName",new StringTag("trigger"));
                objectives.set(0,new CompoundTag(row));fields.put("Objectives",new ListTag(10,objectives));
            }
            case "duplicate-objective" -> {objectives.add(objectives.getFirst());fields.put("Objectives",new ListTag(10,objectives));}
            case "orphan-score","numeric-score","unknown" -> {
                var row=new LinkedHashMap<>(((CompoundTag)scores.getFirst()).children());
                if(kind.equals("orphan-score"))row.put("Objective",new StringTag("missing"));
                else row.put("Score",kind.equals("numeric-score")?new LongTag(9):new IntTag(999));
                scores.set(0,new CompoundTag(row));fields.put("PlayerScores",new ListTag(10,scores));
            }
            case "display" -> fields.put("DisplaySlots",new CompoundTag(Map.of("sidebar",new StringTag("missing"))));
            case "team-slot" -> fields.put("DisplaySlots",new CompoundTag(Map.of("sidebar.team.invalid",new StringTag("points"))));
            case "team-duplicate","team-duplicate-member","team-rich","team-color","team-policy","team-members" -> {
                var teamRows=new ArrayList<>(((ListTag)fields.get("Teams")).elements());
                if(kind.equals("team-duplicate"))teamRows.add(teamRows.getFirst());
                else{
                    var team=new LinkedHashMap<>(((CompoundTag)teamRows.getFirst()).children());
                    switch(kind){
                        case "team-duplicate-member" -> {
                            var other=(CompoundTag)teamRows.getLast();var otherMember=((ListTag)other.children().get("Players")).elements().getFirst();
                            var players=new ArrayList<>(((ListTag)team.get("Players")).elements());players.add(otherMember);
                            team.put("Players",new ListTag(8,players));
                        }
                        case "team-rich" -> team.put("DisplayName",new CompoundTag(Map.of("text",new StringTag("rich"))));
                        case "team-color" -> team.put("TeamColor",new StringTag("unknown"));
                        case "team-policy" -> team.put("AllowFriendlyFire",new ByteTag((byte)0));
                        case "team-members" -> team.put("Players",new ListTag(3,List.of(new IntTag(1))));
                        default -> throw new AssertionError(kind);
                    }
                    teamRows.set(0,new CompoundTag(team));
                }
                fields.put("Teams",new ListTag(10,teamRows));
            }
            default -> throw new AssertionError(kind);
        }
        return AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of(
                "DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),"data",new CompoundTag(fields))))));
    }
    private static void rewrite(Fixture f,String kind)throws IOException{
        var read=RescueJournalFrames.read(f.journal);var rows=new ArrayList<RescueJournalFrames.Record>();
        for(var frame:read.batches())rows.addAll(frame.records());
        rows.add(new RescueJournalFrames.Record(1,35,kind.equals("other")?"data/minecraft/other_scoreboard.dat":KEY,
                kind.equals("journal-rich")?changed(f,"rich"):kind.equals("journal-team-policy")?changed(f,"team-policy"):f.next.get(KEY)));
        Files.delete(f.log);
        try(var log=RescueJournalFile.create(f.log,read.header())){log.append(35,rows);}
    }
    private static void refused(Path parent,String kind)throws Exception{
        boolean teams=kind.startsWith("team-")||kind.equals("journal-team-policy");
        var f=fixture(parent,kind.equals("unknown-retained")?100_000:98_000,false,false,teams,false);Path attempt=null;
        switch(kind){
            case "teams","rich","criteria","duplicate-objective","orphan-score","numeric-score","display",
                    "team-duplicate","team-duplicate-member","team-rich","team-color","team-policy","team-members","team-slot" -> Files.write(f.world.resolve(KEY),changed(f,kind));
            case "journal-rich","journal-team-policy","other" -> rewrite(f,kind);
            case "missing" -> Files.delete(f.world.resolve(KEY));
            case "empty" -> Files.write(f.world.resolve(KEY),new byte[0]);
            case "all" -> Files.move(f.mark,f.mark.resolveSibling(f.mark.getFileName().toString().replace("-100","-all")));
            case "unknown","unknown-retained","unknown-after-apply","lost-before-image","changed-before-image","witness" -> {
                var p=preview(f);attempt=begin(f);
                if(kind.equals("unknown"))Files.write(f.world.resolve(KEY),changed(f,"unknown"));
                else if(kind.equals("unknown-retained"))Files.write(f.world.resolve(KEY),f.next.get(KEY));
                else if(kind.equals("witness")){
                    var witness=attempt.resolve("timed-past.bin");Files.writeString(witness,Files.readString(witness).replace(
                            SavedWorldWritePlan.digest(f.old.get(KEY)),SavedWorldWritePlan.digest(f.next.get(KEY))));
                }else{
                    apply(f,p,attempt,false);Path kept=attempt.resolve("replaced").resolve(KEY);
                    if(kind.equals("lost-before-image"))Files.move(kept,parent.resolve("kept.dat"));
                    else if(kind.equals("changed-before-image"))Files.write(kept,f.next.get(KEY));
                    else Files.write(f.world.resolve(KEY),changed(f,"unknown"));
                }
                split(f,attempt);
            }
            default -> throw new AssertionError(kind);
        }
        var path=f.world.resolve(KEY);byte[] prior=Files.exists(path)?Files.readAllBytes(path):null;
        Path log=attempt==null?f.log:attempt.resolve(LOG);byte[] journal=Files.readAllBytes(log);
        if(attempt==null){
            reject(()->OfflineWorldRecovery.preview(f.world,f.logs,"world"));
            reject(()->OfflineWorldRecovery.recover(f.world,f.logs,parent.resolve("copy"),"world",120));
            check(Files.notExists(parent.resolve("copy")),"refusal created copy");
        }
        reject(()->{try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){}});
        check(prior==null?Files.notExists(path):Arrays.equals(prior,Files.readAllBytes(path)),"refused scoreboard changed");
        check(Arrays.equals(journal,Files.readAllBytes(log)),"refused scoreboard journal changed");
    }
    @FunctionalInterface private interface Action{void run()throws Exception;}
    private static void reject(Action a)throws Exception{try{a.run();}catch(IOException expected){return;}throw new AssertionError("unsupported timed scoreboard state admitted");}
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
}
