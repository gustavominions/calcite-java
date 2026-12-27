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

/** Native operate_scores for existing stock keys, exact per-iteration score deltas. */
public final class StockScoreOperationDeltaOwnerTest {
    private static final int HOLDERS=1024;
    private static final String KEY="data/minecraft/scoreboard.dat";
    private static final String SINGLE="commands.scoreboard.players.operation.success.single",MULTI="commands.scoreboard.players.operation.success.multiple";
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
    private static CompoundTag scoreRow(String holder,String objective,int value){
        return row("Name",new StringTag(holder),"Objective",new StringTag(objective),"Score",new IntTag(value));
    }
    private static CompoundTag fixture(){
        var objectives=new ArrayList<Tag>();var scores=new ArrayList<Tag>();
        for(String o:List.of("to","from","hidden","readonly","auto"))
            objectives.add(o.equals("auto")?row("Name",new StringTag(o),"DisplayName",new StringTag(o),"CriteriaName",new StringTag("dummy"),"display_auto_update",new ByteTag((byte)1)):
                    row("Name",new StringTag(o),"DisplayName",new StringTag(o),"CriteriaName",new StringTag(o.equals("readonly")?"health":"dummy")));
        for(int i=0;i<HOLDERS;i++)for(String o:List.of("to","from","hidden")){
            if(i==2&&o.equals("to"))scores.add(row("Name",new StringTag(h(i)),"Objective",new StringTag(o),"Score",new IntTag(i+1),
                    "display",new StringTag("target"),"format",row("type",new StringTag("minecraft:fixed"),"value",new StringTag("t"))));
            else if(i==4&&o.equals("from"))scores.add(row("Name",new StringTag(h(i)),"Objective",new StringTag(o),"Score",new IntTag(i+1),
                    "display",new StringTag("source"),"format",row("type",new StringTag("minecraft:blank"))));
            else scores.add(scoreRow(h(i),o,i+1));
        }
        scores.add(scoreRow("#min","to",Integer.MIN_VALUE));scores.add(scoreRow("#neg","from",-1));
        scores.add(scoreRow("#negTarget","to",-7));scores.add(scoreRow("#three","from",3));
        scores.add(scoreRow("#max","to",Integer.MAX_VALUE));scores.add(scoreRow("#one","from",1));
        scores.add(scoreRow("#multi","to",10));scores.add(scoreRow("#multi","from",2));
        scores.add(scoreRow("Alice","to",100));scores.add(scoreRow("Alice","from",3));
        scores.add(scoreRow("Bob","to",200));scores.add(scoreRow("Bob","from",4));
        scores.add(scoreRow(h(0),"readonly",6));scores.add(scoreRow(h(0),"auto",1));
        return row("Objectives",new ListTag(10,objectives),"PlayerScores",new ListTag(10,scores),
                "DisplaySlots",row("sidebar",new StringTag("to"),"list",new StringTag("from"),"below_name",new StringTag("auto")));
    }
    private static void eq(Object got,Object wanted){if(!Objects.equals(got,wanted))throw new AssertionError("values differ: "+got+" != "+wanted);}
    private static SetScore score(String holder,String objective,int value){
        boolean t=holder.equals(h(2))&&objective.equals("to"),f=holder.equals(h(4))&&objective.equals("from");
        return new SetScore(holder,objective,value,t?Optional.of(new StringTag("target")):f?Optional.of(new StringTag("source")):Optional.empty(),
                t?Optional.of(new Fixed(new StringTag("t"))):f?Optional.of(Blank.INSTANCE):Optional.empty());
    }
    private static CompoundTag feedback(List<byte[]> replies)throws Exception{
        var tag=(CompoundTag)PlayChatPresentation.decodeSystem(replies.getFirst()).content();
        if(tag.children().get("extra") instanceof ListTag extra)tag=(CompoundTag)extra.elements().getFirst();
        return tag;
    }
    private static Tag argument(CompoundTag tag,int i){
        Tag v=((ListTag)tag.children().get("with")).elements().get(i);
        return v instanceof CompoundTag wrapper&&wrapper.children().containsKey("")?wrapper.children().get(""):v;
    }
    private static final class Runner {
        final StockScoreboardCommands board;final SavedWorldStart owner;final Path file;
        final Access access=new Access();final boolean candidate;
        int count,tick,writes;long bytes;List<byte[]> last=List.of();
        Runner(SavedWorldStart owner,Path file,boolean candidate)throws Exception{this.owner=owner;this.file=file;this.candidate=candidate;board=StockScoreboardCommands.open(owner);}
        CompoundTag run(String command,String expectedKey,boolean change,List<SetScore> expected,Integer finalTotal)throws Exception{
            byte[] before=Files.readAllBytes(file);owner.rescueTick(++tick);
            var tag=feedback(board.execute(command,2,true,ALICE,PLAYERS,access).orElseThrow(()->new AssertionError(command)));
            eq(tag.children().get("translate"),new StringTag(expectedKey));
            if(candidate&&expected!=null){
                eq(access.packets.size(),expected.size());
                for(int i=0;i<expected.size();i++){
                    byte[] body=access.packets.get(i);
                    if(!Arrays.equals(body,expected.get(i).encode()))throw new AssertionError(command+" "+i+" "+PlayScoreboardPackets.decode(body)+" != "+expected.get(i));
                    eq(PlayScoreboardPackets.decode(body),expected.get(i));
                }
                if(finalTotal!=null)eq(argument(tag,2),new IntTag(finalTotal));
            }
            for(byte[] body:access.packets){count++;bytes+=body.length;}
            last=List.copyOf(access.packets);access.packets.clear();
            eq(!Arrays.equals(before,Files.readAllBytes(file)),change);if(change)writes++;
            return tag;
        }
        void op(String target,String to,String op,String source,String from,boolean change,List<SetScore> expected,Integer result)throws Exception{
            run("scoreboard players operation "+target+" "+to+" "+op+" "+source+" "+from,
                    target.equals("@a")?MULTI:SINGLE,change,expected,result);
        }
        void olderPacketShape()throws Exception{
            // The retained unsupported route is still the same full
            // stock republish, including its previous tracked objectives.
            var expected=new ArrayList<byte[]>();var snapshot=board.snapshot();
            for(byte[] body:snapshot)if(PlayScoreboardPackets.decode(body) instanceof SetObjective o)
                expected.add(new SetObjective(o.objective(),Remove.INSTANCE).encode());
            expected.addAll(snapshot);eq(last.size(),expected.size());
            for(int i=0;i<last.size();i++)eq(Arrays.equals(last.get(i),expected.get(i)),true);
        }
    }
    public static void main(String[] args)throws Exception{
        boolean candidate=args.length==0||!args[0].equals("baseline");
        var temp=Files.createTempDirectory("stock-score-operation-delta");
        try{
            Path root=Files.createDirectory(temp.resolve("world")),logs=Files.createDirectory(temp.resolve("rescue"));
            SavedWorldStartTest.setUp(root);Path file=root.resolve(KEY);
            WorldTimeFiles.writeSavedData(WorldTimeFiles.Image.capture(file),fixture(),ignored->{});
            var digest=MessageDigest.getInstance("SHA-256");String seedDigest;int packets;long bytes;
            byte[] finalBytes;
            try(var owner=SavedWorldStart.openWithRescueJournal(root,logs,"world",32L<<20)){
                var r=new Runner(owner,file,candidate);
                eq(HexFormat.of().formatHex(score(h(0),"to",3).encode()),"710323683002746f030000");
                eq(HexFormat.of().formatHex(score("#max","to",Integer.MIN_VALUE).encode()),"7104236d617802746f80808080080000");
                r.op(h(0),"to","+=",h(1),"from",true,List.of(score(h(0),"to",3)),3);digest.update(Files.readAllBytes(file));
                r.op(h(0),"to","-=",h(1),"from",true,List.of(score(h(0),"to",1)),1);digest.update(Files.readAllBytes(file));
                r.op(h(0),"to","*=",h(1),"from",true,List.of(score(h(0),"to",2)),2);digest.update(Files.readAllBytes(file));
                r.op(h(0),"to","/=",h(1),"from",true,List.of(score(h(0),"to",1)),1);digest.update(Files.readAllBytes(file));
                r.op(h(0),"to","%=",h(1),"from",false,List.of(),1);
                r.op(h(0),"to","<",h(1),"from",false,List.of(),1);
                r.op(h(0),"to",">",h(1),"from",true,List.of(score(h(0),"to",2)),2);digest.update(Files.readAllBytes(file));
                r.op(h(0),"to","=",h(1),"from",false,List.of(),2);
                r.op(h(0),"to","><",h(1),"from",false,List.of(),2);
                r.op(h(2),"to","><",h(4),"from",true,List.of(score(h(2),"to",5),score(h(4),"from",3)),5);digest.update(Files.readAllBytes(file));
                r.op("#min","to","/=","#neg","from",false,List.of(),Integer.MIN_VALUE);
                r.op("#min","to","%=","#neg","from",true,List.of(score("#min","to",0)),0);digest.update(Files.readAllBytes(file));
                r.op("#negTarget","to","/=","#three","from",true,List.of(score("#negTarget","to",-3)),-3);digest.update(Files.readAllBytes(file));
                r.op("#negTarget","to","%=","#three","from",true,List.of(score("#negTarget","to",0)),0);digest.update(Files.readAllBytes(file));
                r.op("#max","to","+=","#one","from",true,List.of(score("#max","to",Integer.MIN_VALUE)),Integer.MIN_VALUE);digest.update(Files.readAllBytes(file));
                r.op(h(3),"hidden","+=",h(5),"from",true,List.of(),10);digest.update(Files.readAllBytes(file));
                // Both selected source keys already exist; the target is
                // updated twice, and native feedback is its final 17.
                r.op("#multi","to","+=","@a","from",true,List.of(score("#multi","to",13),score("#multi","to",17)),17);digest.update(Files.readAllBytes(file));
                r.op("#multi","to","><","@a","from",true,List.of(score("#multi","to",3),score("Alice","from",17),
                        score("#multi","to",4),score("Bob","from",3)),4);digest.update(Files.readAllBytes(file));
                r.op("@a","to","><","#multi","from",true,List.of(score("Alice","to",2),score("#multi","from",100),
                        score("Bob","to",100),score("#multi","from",200)),null);digest.update(Files.readAllBytes(file));
                r.run("scoreboard players set Bob from 0",candidate?"commands.scoreboard.players.set.success.multiple":"commands.scoreboard.players.set.success.single",true,List.of(score("Bob","from",0)),null);digest.update(Files.readAllBytes(file));
                r.run("scoreboard players operation #multi to /= @a from","arguments.operation.div0",false,List.of(),null);
                eq(owner.scoreReader().score("#multi","to"),OptionalInt.of(4));eq(owner.scoreReader().score("Alice","from"),OptionalInt.of(17));
                r.run("scoreboard players operation "+h(0)+" to >< "+h(0)+" readonly","commands.scoreboard.objectives.modify.readonly",false,List.of(),null);
                r.op(h(0),"to","+=",h(0),"readonly",true,List.of(score(h(0),"to",8)),8);digest.update(Files.readAllBytes(file));
                seedDigest=HexFormat.of().formatHex(digest.digest());packets=r.count;bytes=r.bytes;
                eq(seedDigest,"4df634db0cad6d1cf8a5708c1def35c07d103eb5f881e3f99eedf4fef69840d2");
                eq(packets,candidate?23:41401);eq(bytes,candidate?336L:611909L);
                // Aliasing the exact same score key cannot create either
                // a changed target or changed source packet.
                r.op(h(0),"to","><",h(0),"to",false,List.of(),8);
                // Native touch leaves a missing ordinary source as a locked
                // zero row, but does not publish it when only read.
                r.op(h(0),"to","+=","#absent","from",candidate,List.of(),8);
                if(!candidate)r.olderPacketShape();
                eq(owner.scoreReader().score("#absent","from"),candidate?OptionalInt.of(0):OptionalInt.empty());
                // A literal fake holder provides no name update even
                // when its objective follows names; only its changed score.
                r.op(h(0),"auto","+=",h(1),"from",true,List.of(score(h(0),"auto",3)),3);
                if(!candidate)r.olderPacketShape();
                r.op("#fresh","to","=",h(1),"from",true,List.of(score("#fresh","to",2)),2);
                if(!candidate)r.olderPacketShape();
                eq(owner.scoreReader().score("#fresh","to"),OptionalInt.of(2));
                finalBytes=Files.readAllBytes(file);eq(r.writes,candidate?19:18);StockStorageLootJournalWitness.verifyKey(logs,file,KEY,candidate?19:18);
                eq(r.board.execute("scoreboard players operation "+h(0)+" to += "+h(1)+" from",1,true,ALICE,PLAYERS,r.access).isPresent(),false);
                if(Files.getFileStore(file).supportsFileAttributeView("posix")){
                    var mode=Files.getPosixFilePermissions(file);
                    try{
                        Files.setPosixFilePermissions(file,Set.of(PosixFilePermission.OWNER_READ));
                        if(!Files.isWritable(file)){
                            owner.rescueTick(++r.tick);
                            try{r.board.execute("scoreboard players operation "+h(0)+" to += "+h(1)+" from",2,true,ALICE,PLAYERS,r.access);throw new AssertionError("readonly accepted");}
                            catch(IOException refused){}
                            eq(r.access.packets.size(),0);eq(Arrays.equals(finalBytes,Files.readAllBytes(file)),true);
                            eq(owner.scoreReader().score(h(0),"to"),OptionalInt.of(8));
                            eq(argument(feedback(r.board.execute("scoreboard players get "+h(0)+" to",2,true,ALICE,PLAYERS,r.access).orElseThrow()),1),new IntTag(8));
                        }
                    }finally{Files.setPosixFilePermissions(file,mode);}
                }
                System.out.println("existing score operations, "+packets+" packet bodies / "+bytes+" bytes, "+r.writes+" exact journal records; seeded physical SHA256 "+seedDigest);
            }
            try(var owner=SavedWorldStart.open(root)){
                eq(Arrays.equals(finalBytes,Files.readAllBytes(file)),true);
                eq(owner.scoreReader().score("#multi","to"),OptionalInt.of(4));eq(owner.scoreReader().score("#multi","from"),OptionalInt.of(200));
                eq(owner.scoreReader().score(h(0),"to"),OptionalInt.of(8));eq(owner.scoreReader().score(h(0),"auto"),OptionalInt.of(3));
                eq(owner.scoreReader().score("#max","to"),OptionalInt.of(Integer.MIN_VALUE));
                eq(owner.scoreReader().score("#fresh","to"),OptionalInt.of(2));eq(owner.scoreReader().score("#absent","from"),candidate?OptionalInt.of(0):OptionalInt.empty());
            }
        }finally{try(var walk=Files.walk(temp)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
