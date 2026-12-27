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
import java.security.MessageDigest;
import java.util.*;

/** Native new-objective/score codecs and static scoreboard feedback on the actual owner. */
public final class StockScoreStaticFeedbackOwnerTest {
    private static final String KEY="data/minecraft/scoreboard.dat",ROOT="commands.scoreboard.";
    private static final PreparedCohortService.Player ALICE=player("Alice",1),BOB=player("Bob",2);
    private static final List<PreparedCohortService.Player> PLAYERS=List.of(ALICE,BOB);
    private static PreparedCohortService.Player player(String name,int id){
        var pos=new Vec3(id,64,0);var zero=new Vec3(0,0,0);
        var physics=new AuthoritativeMovement.Physics(pos,zero,true,false,false,false,null,false);
        var motion=new AuthoritativeMovement.Snapshot(physics,new AuthoritativeMovement.Angles(0,0),
                AuthoritativeMovement.Profile.SURVIVAL,pos,pos,zero,0,0,0,false,0,true,false);
        return new PreparedCohortService.Player(new UUID(0,id),name,id,"minecraft:overworld",motion).withSelectorOrder(id,id);
    }
    private static StringTag str(String s){return new StringTag(s);}
    private static IntTag n(int value){return new IntTag(value);}
    private static CompoundTag table(Object... fields){
        var map=new HashMap<String,Tag>();for(int i=0;i<fields.length;i+=2)map.put((String)fields[i],(Tag)fields[i+1]);return new CompoundTag(map);
    }
    private static CompoundTag translate(String key,Tag... values){
        var map=new HashMap<String,Tag>();map.put("translate",str(key));
        if(values.length!=0){
            boolean strings=Arrays.stream(values).allMatch(t->t.type()==8);
            var args=new ArrayList<Tag>();for(Tag value:values)args.add(strings||value instanceof CompoundTag?value:new CompoundTag(Map.of("",value)));
            map.put("with",new ListTag(strings?8:10,args));
        }
        return new CompoundTag(map);
    }
    private static CompoundTag success(String key,Tag... args){return translate(ROOT+key,args);}
    private static Tag hover(String name){return table("action",str("show_text"),"value",str(name));}
    private static final Tag POINTS=table("text",str("Points"),"color",str("gold"));
    private static final Tag HEALTH=str("Health"),QUEST=str("quest");
    private static Tag shown(String objective){
        Tag inner=switch(objective){
            case "pts"->table("text",str("Points"),"color",str("gold"),"hover_event",hover("pts"));
            case "hp"->table("text",HEALTH,"hover_event",hover("hp"));
            case "quest"->table("text",QUEST,"hover_event",hover("quest"));
            default->throw new AssertionError(objective);
        };
        return translate("chat.square_brackets",inner);
    }
    private static Tag playerShown(String name){
        return table("text",str(name),"click_event",table("action",str("suggest_command"),"command",str("/tell "+name+" ")),
                "hover_event",hover(name),"insertion",str(name));
    }
    private static CompoundTag objective(String name,String criteria,Tag title,boolean hearts){
        var map=new HashMap<String,Tag>();map.put("Name",str(name));if(!criteria.equals("dummy"))map.put("CriteriaName",str(criteria));
        map.put("DisplayName",title);if(hearts)map.put("RenderType",str("hearts"));return new CompoundTag(map);
    }
    private static CompoundTag scoreRow(String h,String o,int value,boolean locked,Tag display,Tag format){
        var map=new HashMap<String,Tag>();map.put("Name",str(h));map.put("Objective",str(o));if(value!=0)map.put("Score",n(value));
        if(locked)map.put("Locked",new ByteTag((byte)1));if(display!=null)map.put("display",display);if(format!=null)map.put("format",format);
        return new CompoundTag(map);
    }
    private static SetObjective add(String name,Tag title,Render render){
        return new SetObjective(name,new Add(new ObjectiveView(title,render,Optional.empty())));
    }
    private static SetObjective update(String name,Tag title,Render render){
        return new SetObjective(name,new Update(new ObjectiveView(title,render,Optional.empty())));
    }
    private static SetDisplayObjective slot(DisplaySlot slot,String name){return new SetDisplayObjective(slot,Optional.of(name));}
    private static SetScore score(String h,String o,int value){return new SetScore(h,o,value,Optional.empty(),Optional.empty());}
    private static void eq(Object x,Object y){if(!Objects.equals(x,y))throw new AssertionError(x+" != "+y);}
    private static CompoundTag data(Path file)throws Exception{
        return (CompoundTag)((CompoundTag)WorldTimeFiles.document(WorldTimeFiles.Image.capture(file)).tag()).children().get("data");
    }
    private static void exactRow(Path file,String field,CompoundTag expected)throws Exception{
        var matches=((ListTag)data(file).children().get(field)).elements().stream().map(CompoundTag.class::cast)
                .filter(t->Objects.equals(t.children().get("Name"),expected.children().get("Name"))
                        &&Objects.equals(t.children().get("Objective"),expected.children().get("Objective"))).toList();
        eq(matches.size(),1);eq(matches.getFirst(),expected);
        eq(HexFormat.of().formatHex(NbtCodec.writeNetwork(matches.getFirst())),
                HexFormat.of().formatHex(NbtCodec.writeNetwork(expected)));
    }
    private static final class Access implements PreparedCohortService.CommandAccess {
        final List<byte[]> packets=new ArrayList<>();
        public boolean give(List<UUID> ids,ScalarItemStacks.Stack item,int amount){throw new AssertionError();}
        public void broadcast(List<byte[]> packets){this.packets.addAll(packets);}
    }
    private static final class Runner {
        final SavedWorldStart owner;final StockScoreboardCommands board;final Path file;final Access access=new Access();
        int tick,writes,scoreBodies,feedbackBodies;
        final MessageDigest scoreWire=MessageDigest.getInstance("SHA-256"),feedbackWire=MessageDigest.getInstance("SHA-256");
        Runner(SavedWorldStart owner,Path file)throws Exception{this.owner=owner;this.file=file;board=StockScoreboardCommands.open(owner);}
        void run(String command,Tag feedback,boolean changed,Packet... expected)throws Exception{
            byte[] before=Files.exists(file)?Files.readAllBytes(file):null;owner.rescueTick(++tick);
            var result=board.execute(command,2,true,ALICE,PLAYERS,access).orElseThrow(()->new AssertionError(command));
            eq(result.size(),1);eq(PlayChatPresentation.decodeSystem(result.getFirst()).content(),feedback);
            byte[] ref=new PlayChatPresentation.SystemMessage(feedback,false).encode();
            if(!Arrays.equals(result.getFirst(),ref))throw new AssertionError("raw feedback "+command+"\n"+
                    HexFormat.of().formatHex(result.getFirst())+"\n"+HexFormat.of().formatHex(ref));
            feedbackWire.update(ref);feedbackBodies++;
            eq(access.packets.size(),expected.length);
            for(int i=0;i<expected.length;i++){
                var raw=access.packets.get(i);eq(PlayScoreboardPackets.decode(raw),expected[i]);
                if(!Arrays.equals(raw,expected[i].encode()))throw new AssertionError("raw scoreboard "+command);
                scoreWire.update(raw);scoreBodies++;
            }
            access.packets.clear();
            eq(!Arrays.equals(before,Files.exists(file)?Files.readAllBytes(file):null),changed);
            if(changed)writes++;
        }
        void failure(String command,String key)throws Exception{
            byte[] before=Files.readAllBytes(file);owner.rescueTick(++tick);
            var result=board.execute(command,2,true,ALICE,PLAYERS,access).orElseThrow();
            var error=(CompoundTag)PlayChatPresentation.decodeSystem(result.getFirst()).content();
            var message=(CompoundTag)((ListTag)error.children().get("extra")).elements().getFirst();
            eq(message.children().get("translate"),str(key));
            eq(access.packets.size(),0);eq(Arrays.equals(before,Files.readAllBytes(file)),true);
        }
    }
    public static void main(String[] args)throws Exception{
        var temp=Files.createTempDirectory("native-score-static-feedback");
        try{
            Path root=Files.createDirectory(temp.resolve("world")),logs=Files.createDirectory(temp.resolve("logs"));
            SavedWorldStartTest.setUp(root);Path file=root.resolve(KEY);byte[] finalBytes;
            try(var owner=SavedWorldStart.openWithRescueJournal(root,logs,"world",8L<<20)){
                var r=new Runner(owner,file);
                r.run("scoreboard objectives add hp health \"Health\"",success("objectives.add.success",shown("hp")),true);
                exactRow(file,"Objectives",objective("hp","health",HEALTH,true));
                r.run("scoreboard objectives add pts dummy {text:\"Points\",color:\"gold\"}",success("objectives.add.success",shown("pts")),true);
                exactRow(file,"Objectives",objective("pts","dummy",POINTS,false));
                r.run("scoreboard objectives add quest trigger",success("objectives.add.success",shown("quest")),true);
                exactRow(file,"Objectives",objective("quest","trigger",QUEST,false));
                // Health starts as hearts, even though criteria gameplay
                // updates are not part of this static owner slice.
                eq(HexFormat.of().formatHex(add("hp",HEALTH,Render.HEARTS).encode()),"6d026870000800064865616c74680100");
                r.run("scoreboard objectives setdisplay sidebar hp",success("objectives.display.set",str("sidebar"),HEALTH),true,
                        add("hp",HEALTH,Render.HEARTS),slot(DisplaySlot.SIDEBAR,"hp"));
                r.run("scoreboard objectives setdisplay sidebar pts",success("objectives.display.set",str("sidebar"),POINTS),true,
                        new SetObjective("hp",Remove.INSTANCE),add("pts",POINTS,Render.INTEGER),slot(DisplaySlot.SIDEBAR,"pts"));
                r.run("scoreboard objectives setdisplay list quest",success("objectives.display.set",str("list"),QUEST),true,
                        add("quest",QUEST,Render.INTEGER),slot(DisplaySlot.LIST,"quest"));
                // Native tracker counts nonzero scores, not actual writes.
                var zero=success("players.set.success.multiple",shown("pts"),n(0),n(0));
                r.run("scoreboard players set #score pts 0",zero,true,score("#score","pts",0));
                exactRow(file,"PlayerScores",scoreRow("#score","pts",0,true,null,null));
                r.run("scoreboard players set #score pts 0",zero,false);
                r.run("scoreboard players set Alice pts 8",success("players.set.success.single",shown("pts"),playerShown("Alice"),n(8)),true,score("Alice","pts",8));
                exactRow(file,"PlayerScores",scoreRow("Alice","pts",8,true,null,null));
                r.run("scoreboard players set @a pts 0",zero,true,score("Alice","pts",0),score("Bob","pts",0));
                exactRow(file,"PlayerScores",scoreRow("Bob","pts",0,true,null,null));
                r.run("scoreboard players add Alice pts 0",success("players.add.success.single",n(0),shown("pts"),playerShown("Alice"),n(0)),false);
                r.run("scoreboard players add #score pts 4",success("players.add.success.single",n(4),shown("pts"),str("#score"),n(4)),true,score("#score","pts",4));
                r.run("scoreboard players remove #score pts 5",success("players.remove.success.single",n(5),shown("pts"),str("#score"),n(-1)),true,score("#score","pts",-1));
                r.run("scoreboard players get #score pts",success("players.get.success",str("#score"),n(-1),shown("pts")),false);
                r.run("scoreboard players get alice pts",success("players.get.success",playerShown("Alice"),n(0),shown("pts")),false);
                r.run("scoreboard players display name #visual pts \"name\"",success("players.display.name.set.success.single",str("name"),str("#visual"),shown("pts")),true,
                        new SetScore("#visual","pts",0,Optional.of(str("name")),Optional.empty()));
                exactRow(file,"PlayerScores",scoreRow("#visual","pts",0,true,str("name"),null));
                r.run("scoreboard players display numberformat #fmt pts blank",success("players.display.numberFormat.set.success.single",str("#fmt"),shown("pts")),true,
                        new SetScore("#fmt","pts",0,Optional.empty(),Optional.of(Blank.INSTANCE)));
                exactRow(file,"PlayerScores",scoreRow("#fmt","pts",0,true,null,table("type",str("minecraft:blank"))));
                r.run("scoreboard players enable #unlock quest",success("players.enable.success.single",shown("quest"),str("#unlock")),true,score("#unlock","quest",0));
                exactRow(file,"PlayerScores",scoreRow("#unlock","quest",0,false,null,null));
                r.run("scoreboard players operation #score pts += #visual pts",success("players.operation.success.single",shown("pts"),str("#score"),n(-1)),false);
                r.run("scoreboard players reset #fmt pts",success("players.reset.specific.single",shown("pts"),str("#fmt")),true,new ResetScore("#fmt",Optional.empty()));
                r.run("scoreboard objectives modify pts displayautoupdate true",success("objectives.modify.displayAutoUpdate.enable",str("pts"),shown("pts")),true,
                        update("pts",POINTS,Render.INTEGER));
                r.run("scoreboard objectives modify hp rendertype integer",success("objectives.modify.rendertype",shown("hp")),true);
                r.run("scoreboard objectives setdisplay below_name hp",success("objectives.display.set",str("below_name"),HEALTH),true,
                        add("hp",HEALTH,Render.INTEGER),slot(DisplaySlot.BELOW_NAME,"hp"));
                r.run("scoreboard objectives modify hp rendertype hearts",success("objectives.modify.rendertype",shown("hp")),true,
                        update("hp",HEALTH,Render.HEARTS));
                r.run("scoreboard objectives remove quest",success("objectives.remove.success",shown("quest")),true,new SetObjective("quest",Remove.INSTANCE));
                r.failure("scoreboard players set Alice hp 2","commands.scoreboard.objectives.modify.readonly");
                r.failure("scoreboard players get #unknown pts","commands.scoreboard.players.get.null");
                eq(r.board.execute("scoreboard players set Alice pts 2",1,true,ALICE,PLAYERS,r.access).isEmpty(),true);
                eq(r.board.execute("scoreboard players get #score pts",2,false,ALICE,PLAYERS,r.access).orElseThrow().size(),0);
                finalBytes=Files.readAllBytes(file);eq(r.writes,20);eq(r.feedbackBodies,25);eq(r.scoreBodies,22);
                StockStorageLootJournalWitness.verifyKey(logs,file,KEY,r.writes);
                System.out.println("native static score feedback "+r.feedbackBodies+" exact bodies; scoreboard "+r.scoreBodies+
                        " exact action bodies; "+r.writes+" journal records; sha256 "+HexFormat.of().formatHex(r.feedbackWire.digest())+
                        " / "+HexFormat.of().formatHex(r.scoreWire.digest()));
            }
            try(var owner=SavedWorldStart.open(root)){
                eq(Arrays.equals(finalBytes,Files.readAllBytes(file)),true);eq(owner.scoreReader().score("#score","pts"),OptionalInt.of(-1));
                eq(owner.scoreReader().score("Bob","pts"),OptionalInt.of(0));
                eq(owner.scoreReader().score("#unlock","quest"),OptionalInt.empty());
                var board=StockScoreboardCommands.open(owner);var access=new Access();
                var reply=board.execute("scoreboard players get #score pts",2,true,ALICE,PLAYERS,access).orElseThrow();
                eq(Arrays.equals(reply.getFirst(),new PlayChatPresentation.SystemMessage(success("players.get.success",str("#score"),n(-1),shown("pts")),false).encode()),true);
                eq(access.packets.size(),0);eq(Arrays.equals(finalBytes,Files.readAllBytes(file)),true);
                var health=board.joinSnapshot().stream().map(raw->{try{return PlayScoreboardPackets.decode(raw);}catch(IOException e){throw new AssertionError(e);}})
                        .filter(p->p instanceof SetObjective o&&o.objective().equals("hp")).toList();
                eq(health,List.of(add("hp",HEALTH,Render.HEARTS)));
            }
        }finally{try(var files=Files.walk(temp)){for(Path p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
