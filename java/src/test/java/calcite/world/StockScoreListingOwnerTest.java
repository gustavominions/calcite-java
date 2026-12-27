package calcite.world;

import calcite.command.BlockSavedText;
import calcite.game.AuthoritativeMovement;
import calcite.game.Vec3;
import calcite.runtime.PreparedCohortService;
import calcite.runtime.StockScoreboardCommands;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;

/** Native list-objective/holder/score feedback on the actual saved owner. */
public final class StockScoreListingOwnerTest {
    private static final String KEY="data/minecraft/scoreboard.dat";
    private static final PreparedCohortService.Player ALICE=player("Alice",1);
    private static PreparedCohortService.Player player(String name,int id){
        var pos=new Vec3(id,64,0);var zero=new Vec3(0,0,0);
        var physics=new AuthoritativeMovement.Physics(pos,zero,true,false,false,false,null,false);
        var motion=new AuthoritativeMovement.Snapshot(physics,new AuthoritativeMovement.Angles(0,0),
                AuthoritativeMovement.Profile.SURVIVAL,pos,pos,zero,0,0,0,false,0,true,false);
        return new PreparedCohortService.Player(new UUID(0,id),name,id,"minecraft:overworld",motion).withSelectorOrder(id,id);
    }
    private static final class Access implements PreparedCohortService.CommandAccess {
        int broadcasts;
        public boolean give(List<UUID> ids,ScalarItemStacks.Stack stack,int count){throw new AssertionError();}
        @Override public void broadcast(List<byte[]> packets){broadcasts+=packets.size();}
    }
    private static void eq(Object got,Object expected){if(!Objects.equals(got,expected))throw new AssertionError(got+" != "+expected);}
    private static StringTag str(String s){return new StringTag(s);}
    private static CompoundTag row(Object... pairs){
        var fields=new LinkedHashMap<String,Tag>();for(int i=0;i<pairs.length;i+=2)fields.put((String)pairs[i],(Tag)pairs[i+1]);return new CompoundTag(fields);
    }
    private static CompoundTag table(Object... pairs){
        var fields=new HashMap<String,Tag>();for(int i=0;i<pairs.length;i+=2)fields.put((String)pairs[i],(Tag)pairs[i+1]);return new CompoundTag(fields);
    }
    private static CompoundTag score(String h,String o,int n){
        return row("Name",str(h),"Objective",str(o),"Score",new IntTag(n));
    }
    private static CompoundTag obj(String n,Tag title){
        return row("Name",str(n),"CriteriaName",str("dummy"),"DisplayName",title);
    }
    private static CompoundTag fixture(){
        return row("Objectives",new ListTag(10,List.of(obj("z",row("text",str("Z"),"color",str("red"),"bold",new ByteTag((byte)1))),
                        obj("Aa",str("Aa title")),obj("BB",str("BB title")),obj("a",str("A")))),
                "PlayerScores",new ListTag(10,List.of(score("#Aa","BB",-9),score("#BB","Aa",2),score("#Aa","a",0),
                        score("#z","z",22),score("#Aa","z",2147483647),score("#a","a",-2147483648),score("Alice","BB",4))),
                "DisplaySlots",row("sidebar",str("a")));
    }
    private static CompoundTag translation(String key,Tag... args){
        var fields=new HashMap<String,Tag>();fields.put("translate",str(key));
        if(args.length!=0){
            // Native Component/NbtOps mixed-list encoding; construct the
            // homogeneous compound list explicitly in this reference.
            var list=new ArrayList<Tag>();
            boolean strings=Arrays.stream(args).allMatch(t->t.type()==8);
            for(Tag t:args)list.add(strings||t instanceof CompoundTag?t:row("",t));
            fields.put("with",new ListTag(strings?8:10,list));
        }
        return new CompoundTag(fields);
    }
    private static CompoundTag shown(String n){
        var hover=table("action",str("show_text"),"value",str(n));
        return translation("chat.square_brackets",n.equals("z")?
                table("text",str("Z"),"color",str("red"),"bold",new ByteTag((byte)1),"hover_event",hover):
                table("text",str(switch(n){case "Aa"->"Aa title";case "BB"->"BB title";case "a"->"A";default->n;}),"hover_event",hover));
    }
    private static Tag list(Tag... args){
        if(args.length==1)return args[0];
        var parts=new ArrayList<Tag>();
        for(Tag t:args){
            if(!parts.isEmpty())parts.add(table("text",str(", "),"color",str("gray")));
            parts.add(t instanceof CompoundTag?t:row("",t));
        }
        return table("text",str(""),"extra",new ListTag(10,parts));
    }
    private static CompoundTag summary(String type,Tag... args){return translation("commands.scoreboard."+type,args);}
    private static CompoundTag entry(String o,int n){return summary("players.list.entity.entry",shown(o),new IntTag(n));}
    private static List<byte[]> run(StockScoreboardCommands board,String command,int permission,boolean feedback,Access access)throws Exception{
        return board.execute(command,permission,feedback,ALICE,List.of(ALICE),access).orElseThrow(()->new AssertionError(command));
    }
    private static void check(MessageDigest digest,StockScoreboardCommands board,Access access,String command,Tag... expected)throws Exception{
        var actual=run(board,command,2,true,access);eq(actual.size(),expected.length);
        for(int i=0;i<expected.length;i++){
            byte[] body=actual.get(i),reference=new PlayChatPresentation.SystemMessage(expected[i],false).encode();
            eq(PlayChatPresentation.decodeSystem(body).content(),expected[i]);
            if(!Arrays.equals(body,reference))throw new AssertionError("native field order "+command+" "+i+
                    "\n"+HexFormat.of().formatHex(body)+"\n"+HexFormat.of().formatHex(reference));
            digest.update(body);
        }
        eq(access.broadcasts,0);
    }
    private static void unchanged(Path file,byte[] before,Access access)throws Exception{
        eq(Arrays.equals(before,Files.readAllBytes(file)),true);eq(access.broadcasts,0);
    }
    public static void main(String[] args)throws Exception{
        var temp=Files.createTempDirectory("native-score-list");
        try{
            Path root=Files.createDirectory(temp.resolve("world")),logs=Files.createDirectory(temp.resolve("logs"));
            SavedWorldStartTest.setUp(root);Path file=root.resolve(KEY);
            WorldTimeFiles.writeSavedData(WorldTimeFiles.Image.capture(file),fixture(),ignored->{});
            byte[] before=Files.readAllBytes(file),finalBytes;
            var digest=MessageDigest.getInstance("SHA-256");var access=new Access();
            try(var owner=SavedWorldStart.openWithRescueJournal(root,logs,"world",8L<<20)){
                var board=StockScoreboardCommands.open(owner);
                // Native OpenHashMap(16,.5) hash slots (0..31): z26,
                // Aa12, BB13 (collision), a28. Iterator scans downward.
                check(digest,board,access,"scoreboard objectives list",
                        summary("objectives.list.success",new IntTag(4),list(shown("a"),shown("z"),shown("BB"),shown("Aa"))));
                // Native holders() reverses the descending iterator:
                // #Aa2,#BB3,#a10,#z17,Alice18 (collision).
                check(digest,board,access,"scoreboard players list",
                        summary("players.list.success",new IntTag(5),list(str("#Aa"),str("#BB"),str("#a"),str("#z"),str("Alice"))));
                check(digest,board,access,"scoreboard players list #Aa",
                        summary("players.list.entity.success",str("#Aa"),new IntTag(3)),entry("BB",-9),entry("a",0),entry("z",2147483647));
                check(digest,board,access,"scoreboard players list #a",
                        summary("players.list.entity.success",str("#a"),new IntTag(1)),entry("a",-2147483648));
                check(digest,board,access,"scoreboard players list #unknown",summary("players.list.entity.empty",str("#unknown")));
                // Existing admitted literal online player uses native feedback
                // display name hover, not the raw name; no additional audience.
                var live=run(board,"scoreboard players list alice",2,true,access);
                eq(live.size(),2);
                var header=(CompoundTag)PlayChatPresentation.decodeSystem(live.getFirst()).content();
                var name=(CompoundTag)BlockSavedText.unwrap(((ListTag)header.children().get("with")).elements().getFirst());
                eq(name.children().get("text"),str("Alice"));
                eq(name.children().get("hover_event"),table("action",str("show_text"),"value",str("Alice")));
                eq(PlayChatPresentation.decodeSystem(live.get(1)).content(),entry("BB",4));
                for(String command:List.of("scoreboard objectives list","scoreboard players list","scoreboard players list #Aa")){
                    eq(run(board,command,2,false,access).size(),0);
                    eq(board.execute(command,1,true,ALICE,List.of(ALICE),access).isEmpty(),true);
                }
                unchanged(file,before,access);
                // Mutation remains on the old physical path; reads before
                // and after it must never add durable or outgoing packets.
                owner.rescueTick(11);run(board,"scoreboard players reset #Aa BB",2,true,access);
                eq(access.broadcasts,0); // BB untracked and holder kept
                owner.rescueTick(12);run(board,"scoreboard objectives remove Aa",2,true,access);
                eq(access.broadcasts,0);
                finalBytes=Files.readAllBytes(file);
                check(digest,board,access,"scoreboard players list #BB",summary("players.list.entity.empty",str("#BB")));
                check(digest,board,access,"scoreboard players list #Aa",
                        summary("players.list.entity.success",str("#Aa"),new IntTag(2)),entry("a",0),entry("z",2147483647));
                unchanged(file,finalBytes,access);
                StockStorageLootJournalWitness.verifyKey(logs,file,KEY,2);
                // Members whose final objective was removed survive in the
                // running native holder table, but have no saved score row.
                check(digest,board,access,"scoreboard players list",
                        summary("players.list.success",new IntTag(5),list(str("#Aa"),str("#BB"),str("#a"),str("#z"),str("Alice"))));
            }
            try(var owner=SavedWorldStart.open(root)){
                var board=StockScoreboardCommands.open(owner);
                check(digest,board,access,"scoreboard objectives list",
                        summary("objectives.list.success",new IntTag(3),list(shown("a"),shown("z"),shown("BB"))));
                check(digest,board,access,"scoreboard players list",
                        summary("players.list.success",new IntTag(4),list(str("#Aa"),str("#a"),str("#z"),str("Alice"))));
                check(digest,board,access,"scoreboard players list #Aa",
                        summary("players.list.entity.success",str("#Aa"),new IntTag(2)),entry("a",0),entry("z",2147483647));
                unchanged(file,finalBytes,access);
            }
            System.out.println("native scoreboard listing: ordered objective/holder components and individual signed entries, quiet/gate, two exact journal records and cold bytes; feedback sha "+HexFormat.of().formatHex(digest.digest()));
        }finally{try(var files=Files.walk(temp)){for(Path p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
