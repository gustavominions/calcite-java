package calcite.runtime;

import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayScoreboardPackets.*;
import calcite.world.SavedWorldStart;
import calcite.world.SavedWorldStartTest;
import calcite.world.StockStorageLootJournalWitness;
import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermission;
import java.security.MessageDigest;
import java.util.*;

/** Actual StockPlayVitals + exclusive scoreboard, native passive change cache. */
public final class StockPassiveScoreCriteriaOwnerTest {
    private static final String KEY="data/minecraft/scoreboard.dat",H="Alice";
    private static final UUID ID=new UUID(0,1);
    private static final PreparedCohortService.CommandAccess SILENT=new PreparedCohortService.CommandAccess(){
        public boolean give(List<UUID> ids,ScalarItemStacks.Stack stack,int count){throw new AssertionError();}
        public void broadcast(List<byte[]> packets){}
    };
    private static void eq(Object got,Object want){if(!Objects.equals(got,want))throw new AssertionError(got+" != "+want);}
    private static StringTag str(String s){return new StringTag(s);}
    private static CompoundTag table(Object... pairs){
        var map=new HashMap<String,Tag>();for(int i=0;i<pairs.length;i+=2)map.put((String)pairs[i],(Tag)pairs[i+1]);return new CompoundTag(map);
    }
    private static final Tag DISPLAY=table("text",str(H),"click_event",table("action",str("suggest_command"),"command",str("/tell Alice ")),
            "hover_event",table("action",str("show_entity"),"id",str("minecraft:player"),"uuid",new IntArrayTag(new int[]{0,0,0,1}),"name",str(H)),
            "insertion",str(H));
    private static SetScore score(String objective,int value,Tag display){
        return new SetScore(H,objective,value,Optional.ofNullable(display),Optional.empty());
    }
    private static void check(MessageDigest digest,List<byte[]> actual,SetScore... expect)throws Exception{
        eq(actual.size(),expect.length);
        for(int i=0;i<expect.length;i++){
            byte[] raw=actual.get(i);eq(PlayScoreboardPackets.decode(raw),expect[i]);
            if(!Arrays.equals(raw,expect[i].encode()))throw new AssertionError("native passive body "+i);
            digest.update(raw);
        }
    }
    private static void command(StockScoreboardCommands board,String line)throws Exception{
        if(board.execute(line,2,true,null,List.of(),SILENT).isEmpty())throw new AssertionError(line);
    }
    private static void value(SavedWorldStart owner,String objective,int expected)throws Exception{
        eq(owner.scoreReader().score(H,objective),OptionalInt.of(expected));
    }
    public static void main(String[] args)throws Exception{
        Path temp=Files.createTempDirectory("native-passive-vitals");
        try{
            Path root=Files.createDirectory(temp.resolve("world")),logs=Files.createDirectory(temp.resolve("logs"));
            SavedWorldStartTest.setUp(root);Path file=root.resolve(KEY);byte[] finalBytes;
            var digest=MessageDigest.getInstance("SHA-256");int tick=0;
            try(var owner=SavedWorldStart.openWithRescueJournal(root,logs,"world",8L<<20)){
                var board=StockScoreboardCommands.open(owner);
                var vitals=new StockPlayVitals(null);var observed=new StockPassiveScoreCriteria();
                // Native records its defaults even before any objective is
                // present. Subsequently adding one does not backfill an
                // unchanged player, until the actual recorded value moves.
                check(digest,observed.observe(board,ID,H,vitals.status()));
                eq(Files.exists(file),false);
                String[] objectives={"zhealth health","ahealth health","food food","air air","xp xp","level level","armor armor"};
                for(String objective:objectives){owner.rescueTick(++tick);command(board,"scoreboard objectives add "+objective);}
                String[] displays={"sidebar zhealth","list ahealth","below_name food","sidebar.team.red air","sidebar.team.blue xp","sidebar.team.green level","sidebar.team.yellow armor"};
                for(String display:displays){owner.rescueTick(++tick);command(board,"scoreboard objectives setdisplay "+display);}
                byte[] before=Files.readAllBytes(file);
                check(digest,observed.observe(board,ID,H,vitals.status()));
                eq(Arrays.equals(before,Files.readAllBytes(file)),true);
                eq(owner.scoreReader().score(H,"zhealth"),OptionalInt.empty());
                // Actual saved/owned PlayerStatus, including f32 sum and
                // xp total distinct from level. Native criteria order
                // precedes the objective added order within health.
                var status=vitals.status();status.setHealth(17.5F,20);status.setAbsorption(1.25F);
                status.setFood(14,0);status.setAir(275);status.setExperience(.25F,3,25,77);
                owner.rescueTick(++tick);
                check(digest,observed.observe(board,ID,H,status),score("zhealth",19,null),score("ahealth",19,null),
                        score("food",14,null),score("air",275,null),score("xp",25,null),score("level",3,null));
                for(var expected:Map.of("zhealth",19,"ahealth",19,"food",14,"air",275,"xp",25,"level",3).entrySet())
                    value(owner,expected.getKey(),expected.getValue());
                eq(owner.scoreReader().score(H,"armor"),OptionalInt.empty());
                before=Files.readAllBytes(file);check(digest,observed.observe(board,ID,H,status));
                status.setAbsorption(1.2F);owner.rescueTick(++tick);
                check(digest,observed.observe(board,ID,H,status));eq(Arrays.equals(before,Files.readAllBytes(file)),true);
                owner.rescueTick(++tick);command(board,"scoreboard objectives modify ahealth displayautoupdate true");
                // Raw health moves but ceil still 19. Only the following
                // objective's newly supplied display actually changes.
                status.setAbsorption(1.3F);owner.rescueTick(++tick);
                check(digest,observed.observe(board,ID,H,status),score("ahealth",19,DISPLAY));
                // Objective creation after the last raw observation is
                // cached exactly like native. The next changed sample
                // creates only the applicable rows in source order.
                owner.rescueTick(++tick);command(board,"scoreboard objectives add late food");
                check(digest,observed.observe(board,ID,H,status));eq(owner.scoreReader().score(H,"late"),OptionalInt.empty());
                status.setFood(13,0);owner.rescueTick(++tick);
                check(digest,observed.observe(board,ID,H,status),score("food",13,null));
                value(owner,"late",13);
                // Existing readonly commands do not gain write access.
                before=Files.readAllBytes(file);
                var refused=board.execute("scoreboard players set Alice zhealth 99",2,true,null,List.of(),SILENT).orElseThrow();
                var failure=(CompoundTag)PlayChatPresentation.decodeSystem(refused.getFirst()).content();
                eq(((CompoundTag)((ListTag)failure.children().get("extra")).elements().getFirst()).children().get("translate"),
                        str("commands.scoreboard.objectives.modify.readonly"));
                eq(Arrays.equals(before,Files.readAllBytes(file)),true);
                if(Files.getFileStore(file).supportsFileAttributeView("posix")){
                    var mode=Files.getPosixFilePermissions(file);
                    try{
                        Files.setPosixFilePermissions(file,Set.of(PosixFilePermission.OWNER_READ));
                        if(!Files.isWritable(file)){
                            status.setAir(260);owner.rescueTick(++tick);
                            try{observed.observe(board,ID,H,status);throw new AssertionError("readonly passive save accepted");}
                            catch(IOException expected){}
                            eq(Arrays.equals(before,Files.readAllBytes(file)),true);value(owner,"air",275);
                        }
                    }finally{Files.setPosixFilePermissions(file,mode);}
                }
                status.setAir(260);owner.rescueTick(++tick);
                check(digest,observed.observe(board,ID,H,status),score("air",260,null));value(owner,"air",260);
                // A real new stock body has reset recorded criteria, even
                // where a retained xp value itself has not changed.
                owner.rescueTick(++tick);command(board,"scoreboard objectives add latexp xp");
                eq(owner.scoreReader().score(H,"latexp"),OptionalInt.empty());
                vitals.revive(true);owner.rescueTick(++tick);
                check(digest,observed.observe(board,ID,H,vitals.status()),score("zhealth",20,null),score("ahealth",20,DISPLAY),
                        score("food",20,null),score("air",300,null));
                value(owner,"latexp",25);value(owner,"late",20);value(owner,"xp",25);value(owner,"level",3);
                check(digest,observed.observe(board,ID,H,vitals.status()));
                eq(owner.scoreReader().score(H,"armor"),OptionalInt.empty());
                finalBytes=Files.readAllBytes(file);
                StockStorageLootJournalWitness.verifyKey(logs,file,KEY,22);
                System.out.println("native passive vitals 13 exact changed score bodies, 22 exact journal records incl objective setup; SHA256 "+HexFormat.of().formatHex(digest.digest()));
            }
            try(var owner=SavedWorldStart.open(root)){
                eq(Arrays.equals(finalBytes,Files.readAllBytes(file)),true);
                for(var expected:Map.of("zhealth",20,"ahealth",20,"food",20,"late",20,"air",300,"xp",25,"latexp",25,"level",3).entrySet())
                    value(owner,expected.getKey(),expected.getValue());
                eq(owner.scoreReader().score(H,"armor"),OptionalInt.empty());
            }
        }finally{try(var files=Files.walk(temp)){for(Path p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
