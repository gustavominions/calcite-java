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

/** Native operate_scores/touch/set_value on actual ordinary static saved scores. */
public final class StockScoreOperationTouchOwnerTest {
    private static final String KEY="data/minecraft/scoreboard.dat";
    private static final PreparedCohortService.Player ALICE=player("Alice",1),BOB=player("Bob",2);
    private static final List<PreparedCohortService.Player> PLAYERS=List.of(ALICE,BOB);
    private static final List<PreparedCohortService.Player> REVERSE=List.of(BOB.withSelectorOrder(1,1),ALICE.withSelectorOrder(2,2));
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
    private static StringTag str(String s){return new StringTag(s);}
    private static CompoundTag row(Object... pairs){
        var fields=new LinkedHashMap<String,Tag>();for(int i=0;i<pairs.length;i+=2)fields.put((String)pairs[i],(Tag)pairs[i+1]);return new CompoundTag(fields);
    }
    private static CompoundTag objective(String n,String criteria){
        return row("Name",str(n),"DisplayName",str(n),"CriteriaName",str(criteria));
    }
    private static CompoundTag scoreRow(String h,String o,int n){
        return row("Name",str(h),"Objective",str(o),"Score",new IntTag(n));
    }
    private static CompoundTag fixture(){
        return row("Objectives",new ListTag(10,List.of(objective("to","dummy"),objective("from","dummy"),
                        objective("hidden","dummy"),objective("readonly","health"))),
                "PlayerScores",new ListTag(10,List.of(scoreRow("#one","to",5),scoreRow("Bob","from",3),
                        scoreRow("#rollback","to",9),scoreRow("#read","readonly",1))),
                "DisplaySlots",row("sidebar",str("to"),"list",str("from")));
    }
    private static void eq(Object got,Object want){if(!Objects.equals(got,want))throw new AssertionError(got+" != "+want);}
    private static SetScore score(String holder,String objective,int value){
        return new SetScore(holder,objective,value,Optional.empty(),Optional.empty());
    }
    private static CompoundTag feedback(List<byte[]> replies)throws IOException{
        var result=(CompoundTag)PlayChatPresentation.decodeSystem(replies.getFirst()).content();
        if(result.children().get("extra") instanceof ListTag extra)result=(CompoundTag)extra.elements().getFirst();
        return result;
    }
    private static Tag arg(CompoundTag tag,int i){
        return calcite.command.BlockSavedText.unwrap(((ListTag)tag.children().get("with")).elements().get(i));
    }
    private static List<Tag> savedRows(Path file)throws Exception{
        var data=(CompoundTag)((CompoundTag)WorldTimeFiles.document(WorldTimeFiles.Image.capture(file)).tag()).children().get("data");
        return ((ListTag)data.children().get("PlayerScores")).elements();
    }
    private static void lockedRow(Path file,String h,String o,int value)throws Exception{
        var matches=savedRows(file).stream().map(CompoundTag.class::cast).filter(t->str(h).equals(t.children().get("Name"))&&str(o).equals(t.children().get("Objective"))).toList();
        eq(matches.size(),1);
        var fields=matches.getFirst().children();
        eq(fields.get("Locked"),new ByteTag((byte)1));
        eq(fields.get("Score"),value==0?null:new IntTag(value));
        eq(fields.size(),value==0?3:4);
        // Source score_tag's native JavaHashMap insertion order.
        var expected=new HashMap<String,Tag>();expected.put("Name",str(h));expected.put("Objective",str(o));
        if(value!=0)expected.put("Score",new IntTag(value));
        expected.put("Locked",new ByteTag((byte)1));
        eq(HexFormat.of().formatHex(NbtCodec.writeNetwork(matches.getFirst())),
                HexFormat.of().formatHex(NbtCodec.writeNetwork(new CompoundTag(expected))));
    }
    private static final class Runner {
        final SavedWorldStart owner;final StockScoreboardCommands board;final Access access=new Access();
        final Path file;final MessageDigest wire=MessageDigest.getInstance("SHA-256");
        int tick,writes,packets;
        Runner(SavedWorldStart owner,Path file)throws Exception{this.owner=owner;this.file=file;board=StockScoreboardCommands.open(owner);}
        void expect(String command,List<PreparedCohortService.Player> players,String key,boolean changed,Integer total,SetScore... expected)throws Exception{
            byte[] before=Files.readAllBytes(file);owner.rescueTick(++tick);
            var result=feedback(board.execute(command,2,true,ALICE,players,access).orElseThrow(()->new AssertionError(command)));
            eq(result.children().get("translate"),str(key));
            if(total!=null)eq(arg(result,2),new IntTag(total));
            eq(access.packets.size(),expected.length);
            for(int i=0;i<expected.length;i++){
                var raw=access.packets.get(i);
                if(!Arrays.equals(raw,expected[i].encode()))throw new AssertionError(command+": "+PlayScoreboardPackets.decode(raw)+" != "+expected[i]);
                wire.update(raw);packets++;
            }
            eq(!Arrays.equals(before,Files.readAllBytes(file)),changed);
            if(changed)writes++;
            access.packets.clear();
        }
        void op(String target,String to,String op,String source,String from,boolean changed,int total,SetScore... expected)throws Exception{
            expect("scoreboard players operation "+target+" "+to+" "+op+" "+source+" "+from,
                    PLAYERS,"commands.scoreboard.players.operation.success.single",changed,total,expected);
        }
        void fail(String command,List<PreparedCohortService.Player> players,String key)throws Exception{
            expect(command,players,key,false,null);
        }
    }
    public static void main(String[] args)throws Exception{
        var temp=Files.createTempDirectory("native-score-touch");
        try{
            Path root=Files.createDirectory(temp.resolve("world")),logs=Files.createDirectory(temp.resolve("logs"));
            SavedWorldStartTest.setUp(root);Path file=root.resolve(KEY);
            WorldTimeFiles.writeSavedData(WorldTimeFiles.Image.capture(file),fixture(),ignored->{});
            byte[] finalBytes;
            try(var owner=SavedWorldStart.openWithRescueJournal(root,logs,"world",8L<<20)){
                var r=new Runner(owner,file);
                // A source score is made by touch, never sent merely
                // because it was read (even if its objective is tracked).
                r.op("#one","to","+=","#missing","from",true,5);lockedRow(file,"#missing","from",0);
                r.op("#one","to","+=","#missing","from",false,5);
                r.op("#new","to","=","#missing","from",true,0,score("#new","to",0));lockedRow(file,"#new","to",0);
                r.op("#both","to","><","#swap","from",true,0,score("#both","to",0),score("#swap","from",0));
                lockedRow(file,"#both","to",0);lockedRow(file,"#swap","from",0);
                r.op("#one","to","><","#newSource","from",true,0,score("#one","to",0),score("#newSource","from",5));
                lockedRow(file,"#newSource","from",5);
                // Target/source alias: the source access isn't fresh
                // after the target touch, so send the zero exactly once.
                r.op("#alias","to","><","#alias","to",true,0,score("#alias","to",0));lockedRow(file,"#alias","to",0);
                r.op("#alias","to","><","#alias","to",false,0);
                // Fresh target is set by each source access in join order;
                // the first source's zero consumes freshness before 3.
                r.op("#multi","to","+=","@a","from",true,3,score("#multi","to",0),score("#multi","to",3));
                lockedRow(file,"#multi","to",3);lockedRow(file,"Alice","from",0);
                r.op("#hidden","hidden","+=","@a","from",true,3);lockedRow(file,"#hidden","hidden",3);
                r.op("#hidden","hidden","<","#missing","from",true,0);lockedRow(file,"#hidden","hidden",0);
                // Fresh source after a prior target touch, but no swap
                // and both untracked: both physical rows, no packets.
                r.op("#newhidden","hidden","=","#hidSource","hidden",true,0);
                lockedRow(file,"#newhidden","hidden",0);lockedRow(file,"#hidSource","hidden",0);
                // Fresh staged target plus division by a newly touched
                // zero must not cross the Java durability fence.
                r.fail("scoreboard players operation #failed to /= #failedSource from",PLAYERS,"arguments.operation.div0");
                eq(owner.scoreReader().score("#failed","to"),OptionalInt.empty());
                eq(owner.scoreReader().score("#failedSource","from"),OptionalInt.empty());
                // A nonzero first source really changes a staged score;
                // failure on the next source still publishes nothing.
                r.fail("scoreboard players operation #rollback to /= @a from",REVERSE,"arguments.operation.div0");
                eq(owner.scoreReader().score("#rollback","to"),OptionalInt.of(9));
                r.fail("scoreboard players operation #one to >< #read readonly",PLAYERS,"commands.scoreboard.objectives.modify.readonly");
                eq(owner.scoreReader().score("#read","readonly"),OptionalInt.of(1));
                eq(r.board.execute("scoreboard players operation #blocked to = #missing from",1,true,ALICE,PLAYERS,r.access).isEmpty(),true);
                eq(owner.scoreReader().score("#blocked","to"),OptionalInt.empty());
                finalBytes=Files.readAllBytes(file);eq(r.writes,9);eq(r.packets,8);
                StockStorageLootJournalWitness.verifyKey(logs,file,KEY,9);
                if(Files.getFileStore(file).supportsFileAttributeView("posix")){
                    var mode=Files.getPosixFilePermissions(file);
                    try{
                        Files.setPosixFilePermissions(file,Set.of(PosixFilePermission.OWNER_READ));
                        if(!Files.isWritable(file)){
                            owner.rescueTick(++r.tick);
                            try{r.board.execute("scoreboard players operation #refused to >< #refusedSource from",2,true,ALICE,PLAYERS,r.access);throw new AssertionError("readonly touch accepted");}
                            catch(IOException expected){}
                            eq(r.access.packets.size(),0);eq(Arrays.equals(finalBytes,Files.readAllBytes(file)),true);
                            eq(owner.scoreReader().score("#refused","to"),OptionalInt.empty());
                            eq(owner.scoreReader().score("#refusedSource","from"),OptionalInt.empty());
                        }
                    }finally{Files.setPosixFilePermissions(file,mode);}
                }
                System.out.println("native ordinary score touches: "+r.packets+" exact changed score bodies, "+r.writes+
                        " journal records, source-only zero, alias, multi-source and refusals; wire SHA256 "+HexFormat.of().formatHex(r.wire.digest()));
            }
            try(var owner=SavedWorldStart.open(root)){
                eq(Arrays.equals(finalBytes,Files.readAllBytes(file)),true);
                eq(owner.scoreReader().score("#missing","from"),OptionalInt.of(0));
                eq(owner.scoreReader().score("#multi","to"),OptionalInt.of(3));
                eq(owner.scoreReader().score("Alice","from"),OptionalInt.of(0));
                eq(owner.scoreReader().score("#newSource","from"),OptionalInt.of(5));
                eq(owner.scoreReader().score("#newhidden","hidden"),OptionalInt.of(0));
                eq(owner.scoreReader().score("#hidSource","hidden"),OptionalInt.of(0));
                eq(owner.scoreReader().score("#refused","to"),OptionalInt.empty());
                lockedRow(file,"#missing","from",0);lockedRow(file,"#newSource","from",5);lockedRow(file,"#alias","to",0);
            }
        }finally{try(var files=Files.walk(temp)){for(Path p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
