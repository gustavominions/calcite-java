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

/** Static native display-auto-update on the existing actual scoreboard owner. */
public final class StockScoreAutoDisplayOwnerTest {
    private static final String KEY="data/minecraft/scoreboard.dat";
    private static final PreparedCohortService.Player ALICE=player("Alice",1),BOB=player("Bob",2),CAROL=player("Carol",3);
    private static final List<PreparedCohortService.Player> PLAYERS=List.of(ALICE,BOB,CAROL);
    private static final String CHANGE="commands.scoreboard.players.",OP=CHANGE+"operation.success.single";
    private static PreparedCohortService.Player player(String name,int id){
        var pos=new Vec3(id,64,0);var zero=new Vec3(0,0,0);
        var physics=new AuthoritativeMovement.Physics(pos,zero,true,false,false,false,null,false);
        var motion=new AuthoritativeMovement.Snapshot(physics,new AuthoritativeMovement.Angles(0,0),
                AuthoritativeMovement.Profile.SURVIVAL,pos,pos,zero,0,0,0,false,0,true,false);
        return new PreparedCohortService.Player(new UUID(0,id),name,id,"minecraft:overworld",motion).withSelectorOrder(id,id);
    }
    private static StringTag str(String s){return new StringTag(s);}
    private static CompoundTag row(Object... pairs){
        var out=new LinkedHashMap<String,Tag>();for(int i=0;i<pairs.length;i+=2)out.put((String)pairs[i],(Tag)pairs[i+1]);return new CompoundTag(out);
    }
    private static CompoundTag table(Object... pairs){
        var out=new HashMap<String,Tag>();for(int i=0;i<pairs.length;i+=2)out.put((String)pairs[i],(Tag)pairs[i+1]);return new CompoundTag(out);
    }
    private static CompoundTag obj(String n,boolean follows){
        return follows?row("Name",str(n),"DisplayName",str(n),"CriteriaName",str("dummy"),"display_auto_update",new ByteTag((byte)1)):
                row("Name",str(n),"DisplayName",str(n),"CriteriaName",str("dummy"));
    }
    private static CompoundTag scoreRow(String h,String n,int v,Tag display){
        var out=new LinkedHashMap<String,Tag>();out.put("Name",str(h));out.put("Objective",str(n));if(v!=0)out.put("Score",new IntTag(v));
        if(display!=null)out.put("display",display);return new CompoundTag(out);
    }
    // Native Component.to_nbt and team_display_name, as source-written
    // static text/style/hover maps and NbtOps mixed/all-string lists.
    private static Tag shown(PreparedCohortService.Player p,boolean team,Tag prefix,Tag suffix){
        var fields=new HashMap<String,Tag>();String n=p.name();
        if(team){
            boolean allStrings=prefix instanceof StringTag&&suffix instanceof StringTag;
            var parts=allStrings?List.of(prefix,str(n),suffix):List.of(prefix instanceof CompoundTag?prefix:row("",prefix),
                    row("",str(n)),suffix instanceof CompoundTag?suffix:row("",suffix));
            fields.put("text",str(""));fields.put("extra",new ListTag(allStrings?8:10,parts));fields.put("color",str("red"));
        }else fields.put("text",str(n));
        fields.put("click_event",table("action",str("suggest_command"),"command",str("/tell "+n+" ")));
        fields.put("hover_event",table("action",str("show_entity"),"id",str("minecraft:player"),
                "uuid",new IntArrayTag(new int[]{0,0,0,(int)p.id().getLeastSignificantBits()}),"name",str(n)));
        fields.put("insertion",str(n));return new CompoundTag(fields);
    }
    private static final Tag RED_SUFFIX=table("text",str("!"),"italic",new ByteTag((byte)1));
    private static final Tag ALICE_RED=shown(ALICE,true,str("[R]"),RED_SUFFIX),ALICE_PLAIN_SUFFIX=shown(ALICE,true,str("[R]"),str("!"));
    private static final Tag BOB_NAME=shown(BOB,false,null,null),CAROL_NAME=shown(CAROL,false,null,null);
    private static CompoundTag fixture(){
        return row("Objectives",new ListTag(10,List.of(obj("auto",true),obj("fromauto",true),obj("hidden",true),obj("plain",false))),
                "PlayerScores",new ListTag(10,List.of(scoreRow("Alice","auto",4,str("old")),
                        scoreRow("Bob","auto",6,null),scoreRow("#fake","auto",7,str("explicit")),
                        scoreRow("Offline","auto",9,str("saved")),scoreRow("Alice","fromauto",2,str("stale source")),
                        scoreRow("Bob","fromauto",4,str("stale source")),scoreRow("Alice","plain",4,null))),
                "DisplaySlots",row("sidebar",str("auto"),"list",str("fromauto"),"below_name",str("plain")),
                "Teams",new ListTag(10,List.of(row("Name",str("red"),"DisplayName",str("red"),"TeamColor",str("red"),
                        "MemberNamePrefix",str("[R]"),"MemberNameSuffix",RED_SUFFIX,"Players",new ListTag(8,List.of(str("Alice")))))));
    }
    private static void eq(Object got,Object want){if(!Objects.equals(got,want))throw new AssertionError(got+" != "+want);}
    private static SetScore score(String h,String n,int v,Tag display){return new SetScore(h,n,v,Optional.ofNullable(display),Optional.empty());}
    private static CompoundTag feedback(List<byte[]> replies)throws IOException{
        var result=(CompoundTag)PlayChatPresentation.decodeSystem(replies.getFirst()).content();
        if(result.children().get("extra") instanceof ListTag extra)result=(CompoundTag)extra.elements().getFirst();
        return result;
    }
    private static final class Access implements PreparedCohortService.CommandAccess {
        final List<byte[]> packets=new ArrayList<>();
        public boolean give(List<UUID> ids,ScalarItemStacks.Stack stack,int count){throw new AssertionError();}
        @Override public void broadcast(List<byte[]> packets){this.packets.addAll(packets);}
    }
    private static CompoundTag saved(Path file,String h,String n)throws Exception{
        var data=(CompoundTag)((CompoundTag)WorldTimeFiles.document(WorldTimeFiles.Image.capture(file)).tag()).children().get("data");
        return ((ListTag)data.children().get("PlayerScores")).elements().stream().map(CompoundTag.class::cast)
                .filter(t->str(h).equals(t.children().get("Name"))&&str(n).equals(t.children().get("Objective"))).findFirst().orElseThrow();
    }
    private static void display(Path file,String h,String n,Tag shown)throws Exception{
        Tag actual=saved(file,h,n).children().get("display");eq(actual,shown);
        if(shown!=null)eq(HexFormat.of().formatHex(NbtCodec.writeNetwork(actual)),HexFormat.of().formatHex(NbtCodec.writeNetwork(shown)));
    }
    private static final class Runner {
        final SavedWorldStart owner;final StockScoreboardCommands board;final Path file;final Access access=new Access();
        final MessageDigest wire=MessageDigest.getInstance("SHA-256");int writes,tick,packets;
        Runner(SavedWorldStart owner,Path file)throws Exception{this.owner=owner;this.file=file;board=StockScoreboardCommands.open(owner);}
        void run(String com,String key,boolean changed,SetScore... expected)throws Exception{
            byte[] before=Files.readAllBytes(file);owner.rescueTick(++tick);
            var tag=feedback(board.execute(com,2,true,ALICE,PLAYERS,access).orElseThrow(()->new AssertionError(com)));
            eq(tag.children().get("translate"),str(key));eq(access.packets.size(),expected.length);
            for(int i=0;i<expected.length;i++){
                byte[] actual=access.packets.get(i);
                if(!Arrays.equals(actual,expected[i].encode()))throw new AssertionError(com+" "+i+" "+PlayScoreboardPackets.decode(actual)+" != "+expected[i]+
                        "\n"+HexFormat.of().formatHex(actual)+"\n"+HexFormat.of().formatHex(expected[i].encode()));
                wire.update(actual);packets++;
            }
            access.packets.clear();eq(!Arrays.equals(before,Files.readAllBytes(file)),changed);if(changed)writes++;
        }
        void change(String verb,String h,String n,int amount,boolean changed,SetScore... expected)throws Exception{
            run("scoreboard players "+verb+" "+h+" "+n+" "+amount,CHANGE+verb+".success."+(h.equals("*")?"multiple":"single"),changed,expected);
        }
        void op(String h,String n,String op,String from,String source,boolean changed,SetScore... expected)throws Exception{
            run("scoreboard players operation "+h+" "+n+" "+op+" "+from+" "+source,OP,changed,expected);
        }
        void editTeamSuffix()throws Exception{
            byte[] before=Files.readAllBytes(file);owner.rescueTick(++tick);
            var result=feedback(board.execute("team modify red suffix \"!\"",2,true,ALICE,PLAYERS,access).orElseThrow());
            eq(result.children().get("translate"),str("commands.team.option.suffix.success"));
            eq(access.packets.size(),1);
            eq(PlayTeamPackets.decode(access.packets.getFirst()) instanceof PlayTeamPackets.Team,true);
            access.packets.clear();eq(!Arrays.equals(before,Files.readAllBytes(file)),true);writes++;
        }
    }
    public static void main(String[] args)throws Exception{
        var temp=Files.createTempDirectory("native-score-auto");
        try{
            Path root=Files.createDirectory(temp.resolve("world")),logs=Files.createDirectory(temp.resolve("logs"));
            SavedWorldStartTest.setUp(root);Path file=root.resolve(KEY);
            WorldTimeFiles.writeSavedData(WorldTimeFiles.Image.capture(file),fixture(),ignored->{});
            byte[] finalBytes;
            try(var owner=SavedWorldStart.openWithRescueJournal(root,logs,"world",8L<<20)){
                var r=new Runner(owner,file);
                r.change("set","#fake","auto",7,false);r.change("set","Offline","auto",9,false);
                display(file,"#fake","auto",str("explicit"));display(file,"Offline","auto",str("saved"));
                // A value-equal set follows the admitted player's name.
                r.change("set","alice","auto",4,true,score("Alice","auto",4,ALICE_RED));display(file,"Alice","auto",ALICE_RED);
                r.change("set","Alice","auto",4,false);
                r.change("add","Bob","auto",0,true,score("Bob","auto",6,BOB_NAME));
                r.change("remove","Bob","auto",2,true,score("Bob","auto",4,BOB_NAME));
                // Source read alone must not update followed display.
                r.op("Alice","plain","+=","Alice","fromauto",true,score("Alice","plain",6,null));
                display(file,"Alice","fromauto",str("stale source"));
                // Equal-value swap updates only stale source display.
                r.op("Alice","auto","><","Bob","fromauto",true,score("Bob","fromauto",4,BOB_NAME));
                r.op("Alice","auto","><","Bob","fromauto",false);
                // Different values, exact target then source body order.
                r.op("Alice","auto","><","Alice","fromauto",true,score("Alice","auto",2,ALICE_RED),score("Alice","fromauto",4,ALICE_RED));
                // Aliased touch, no duplicate event for identical state.
                r.op("Alice","auto","><","Alice","auto",false);
                // Existing direct display command sets an explicit name;
                // native wildcard is named_holder, *not* player_holder.
                r.run("scoreboard players display name Alice auto \"manual\"",CHANGE+"display.name.set.success.single",true,score("Alice","auto",2,str("manual")));
                r.change("add","*","auto",0,false);display(file,"Alice","auto",str("manual"));
                r.op("Alice","auto","><","Alice","auto",true,score("Alice","auto",2,ALICE_RED));
                // Actual team's new static display is visible to the next
                // score update without any value change. All-string extra
                // list now takes its homogeneous NbtOps type 8.
                r.editTeamSuffix();
                // Ordinary admitted multi-player selection updates only
                // Alice's changed display and Carol's fresh zero score;
                // Bob's already-current value/display is silent.
                r.run("scoreboard players add @a auto 0",CHANGE+"add.success.multiple",true,
                        score("Alice","auto",2,ALICE_PLAIN_SUFFIX),score("Carol","auto",0,CAROL_NAME));
                display(file,"Alice","auto",ALICE_PLAIN_SUFFIX);
                r.change("add","@s","auto",0,false);
                r.change("add","Carol","auto",0,false);
                // New live row receives the native decorated profile; a
                // hidden followed score is saved without any body.
                display(file,"Carol","auto",CAROL_NAME);
                eq(saved(file,"Carol","auto").children().get("Locked"),new ByteTag((byte)1));
                r.change("add","Alice","hidden",0,true);
                display(file,"Alice","hidden",ALICE_PLAIN_SUFFIX);
                // Touch a missing followed source without setting it.
                r.op("Alice","plain","+=","Ghost","fromauto",true);
                display(file,"Ghost","fromauto",null);
                r.run("scoreboard players operation Alice auto /= Ghost fromauto","arguments.operation.div0",false);
                eq(owner.scoreReader().score("Alice","auto"),OptionalInt.of(2));
                eq(r.board.execute("scoreboard players set Bob auto 5",1,true,ALICE,PLAYERS,r.access).isEmpty(),true);
                finalBytes=Files.readAllBytes(file);
                // Out-of-scope dynamic qualifier keeps the old route:
                // no new live name projection or durable edit.
                var previous=r.board.snapshot();var oldShape=new ArrayList<byte[]>();
                for(byte[] raw:previous)if(PlayScoreboardPackets.decode(raw) instanceof SetObjective o)
                    oldShape.add(new SetObjective(o.objective(),Remove.INSTANCE).encode());
                oldShape.addAll(previous);
                r.board.execute("scoreboard players add @a[limit=1] auto 0",2,true,ALICE,PLAYERS,r.access).orElseThrow();
                eq(r.access.packets.size(),oldShape.size());
                for(int i=0;i<oldShape.size();i++)eq(Arrays.equals(r.access.packets.get(i),oldShape.get(i)),true);
                r.access.packets.clear();eq(Arrays.equals(finalBytes,Files.readAllBytes(file)),true);
                // Explicit auto display is stable across physical restart.
                StockStorageLootJournalWitness.verifyKey(logs,file,KEY,r.writes);
                eq(r.writes,12);eq(r.packets,11);
                if(Files.getFileStore(file).supportsFileAttributeView("posix")){
                    var mode=Files.getPosixFilePermissions(file);
                    try{
                        Files.setPosixFilePermissions(file,Set.of(PosixFilePermission.OWNER_READ));
                        if(!Files.isWritable(file)){
                            owner.rescueTick(++r.tick);
                            try{r.board.execute("scoreboard players set Bob auto 8",2,true,ALICE,PLAYERS,r.access);throw new AssertionError("readonly accepted");}
                            catch(IOException expected){}
                            eq(r.access.packets.size(),0);eq(Arrays.equals(finalBytes,Files.readAllBytes(file)),true);
                            eq(owner.scoreReader().score("Bob","auto"),OptionalInt.of(4));
                        }
                    }finally{Files.setPosixFilePermissions(file,mode);}
                }
                System.out.println("static native followed scores: "+r.packets+" exact score bodies, "+r.writes+" journal records; SHA256 "+HexFormat.of().formatHex(r.wire.digest()));
            }
            try(var owner=SavedWorldStart.open(root)){
                eq(Arrays.equals(finalBytes,Files.readAllBytes(file)),true);
                display(file,"Alice","auto",ALICE_PLAIN_SUFFIX);
                display(file,"Alice","hidden",ALICE_PLAIN_SUFFIX);
                display(file,"Alice","fromauto",ALICE_RED);
                display(file,"Bob","fromauto",BOB_NAME);
                display(file,"Carol","auto",CAROL_NAME);
                display(file,"#fake","auto",str("explicit"));display(file,"Offline","auto",str("saved"));
                display(file,"Ghost","fromauto",null);
                var board=StockScoreboardCommands.open(owner);var access=new Access();
                var out=board.execute("scoreboard players add Alice auto 0",2,true,ALICE,PLAYERS,access).orElseThrow();
                eq(feedback(out).children().get("translate"),str(CHANGE+"add.success.single"));eq(access.packets.size(),0);
                eq(Arrays.equals(finalBytes,Files.readAllBytes(file)),true);
            }
        }finally{try(var files=Files.walk(temp)){for(Path p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
