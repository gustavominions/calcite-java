package calcite.world;

import calcite.command.BlockSavedText;
import calcite.game.AuthoritativeMovement;
import calcite.game.Vec3;
import calcite.runtime.*;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermission;
import java.util.*;
import java.io.IOException;

/** Native static visual components on a real stock team/save owner. */
public final class StockTeamVisualOwnerTest {
    private static final String KEY="data/minecraft/scoreboard.dat";
    private record Row(String command,String key,String packets,String teams){}
    private static final List<Row> ROWS=List.of(
        new Row("team add alpha \"Alpha Team\"","commands.team.add.success","7005616c70686100080005616c7068610800000800000000000300,7005616c7068610208000a416c706861205465616d08000008000000000003","[{DisplayName:\"Alpha Team\",Name:\"alpha\"}]"),
        new Row("team add blue {text:\"Blue\",color:\"blue\",bold:1b}","commands.team.add.success","7004626c756500080004626c75650800000800000000000300,7004626c7565020a080005636f6c6f720004626c7565080004746578740004426c7565010004626f6c64010008000008000000000003","[{DisplayName:\"Alpha Team\",Name:\"alpha\"},{DisplayName:{bold:1b,color:\"blue\",text:\"Blue\"},Name:\"blue\"}]"),
        new Row("team join alpha Alice","commands.team.join.success.single","7005616c706861030105416c696365","[{DisplayName:\"Alpha Team\",Name:\"alpha\",Players:[\"Alice\"]},{DisplayName:{bold:1b,color:\"blue\",text:\"Blue\"},Name:\"blue\"}]"),
        new Row("team modify alpha displayName {text:\"Alpha Team\"}","commands.team.option.name.unchanged","","[{DisplayName:\"Alpha Team\",Name:\"alpha\",Players:[\"Alice\"]},{DisplayName:{bold:1b,color:\"blue\",text:\"Blue\"},Name:\"blue\"}]"),
        new Row("team modify alpha displayName {text:\"Equipe 🌊\",color:\"#a0b1c2\",italic:0b}","commands.team.option.name.success","7005616c706861020a080005636f6c6f7200072341304231433208000474657874000d45717569706520eda0bcedbc8a0100066974616c6963000008000008000000000003","[{DisplayName:{color:\"#A0B1C2\",italic:0b,text:\"Equipe 🌊\"},Name:\"alpha\",Players:[\"Alice\"]},{DisplayName:{bold:1b,color:\"blue\",text:\"Blue\"},Name:\"blue\"}]"),
        new Row("team modify alpha prefix \"[A] \"","commands.team.option.prefix.success","7005616c706861020a080005636f6c6f7200072341304231433208000474657874000d45717569706520eda0bcedbc8a0100066974616c696300000800045b415d2008000000000003","[{DisplayName:{color:\"#A0B1C2\",italic:0b,text:\"Equipe 🌊\"},MemberNamePrefix:\"[A] \",Name:\"alpha\",Players:[\"Alice\"]},{DisplayName:{bold:1b,color:\"blue\",text:\"Blue\"},Name:\"blue\"}]"),
        new Row("team modify alpha prefix {text:\"[\",color:\"red\",bold:1b,extra:[{text:\"A\",color:\"gold\"},\"] \"]}","commands.team.option.prefix.success","7005616c706861020a080005636f6c6f7200072341304231433208000474657874000d45717569706520eda0bcedbc8a0100066974616c696300000a080005636f6c6f72000372656409000565787472610a00000002080005636f6c6f720004676f6c64080004746578740001410008000000025d20000800047465787400015b010004626f6c64010008000000000003","[{DisplayName:{color:\"#A0B1C2\",italic:0b,text:\"Equipe 🌊\"},MemberNamePrefix:{bold:1b,color:\"red\",extra:[{color:\"gold\",text:\"A\"},\"] \"],text:\"[\"},Name:\"alpha\",Players:[\"Alice\"]},{DisplayName:{bold:1b,color:\"blue\",text:\"Blue\"},Name:\"blue\"}]"),
        new Row("team modify alpha prefix {text:\"[\",color:\"red\",bold:1b,extra:[{text:\"A\",color:\"gold\"},\"] \"]}","commands.team.option.prefix.success","7005616c706861020a080005636f6c6f7200072341304231433208000474657874000d45717569706520eda0bcedbc8a0100066974616c696300000a080005636f6c6f72000372656409000565787472610a00000002080005636f6c6f720004676f6c64080004746578740001410008000000025d20000800047465787400015b010004626f6c64010008000000000003","[{DisplayName:{color:\"#A0B1C2\",italic:0b,text:\"Equipe 🌊\"},MemberNamePrefix:{bold:1b,color:\"red\",extra:[{color:\"gold\",text:\"A\"},\"] \"],text:\"[\"},Name:\"alpha\",Players:[\"Alice\"]},{DisplayName:{bold:1b,color:\"blue\",text:\"Blue\"},Name:\"blue\"}]"),
        new Row("team modify alpha suffix [\" ~\",{text:\"★\",underlined:1b,italic:0b}]","commands.team.option.suffix.success","7005616c706861020a080005636f6c6f7200072341304231433208000474657874000d45717569706520eda0bcedbc8a0100066974616c696300000a080005636f6c6f72000372656409000565787472610a00000002080005636f6c6f720004676f6c64080004746578740001410008000000025d20000800047465787400015b010004626f6c6401000a09000565787472610a0000000101000a756e6465726c696e656401080004746578740003e298850100066974616c69630000080004746578740002207e0000000003","[{DisplayName:{color:\"#A0B1C2\",italic:0b,text:\"Equipe 🌊\"},MemberNamePrefix:{bold:1b,color:\"red\",extra:[{color:\"gold\",text:\"A\"},\"] \"],text:\"[\"},MemberNameSuffix:{extra:[{italic:0b,text:\"★\",underlined:1b}],text:\" ~\"},Name:\"alpha\",Players:[\"Alice\"]},{DisplayName:{bold:1b,color:\"blue\",text:\"Blue\"},Name:\"blue\"}]"),
        new Row("team modify blue suffix {text:\"!\",obfuscated:0b,strikethrough:1b}","commands.team.option.suffix.success","7004626c7565020a080005636f6c6f720004626c7565080004746578740004426c7565010004626f6c6401000800000a0800047465787400012101000d737472696b657468726f7567680101000a6f626675736361746564000000000003","[{DisplayName:{color:\"#A0B1C2\",italic:0b,text:\"Equipe 🌊\"},MemberNamePrefix:{bold:1b,color:\"red\",extra:[{color:\"gold\",text:\"A\"},\"] \"],text:\"[\"},MemberNameSuffix:{extra:[{italic:0b,text:\"★\",underlined:1b}],text:\" ~\"},Name:\"alpha\",Players:[\"Alice\"]},{DisplayName:{bold:1b,color:\"blue\",text:\"Blue\"},MemberNameSuffix:{obfuscated:0b,strikethrough:1b,text:\"!\"},Name:\"blue\"}]"),
        new Row("snapshot","","7004626c7565000a080005636f6c6f720004626c7565080004746578740004426c7565010004626f6c6401000800000a0800047465787400012101000d737472696b657468726f7567680101000a6f62667573636174656400000000000300,7005616c706861000a080005636f6c6f7200072341304231433208000474657874000d45717569706520eda0bcedbc8a0100066974616c696300000a080005636f6c6f72000372656409000565787472610a00000002080005636f6c6f720004676f6c64080004746578740001410008000000025d20000800047465787400015b010004626f6c6401000a09000565787472610a0000000101000a756e6465726c696e656401080004746578740003e298850100066974616c69630000080004746578740002207e00000000030105416c696365","[{DisplayName:{color:\"#A0B1C2\",italic:0b,text:\"Equipe 🌊\"},MemberNamePrefix:{bold:1b,color:\"red\",extra:[{color:\"gold\",text:\"A\"},\"] \"],text:\"[\"},MemberNameSuffix:{extra:[{italic:0b,text:\"★\",underlined:1b}],text:\" ~\"},Name:\"alpha\",Players:[\"Alice\"]},{DisplayName:{bold:1b,color:\"blue\",text:\"Blue\"},MemberNameSuffix:{obfuscated:0b,strikethrough:1b,text:\"!\"},Name:\"blue\"}]"),
        new Row("team modify alpha prefix \"\"","commands.team.option.prefix.success","7005616c706861020a080005636f6c6f7200072341304231433208000474657874000d45717569706520eda0bcedbc8a0100066974616c696300000800000a09000565787472610a0000000101000a756e6465726c696e656401080004746578740003e298850100066974616c69630000080004746578740002207e0000000003","[{DisplayName:{color:\"#A0B1C2\",italic:0b,text:\"Equipe 🌊\"},MemberNameSuffix:{extra:[{italic:0b,text:\"★\",underlined:1b}],text:\" ~\"},Name:\"alpha\",Players:[\"Alice\"]},{DisplayName:{bold:1b,color:\"blue\",text:\"Blue\"},MemberNameSuffix:{obfuscated:0b,strikethrough:1b,text:\"!\"},Name:\"blue\"}]"),
        new Row("team modify alpha suffix {text:\"\"}","commands.team.option.suffix.success","7005616c706861020a080005636f6c6f7200072341304231433208000474657874000d45717569706520eda0bcedbc8a0100066974616c6963000008000008000000000003","[{DisplayName:{color:\"#A0B1C2\",italic:0b,text:\"Equipe 🌊\"},Name:\"alpha\",Players:[\"Alice\"]},{DisplayName:{bold:1b,color:\"blue\",text:\"Blue\"},MemberNameSuffix:{obfuscated:0b,strikethrough:1b,text:\"!\"},Name:\"blue\"}]"),
        new Row("team modify alpha prefix \"\"","commands.team.option.prefix.success","7005616c706861020a080005636f6c6f7200072341304231433208000474657874000d45717569706520eda0bcedbc8a0100066974616c6963000008000008000000000003","[{DisplayName:{color:\"#A0B1C2\",italic:0b,text:\"Equipe 🌊\"},Name:\"alpha\",Players:[\"Alice\"]},{DisplayName:{bold:1b,color:\"blue\",text:\"Blue\"},MemberNameSuffix:{obfuscated:0b,strikethrough:1b,text:\"!\"},Name:\"blue\"}]"),
        new Row("team modify blue displayName \"Azure\"","commands.team.option.name.success","7004626c756502080005417a7572650800000a0800047465787400012101000d737472696b657468726f7567680101000a6f626675736361746564000000000003","[{DisplayName:{color:\"#A0B1C2\",italic:0b,text:\"Equipe 🌊\"},Name:\"alpha\",Players:[\"Alice\"]},{DisplayName:\"Azure\",MemberNameSuffix:{obfuscated:0b,strikethrough:1b,text:\"!\"},Name:\"blue\"}]"),
        new Row("before-reopen","","7004626c756500080005417a7572650800000a0800047465787400012101000d737472696b657468726f7567680101000a6f62667573636174656400000000000300,7005616c706861000a080005636f6c6f7200072341304231433208000474657874000d45717569706520eda0bcedbc8a0100066974616c69630000080000080000000000030105416c696365","[{DisplayName:{color:\"#A0B1C2\",italic:0b,text:\"Equipe 🌊\"},Name:\"alpha\",Players:[\"Alice\"]},{DisplayName:\"Azure\",MemberNameSuffix:{obfuscated:0b,strikethrough:1b,text:\"!\"},Name:\"blue\"}]"),
        new Row("reopen","","7004626c756500080005417a7572650800000a0800047465787400012101000d737472696b657468726f7567680101000a6f62667573636174656400000000000300,7005616c706861000a080005636f6c6f7200072341304231433208000474657874000d45717569706520eda0bcedbc8a0100066974616c69630000080000080000000000030105416c696365","[{DisplayName:{color:\"#A0B1C2\",italic:0b,text:\"Equipe 🌊\"},Name:\"alpha\",Players:[\"Alice\"]},{DisplayName:\"Azure\",MemberNameSuffix:{obfuscated:0b,strikethrough:1b,text:\"!\"},Name:\"blue\"}]")
    );
    private static final class Access implements PreparedCohortService.CommandAccess {
        final List<byte[]> bodies=new ArrayList<>();
        public boolean give(List<UUID> ids,ScalarItemStacks.Stack item,int count){throw new AssertionError();}
        public void broadcast(List<byte[]> packets){bodies.addAll(packets);}
    }
    private static final PreparedCohortService.Player ALICE=alice();
    private static PreparedCohortService.Player alice(){
        var pos=new Vec3(0,64,0);var zero=new Vec3(0,0,0);
        var physics=new AuthoritativeMovement.Physics(pos,zero,true,false,false,false,null,false);
        var motion=new AuthoritativeMovement.Snapshot(physics,new AuthoritativeMovement.Angles(0,0),
                AuthoritativeMovement.Profile.SURVIVAL,pos,pos,zero,0,0,0,false,0,true,false);
        return new PreparedCohortService.Player(new UUID(0,1),"Alice",1,"minecraft:overworld",motion,0);
    }
    private static CompoundTag feedback(StockScoreboardCommands board,String command,int permission,Access access)throws Exception{
        var result=board.execute(command,permission,true,ALICE,List.of(ALICE),access)
                .orElseThrow(()->new AssertionError("not admitted "+command));
        var tag=(CompoundTag)PlayChatPresentation.decodeSystem(result.getFirst()).content();
        if(tag.children().get("extra") instanceof ListTag extra)tag=(CompoundTag)extra.elements().getFirst();
        return tag;
    }
    private static String key(CompoundTag value){return ((StringTag)value.children().get("translate")).value();}
    private static int packets(List<byte[]> actual,String expected,String label)throws Exception{
        var hex=HexFormat.of();
        String got=String.join(",",actual.stream().map(hex::formatHex).toList());
        if(!got.equals(expected))throw new AssertionError(label+" packets "+got+" expected "+expected);
        for(var body:actual)if(!Arrays.equals(body,PlayTeamPackets.decode(body).encode()))throw new AssertionError("packet roundtrip");
        return actual.size();
    }
    private static void check(StockScoreboardCommands board,Path path,Row row)throws Exception{
        Tag teams=StockStoragePathTest.tag(row.teams());
        var data=board.chatData();
        if(!teams.equals(data.children().get("Teams")))throw new AssertionError(row.command()+" memory "+data.children().get("Teams"));
        var root=(CompoundTag)WorldTimeFiles.document(WorldTimeFiles.Image.capture(path)).tag();
        if(!teams.equals(((CompoundTag)root.children().get("data")).children().get("Teams")))throw new AssertionError(row.command()+" disk");
        for(Tag tag:((ListTag)teams).elements()){
            var t=((CompoundTag)tag).children();
            if(!(t.get("Players") instanceof ListTag names)||!names.elements().contains(new StringTag("Alice")))continue;
            var context=StockChatNames.context(data,List.of(ALICE),p->Optional.empty());
            var display=(CompoundTag)context.player(ALICE).orElseThrow();
            var parts=((ListTag)display.children().get("extra")).elements();
            Tag prefix=BlockSavedText.read(parts.getFirst()).tag(),suffix=BlockSavedText.read(parts.getLast()).tag();
            if(!prefix.equals(t.getOrDefault("MemberNamePrefix",new StringTag("")))
                    ||!suffix.equals(t.getOrDefault("MemberNameSuffix",new StringTag(""))))
                throw new AssertionError("chat prefix/suffix "+display);
            // Team message uses the same canonical display, with only the established interactive style added.
            var title=(CompoundTag)context.team(ALICE.id()).orElseThrow().displayName();
            var inner=(CompoundTag)((ListTag)title.children().get("with")).elements().getFirst();
            var fields=new LinkedHashMap<>(inner.children());
            fields.remove("hover_event");fields.remove("insertion");
            var canonical=BlockSavedText.read(new CompoundTag(fields)).tag();
            if(!canonical.equals(t.get("DisplayName")))throw new AssertionError("team chat display "+title);
        }
    }
    public static void main(String[] argv)throws Exception{
        var scratch=Files.createTempDirectory("native-team-visual");
        try{
            var root=Files.createDirectory(scratch.resolve("world"));
            var logs=Files.createDirectory(scratch.resolve("rescue"));
            SavedWorldStartTest.setUp(root);
            Path path=root.resolve(KEY);int count=0,packetCount=0,batches=0;byte[] finalImage;
            var access=new Access();
            try(var world=SavedWorldStart.openWithRescueJournal(root,logs,"world",8L<<20)){
                var board=StockScoreboardCommands.open(world);
                for(var row:ROWS){
                    if(row==ROWS.getLast())break;
                    access.bodies.clear();
                    byte[] before=Files.exists(path)?Files.readAllBytes(path):null;
                    if(row.key().isEmpty())packetCount+=packets(board.joinSnapshot(),row.packets(),row.command());
                    else{
                        world.rescueTick(++count);
                        var reply=feedback(board,row.command(),4,access);
                        if(!key(reply).equals(row.key()))throw new AssertionError(row.command()+" -> "+reply);
                        packetCount+=packets(access.bodies,row.packets(),row.command());
                    }
                    check(board,path,row);
                    byte[] after=Files.readAllBytes(path);
                    if(!Arrays.equals(before,after))batches++;
                    var witness=RescueJournalFrames.read(Files.readAllBytes(logs.resolve("journal-1.bin")));
                    if(witness.problem()!=null||witness.torn()!=0||witness.batches().size()!=batches||
                            !Arrays.equals(after,witness.batches().getLast().records().getFirst().payload()))
                        throw new AssertionError("visual journal "+row.command());
                }
                finalImage=Files.readAllBytes(path);
                access.bodies.clear();
                for(String cmd:List.of("team modify alpha prefix {selector:'@a'}",
                        "team modify alpha suffix {text:'x',extra:[{score:{name:'Alice',objective:'p'}}]}",
                        "team add denied {text:'x',click_event:{action:'suggest_command',command:'/say hello'}}",
                        "team modify alpha displayName {translate:'example.key'}",
                        "team modify alpha friendlyFire false","team modify alpha collisionRule never")){
                    if(board.execute(cmd,4,true,ALICE,List.of(ALICE),access).isPresent())
                        throw new AssertionError("unsupported route "+cmd);
                }
                if(board.execute("team modify alpha prefix 'denied'",1,true,ALICE,List.of(ALICE),access).isPresent())
                    throw new AssertionError("authority changed");
                if(Files.getFileStore(path).supportsFileAttributeView("posix")){
                    var perms=Files.getPosixFilePermissions(path);
                    try{
                        Files.setPosixFilePermissions(path,Set.of(PosixFilePermission.OWNER_READ));
                        if(!Files.isWritable(path)){
                            try{feedback(board,"team modify alpha prefix 'refused'",4,access);throw new AssertionError("readonly published");}
                            catch(IOException expected){}
                            check(board,path,ROWS.get(ROWS.size()-2));
                        }
                    }finally{Files.setPosixFilePermissions(path,perms);}
                }
                if(!access.bodies.isEmpty()||!Arrays.equals(finalImage,Files.readAllBytes(path)))throw new AssertionError("refusal published");
            }
            Files.delete(path);
            try(var world=SavedWorldStart.openWithRescueJournal(root,logs,"world",8L<<20)){
                if(!Arrays.equals(finalImage,Files.readAllBytes(path)))throw new AssertionError("cold recovery");
                var board=StockScoreboardCommands.open(world);
                check(board,path,ROWS.getLast());
                packetCount+=packets(board.joinSnapshot(),ROWS.getLast().packets(),"reopened styled records");
                // The recognized stored styled record remains mutable; unchanged suffix
                // sends one update but does not rewrite the physical file.
                access.bodies.clear();
                var same=feedback(board,"team modify blue suffix {text:'!',obfuscated:0b,strikethrough:1b}",4,access);
                if(!key(same).equals("commands.team.option.suffix.success")||access.bodies.size()!=1
                        ||!Arrays.equals(finalImage,Files.readAllBytes(path)))throw new AssertionError("loaded styled metadata");
            }
            System.out.println(count+" exact static visual outcomes, "+packetCount+" original wire packets, "+batches+" exact journal batches, chat names and cold replay");
        }finally{try(var walk=Files.walk(scratch)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
