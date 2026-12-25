package calcite.world;

import calcite.runtime.*;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import java.nio.file.*;
import java.io.IOException;
import java.util.*;
import java.util.zip.GZIPOutputStream;

/** Native presentation operations reproduced against a real saved stock owner. */
public final class StockScoreVisualOwnerTest {
    private static final String KEY="data/minecraft/scoreboard.dat";
    private record Row(String command,String key,String packets,String data){}
    private static final List<Row> ROWS=List.of(
        new Row("initial","-","","{DisplaySlots:{sidebar:\"points\"},Objectives:[{DisplayName:\"Hidden\",Name:\"hidden\"},{DisplayName:\"Points\",Name:\"points\"}],PlayerScores:[{Locked:1b,Name:\"Alice\",Objective:\"points\",Score:7}]}"),
        new Row("scoreboard objectives modify points rendertype hearts","commands.scoreboard.objectives.modify.rendertype","6d06706f696e747302080006506f696e74730100","{DisplaySlots:{sidebar:\"points\"},Objectives:[{DisplayName:\"Hidden\",Name:\"hidden\"},{DisplayName:\"Points\",Name:\"points\",RenderType:\"hearts\"}],PlayerScores:[{Locked:1b,Name:\"Alice\",Objective:\"points\",Score:7}]}"),
        new Row("scoreboard objectives modify points rendertype hearts","-","","{DisplaySlots:{sidebar:\"points\"},Objectives:[{DisplayName:\"Hidden\",Name:\"hidden\"},{DisplayName:\"Points\",Name:\"points\",RenderType:\"hearts\"}],PlayerScores:[{Locked:1b,Name:\"Alice\",Objective:\"points\",Score:7}]}"),
        new Row("scoreboard objectives modify points rendertype integer","commands.scoreboard.objectives.modify.rendertype","6d06706f696e747302080006506f696e74730000","{DisplaySlots:{sidebar:\"points\"},Objectives:[{DisplayName:\"Hidden\",Name:\"hidden\"},{DisplayName:\"Points\",Name:\"points\"}],PlayerScores:[{Locked:1b,Name:\"Alice\",Objective:\"points\",Score:7}]}"),
        new Row("scoreboard objectives modify hidden rendertype hearts","commands.scoreboard.objectives.modify.rendertype","","{DisplaySlots:{sidebar:\"points\"},Objectives:[{DisplayName:\"Hidden\",Name:\"hidden\",RenderType:\"hearts\"},{DisplayName:\"Points\",Name:\"points\"}],PlayerScores:[{Locked:1b,Name:\"Alice\",Objective:\"points\",Score:7}]}"),
        new Row("scoreboard objectives modify points displayname {text:\"Equipe 🌊\",color:\"#a0b1c2\",italic:0b}","commands.scoreboard.objectives.modify.displayname","6d06706f696e7473020a080005636f6c6f7200072341304231433208000474657874000d45717569706520eda0bcedbc8a0100066974616c696300000000","{DisplaySlots:{sidebar:\"points\"},Objectives:[{DisplayName:\"Hidden\",Name:\"hidden\",RenderType:\"hearts\"},{DisplayName:{color:\"#A0B1C2\",italic:0b,text:\"Equipe 🌊\"},Name:\"points\"}],PlayerScores:[{Locked:1b,Name:\"Alice\",Objective:\"points\",Score:7}]}"),
        new Row("scoreboard objectives modify points displayname {text:\"Equipe 🌊\",color:\"#A0B1C2\",italic:0b}","-","","{DisplaySlots:{sidebar:\"points\"},Objectives:[{DisplayName:\"Hidden\",Name:\"hidden\",RenderType:\"hearts\"},{DisplayName:{color:\"#A0B1C2\",italic:0b,text:\"Equipe 🌊\"},Name:\"points\"}],PlayerScores:[{Locked:1b,Name:\"Alice\",Objective:\"points\",Score:7}]}"),
        new Row("scoreboard objectives modify points displayautoupdate true","commands.scoreboard.objectives.modify.displayAutoUpdate.enable","6d06706f696e7473020a080005636f6c6f7200072341304231433208000474657874000d45717569706520eda0bcedbc8a0100066974616c696300000000","{DisplaySlots:{sidebar:\"points\"},Objectives:[{DisplayName:\"Hidden\",Name:\"hidden\",RenderType:\"hearts\"},{DisplayName:{color:\"#A0B1C2\",italic:0b,text:\"Equipe 🌊\"},Name:\"points\",display_auto_update:1b}],PlayerScores:[{Locked:1b,Name:\"Alice\",Objective:\"points\",Score:7}]}"),
        new Row("scoreboard objectives modify points displayautoupdate true","-","","{DisplaySlots:{sidebar:\"points\"},Objectives:[{DisplayName:\"Hidden\",Name:\"hidden\",RenderType:\"hearts\"},{DisplayName:{color:\"#A0B1C2\",italic:0b,text:\"Equipe 🌊\"},Name:\"points\",display_auto_update:1b}],PlayerScores:[{Locked:1b,Name:\"Alice\",Objective:\"points\",Score:7}]}"),
        new Row("scoreboard objectives modify points displayautoupdate false","commands.scoreboard.objectives.modify.displayAutoUpdate.disable","6d06706f696e7473020a080005636f6c6f7200072341304231433208000474657874000d45717569706520eda0bcedbc8a0100066974616c696300000000","{DisplaySlots:{sidebar:\"points\"},Objectives:[{DisplayName:\"Hidden\",Name:\"hidden\",RenderType:\"hearts\"},{DisplayName:{color:\"#A0B1C2\",italic:0b,text:\"Equipe 🌊\"},Name:\"points\"}],PlayerScores:[{Locked:1b,Name:\"Alice\",Objective:\"points\",Score:7}]}"),
        new Row("scoreboard objectives modify points numberformat blank","commands.scoreboard.objectives.modify.objectiveFormat.set","6d06706f696e7473020a080005636f6c6f7200072341304231433208000474657874000d45717569706520eda0bcedbc8a0100066974616c69630000000100","{DisplaySlots:{sidebar:\"points\"},Objectives:[{DisplayName:\"Hidden\",Name:\"hidden\",RenderType:\"hearts\"},{DisplayName:{color:\"#A0B1C2\",italic:0b,text:\"Equipe 🌊\"},Name:\"points\",format:{type:\"minecraft:blank\"}}],PlayerScores:[{Locked:1b,Name:\"Alice\",Objective:\"points\",Score:7}]}"),
        new Row("scoreboard objectives modify points numberformat blank","commands.scoreboard.objectives.modify.objectiveFormat.set","6d06706f696e7473020a080005636f6c6f7200072341304231433208000474657874000d45717569706520eda0bcedbc8a0100066974616c69630000000100","{DisplaySlots:{sidebar:\"points\"},Objectives:[{DisplayName:\"Hidden\",Name:\"hidden\",RenderType:\"hearts\"},{DisplayName:{color:\"#A0B1C2\",italic:0b,text:\"Equipe 🌊\"},Name:\"points\",format:{type:\"minecraft:blank\"}}],PlayerScores:[{Locked:1b,Name:\"Alice\",Objective:\"points\",Score:7}]}"),
        new Row("scoreboard objectives modify points numberformat fixed {text:\"★\",color:\"gold\",bold:1b}","commands.scoreboard.objectives.modify.objectiveFormat.set","6d06706f696e7473020a080005636f6c6f7200072341304231433208000474657874000d45717569706520eda0bcedbc8a0100066974616c696300000001020a080005636f6c6f720004676f6c64080004746578740003e29885010004626f6c640100","{DisplaySlots:{sidebar:\"points\"},Objectives:[{DisplayName:\"Hidden\",Name:\"hidden\",RenderType:\"hearts\"},{DisplayName:{color:\"#A0B1C2\",italic:0b,text:\"Equipe 🌊\"},Name:\"points\",format:{type:\"minecraft:fixed\",value:{bold:1b,color:\"gold\",text:\"★\"}}}],PlayerScores:[{Locked:1b,Name:\"Alice\",Objective:\"points\",Score:7}]}"),
        new Row("scoreboard objectives modify hidden numberformat styled {italic:0b,obfuscated:1b}","commands.scoreboard.objectives.modify.objectiveFormat.set","","{DisplaySlots:{sidebar:\"points\"},Objectives:[{DisplayName:\"Hidden\",Name:\"hidden\",RenderType:\"hearts\",format:{italic:0b,obfuscated:1b,type:\"minecraft:styled\"}},{DisplayName:{color:\"#A0B1C2\",italic:0b,text:\"Equipe 🌊\"},Name:\"points\",format:{type:\"minecraft:fixed\",value:{bold:1b,color:\"gold\",text:\"★\"}}}],PlayerScores:[{Locked:1b,Name:\"Alice\",Objective:\"points\",Score:7}]}"),
        new Row("scoreboard objectives modify points numberformat styled {color:\"#a1b2c3\",bold:1b,italic:0b,underlined:1b,strikethrough:0b,obfuscated:1b}","commands.scoreboard.objectives.modify.objectiveFormat.set","6d06706f696e7473020a080005636f6c6f7200072341304231433208000474657874000d45717569706520eda0bcedbc8a0100066974616c696300000001010a080005636f6c6f7200072341314232433301000a756e6465726c696e656401010004626f6c640101000d737472696b657468726f756768000100066974616c69630001000a6f6266757363617465640100","{DisplaySlots:{sidebar:\"points\"},Objectives:[{DisplayName:\"Hidden\",Name:\"hidden\",RenderType:\"hearts\",format:{italic:0b,obfuscated:1b,type:\"minecraft:styled\"}},{DisplayName:{color:\"#A0B1C2\",italic:0b,text:\"Equipe 🌊\"},Name:\"points\",format:{bold:1b,color:\"#A1B2C3\",italic:0b,obfuscated:1b,strikethrough:0b,type:\"minecraft:styled\",underlined:1b}}],PlayerScores:[{Locked:1b,Name:\"Alice\",Objective:\"points\",Score:7}]}"),
        new Row("scoreboard objectives modify points numberformat","commands.scoreboard.objectives.modify.objectiveFormat.clear","6d06706f696e7473020a080005636f6c6f7200072341304231433208000474657874000d45717569706520eda0bcedbc8a0100066974616c696300000000","{DisplaySlots:{sidebar:\"points\"},Objectives:[{DisplayName:\"Hidden\",Name:\"hidden\",RenderType:\"hearts\",format:{italic:0b,obfuscated:1b,type:\"minecraft:styled\"}},{DisplayName:{color:\"#A0B1C2\",italic:0b,text:\"Equipe 🌊\"},Name:\"points\"}],PlayerScores:[{Locked:1b,Name:\"Alice\",Objective:\"points\",Score:7}]}"),
        new Row("scoreboard objectives modify points numberformat","commands.scoreboard.objectives.modify.objectiveFormat.clear","6d06706f696e7473020a080005636f6c6f7200072341304231433208000474657874000d45717569706520eda0bcedbc8a0100066974616c696300000000","{DisplaySlots:{sidebar:\"points\"},Objectives:[{DisplayName:\"Hidden\",Name:\"hidden\",RenderType:\"hearts\",format:{italic:0b,obfuscated:1b,type:\"minecraft:styled\"}},{DisplayName:{color:\"#A0B1C2\",italic:0b,text:\"Equipe 🌊\"},Name:\"points\"}],PlayerScores:[{Locked:1b,Name:\"Alice\",Objective:\"points\",Score:7}]}"),
        new Row("scoreboard players display name Alice points {text:\"Champion\",color:\"gold\",bold:1b}","commands.scoreboard.players.display.name.set.success.single","7105416c69636506706f696e747307010a080005636f6c6f720004676f6c640800047465787400084368616d70696f6e010004626f6c64010000","{DisplaySlots:{sidebar:\"points\"},Objectives:[{DisplayName:\"Hidden\",Name:\"hidden\",RenderType:\"hearts\",format:{italic:0b,obfuscated:1b,type:\"minecraft:styled\"}},{DisplayName:{color:\"#A0B1C2\",italic:0b,text:\"Equipe 🌊\"},Name:\"points\"}],PlayerScores:[{Locked:1b,Name:\"Alice\",Objective:\"points\",Score:7,display:{bold:1b,color:\"gold\",text:\"Champion\"}}]}"),
        new Row("scoreboard players display name Alice points {text:\"Champion\",color:\"gold\",bold:1b}","commands.scoreboard.players.display.name.set.success.single","","{DisplaySlots:{sidebar:\"points\"},Objectives:[{DisplayName:\"Hidden\",Name:\"hidden\",RenderType:\"hearts\",format:{italic:0b,obfuscated:1b,type:\"minecraft:styled\"}},{DisplayName:{color:\"#A0B1C2\",italic:0b,text:\"Equipe 🌊\"},Name:\"points\"}],PlayerScores:[{Locked:1b,Name:\"Alice\",Objective:\"points\",Score:7,display:{bold:1b,color:\"gold\",text:\"Champion\"}}]}"),
        new Row("scoreboard players display numberformat Alice points blank","commands.scoreboard.players.display.numberFormat.set.success.single","7105416c69636506706f696e747307010a080005636f6c6f720004676f6c640800047465787400084368616d70696f6e010004626f6c6401000100","{DisplaySlots:{sidebar:\"points\"},Objectives:[{DisplayName:\"Hidden\",Name:\"hidden\",RenderType:\"hearts\",format:{italic:0b,obfuscated:1b,type:\"minecraft:styled\"}},{DisplayName:{color:\"#A0B1C2\",italic:0b,text:\"Equipe 🌊\"},Name:\"points\"}],PlayerScores:[{Locked:1b,Name:\"Alice\",Objective:\"points\",Score:7,display:{bold:1b,color:\"gold\",text:\"Champion\"},format:{type:\"minecraft:blank\"}}]}"),
        new Row("scoreboard players display numberformat Alice points blank","commands.scoreboard.players.display.numberFormat.set.success.single","7105416c69636506706f696e747307010a080005636f6c6f720004676f6c640800047465787400084368616d70696f6e010004626f6c6401000100","{DisplaySlots:{sidebar:\"points\"},Objectives:[{DisplayName:\"Hidden\",Name:\"hidden\",RenderType:\"hearts\",format:{italic:0b,obfuscated:1b,type:\"minecraft:styled\"}},{DisplayName:{color:\"#A0B1C2\",italic:0b,text:\"Equipe 🌊\"},Name:\"points\"}],PlayerScores:[{Locked:1b,Name:\"Alice\",Objective:\"points\",Score:7,display:{bold:1b,color:\"gold\",text:\"Champion\"},format:{type:\"minecraft:blank\"}}]}"),
        new Row("scoreboard players display numberformat Alice points fixed \"winner\"","commands.scoreboard.players.display.numberFormat.set.success.single","7105416c69636506706f696e747307010a080005636f6c6f720004676f6c640800047465787400084368616d70696f6e010004626f6c640100010208000677696e6e6572","{DisplaySlots:{sidebar:\"points\"},Objectives:[{DisplayName:\"Hidden\",Name:\"hidden\",RenderType:\"hearts\",format:{italic:0b,obfuscated:1b,type:\"minecraft:styled\"}},{DisplayName:{color:\"#A0B1C2\",italic:0b,text:\"Equipe 🌊\"},Name:\"points\"}],PlayerScores:[{Locked:1b,Name:\"Alice\",Objective:\"points\",Score:7,display:{bold:1b,color:\"gold\",text:\"Champion\"},format:{type:\"minecraft:fixed\",value:\"winner\"}}]}"),
        new Row("scoreboard players display numberformat Bob points styled {color:\"red\",italic:0b}","commands.scoreboard.players.display.numberFormat.set.success.single","7103426f6206706f696e7473000001010a080005636f6c6f7200037265640100066974616c69630000","{DisplaySlots:{sidebar:\"points\"},Objectives:[{DisplayName:\"Hidden\",Name:\"hidden\",RenderType:\"hearts\",format:{italic:0b,obfuscated:1b,type:\"minecraft:styled\"}},{DisplayName:{color:\"#A0B1C2\",italic:0b,text:\"Equipe 🌊\"},Name:\"points\"}],PlayerScores:[{Locked:1b,Name:\"Bob\",Objective:\"points\",format:{color:\"red\",italic:0b,type:\"minecraft:styled\"}},{Locked:1b,Name:\"Alice\",Objective:\"points\",Score:7,display:{bold:1b,color:\"gold\",text:\"Champion\"},format:{type:\"minecraft:fixed\",value:\"winner\"}}]}"),
        new Row("scoreboard players display numberformat Alice points","commands.scoreboard.players.display.numberFormat.clear.success.single","7105416c69636506706f696e747307010a080005636f6c6f720004676f6c640800047465787400084368616d70696f6e010004626f6c64010000","{DisplaySlots:{sidebar:\"points\"},Objectives:[{DisplayName:\"Hidden\",Name:\"hidden\",RenderType:\"hearts\",format:{italic:0b,obfuscated:1b,type:\"minecraft:styled\"}},{DisplayName:{color:\"#A0B1C2\",italic:0b,text:\"Equipe 🌊\"},Name:\"points\"}],PlayerScores:[{Locked:1b,Name:\"Bob\",Objective:\"points\",format:{color:\"red\",italic:0b,type:\"minecraft:styled\"}},{Locked:1b,Name:\"Alice\",Objective:\"points\",Score:7,display:{bold:1b,color:\"gold\",text:\"Champion\"}}]}"),
        new Row("scoreboard players display name Alice points","commands.scoreboard.players.display.name.clear.success.single","7105416c69636506706f696e7473070000","{DisplaySlots:{sidebar:\"points\"},Objectives:[{DisplayName:\"Hidden\",Name:\"hidden\",RenderType:\"hearts\",format:{italic:0b,obfuscated:1b,type:\"minecraft:styled\"}},{DisplayName:{color:\"#A0B1C2\",italic:0b,text:\"Equipe 🌊\"},Name:\"points\"}],PlayerScores:[{Locked:1b,Name:\"Bob\",Objective:\"points\",format:{color:\"red\",italic:0b,type:\"minecraft:styled\"}},{Locked:1b,Name:\"Alice\",Objective:\"points\",Score:7}]}"),
        new Row("scoreboard players display name Bob hidden","commands.scoreboard.players.display.name.clear.success.single","","{DisplaySlots:{sidebar:\"points\"},Objectives:[{DisplayName:\"Hidden\",Name:\"hidden\",RenderType:\"hearts\",format:{italic:0b,obfuscated:1b,type:\"minecraft:styled\"}},{DisplayName:{color:\"#A0B1C2\",italic:0b,text:\"Equipe 🌊\"},Name:\"points\"}],PlayerScores:[{Locked:1b,Name:\"Bob\",Objective:\"points\",format:{color:\"red\",italic:0b,type:\"minecraft:styled\"}},{Locked:1b,Name:\"Bob\",Objective:\"hidden\"},{Locked:1b,Name:\"Alice\",Objective:\"points\",Score:7}]}"),
        new Row("scoreboard players display name Bob points \"new\"","commands.scoreboard.players.display.name.set.success.single","7103426f6206706f696e747300010800036e657701010a080005636f6c6f7200037265640100066974616c69630000","{DisplaySlots:{sidebar:\"points\"},Objectives:[{DisplayName:\"Hidden\",Name:\"hidden\",RenderType:\"hearts\",format:{italic:0b,obfuscated:1b,type:\"minecraft:styled\"}},{DisplayName:{color:\"#A0B1C2\",italic:0b,text:\"Equipe 🌊\"},Name:\"points\"}],PlayerScores:[{Locked:1b,Name:\"Bob\",Objective:\"points\",display:\"new\",format:{color:\"red\",italic:0b,type:\"minecraft:styled\"}},{Locked:1b,Name:\"Bob\",Objective:\"hidden\"},{Locked:1b,Name:\"Alice\",Objective:\"points\",Score:7}]}"),
        new Row("scoreboard players display numberformat Bob points","commands.scoreboard.players.display.numberFormat.clear.success.single","7103426f6206706f696e747300010800036e657700","{DisplaySlots:{sidebar:\"points\"},Objectives:[{DisplayName:\"Hidden\",Name:\"hidden\",RenderType:\"hearts\",format:{italic:0b,obfuscated:1b,type:\"minecraft:styled\"}},{DisplayName:{color:\"#A0B1C2\",italic:0b,text:\"Equipe 🌊\"},Name:\"points\"}],PlayerScores:[{Locked:1b,Name:\"Bob\",Objective:\"points\",display:\"new\"},{Locked:1b,Name:\"Bob\",Objective:\"hidden\"},{Locked:1b,Name:\"Alice\",Objective:\"points\",Score:7}]}"),
        new Row("scoreboard players display name Bob points","commands.scoreboard.players.display.name.clear.success.single","7103426f6206706f696e7473000000","{DisplaySlots:{sidebar:\"points\"},Objectives:[{DisplayName:\"Hidden\",Name:\"hidden\",RenderType:\"hearts\",format:{italic:0b,obfuscated:1b,type:\"minecraft:styled\"}},{DisplayName:{color:\"#A0B1C2\",italic:0b,text:\"Equipe 🌊\"},Name:\"points\"}],PlayerScores:[{Locked:1b,Name:\"Bob\",Objective:\"points\"},{Locked:1b,Name:\"Bob\",Objective:\"hidden\"},{Locked:1b,Name:\"Alice\",Objective:\"points\",Score:7}]}"));
    private static final class Access implements PreparedCohortService.CommandAccess {
        final List<byte[]> packets=new ArrayList<>();
        public boolean give(List<UUID> players,ScalarItemStacks.Stack item,int count){throw new AssertionError();}
        public void broadcast(List<byte[]> bodies){packets.addAll(bodies);}
    }
    private static CompoundTag data(String s){
        return (CompoundTag)CommandSnbtPrefix.read(s,0).orElseThrow().value();
    }
    private static String key(List<byte[]> packets)throws Exception{
        if(packets.isEmpty())return "-";
        var tag=(CompoundTag)PlayChatPresentation.decodeSystem(packets.getFirst()).content();
        if(tag.children().get("extra") instanceof ListTag extra)tag=(CompoundTag)extra.elements().getFirst();
        return ((StringTag)tag.children().get("translate")).value();
    }
    private static CompoundTag saved(Path path)throws Exception{
        return (CompoundTag)((CompoundTag)WorldTimeFiles.document(WorldTimeFiles.Image.capture(path)).tag()).children().get("data");
    }
    private static CompoundTag logical(CompoundTag root){
        // Existing flat Java score map differs from native grouped holder
        // iteration; compare complete logical rows, not ordered file bytes.
        var fields=new LinkedHashMap<>(root.children());
        for(String field:List.of("Objectives","PlayerScores")){
            var list=(ListTag)fields.get(field);
            var rows=new ArrayList<>(list.elements());
            rows.sort(Comparator.comparing(t->{var c=(CompoundTag)t;
                return ((StringTag)c.children().get("Name")).value()+"|"+
                        (c.children().get("Objective") instanceof StringTag s?s.value():"");}));
            fields.put(field,new ListTag(10,rows));
        }
        return new CompoundTag(fields);
    }
    private static RescueJournalFrames.Read journal(Path logs)throws IOException{
        return RescueJournalFrames.read(Files.readAllBytes(logs.resolve("journal-1.bin")));
    }
    public static void main(String[] args)throws Exception{
        var scratch=Files.createTempDirectory("calcite-score-visual");
        try{
            Path root=Files.createDirectory(scratch.resolve("world")),logs=Files.createDirectory(scratch.resolve("rescue"));
            SavedWorldStartTest.setUp(root);
            Path path=root.resolve(KEY);
            try(var out=new GZIPOutputStream(Files.newOutputStream(path))){
                out.write(NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of(
                        "DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),"data",data(ROWS.getFirst().data()))))));
            }
            byte[] committed;int batches=0,packetCount=0;
            var access=new Access();
            try(var world=SavedWorldStart.openWithRescueJournal(root,logs,"world",8L<<20)){
                var board=StockScoreboardCommands.open(world);
                for(int i=1;i<ROWS.size();i++){
                    var row=ROWS.get(i);world.rescueTick(i);access.packets.clear();
                    byte[] before=Files.readAllBytes(path);
                    var response=board.execute(row.command(),4,true,null,List.of(),access)
                            .orElseThrow(()->new AssertionError("not admitted "+row.command()));
                    if(!key(response).equals(row.key()))throw new AssertionError("feedback "+row.command()+" "+key(response));
                    String packets=String.join(",",access.packets.stream().map(HexFormat.of()::formatHex).toList());
                    if(!packets.equals(row.packets()))throw new AssertionError(row.command()+" raw "+packets+" expected "+row.packets());
                    for(var body:access.packets)if(!Arrays.equals(body,PlayScoreboardPackets.decode(body).encode()))throw new AssertionError("packet roundtrip");
                    packetCount+=access.packets.size();
                    if(!logical(saved(path)).equals(logical(data(row.data()))))
                        throw new AssertionError(row.command()+" saved "+CommandSnbtPrefix.print(saved(path))+" expected "+row.data());
                    byte[] after=Files.readAllBytes(path);
                    if(!Arrays.equals(before,after))batches++;
                    var j=journal(logs);
                    if(j.problem()!=null||j.torn()!=0||j.batches().size()!=batches||
                            !Arrays.equals(after,j.batches().getLast().records().getFirst().payload()))
                        throw new AssertionError("journal mismatch "+row.command());
                }
                committed=Files.readAllBytes(path);
                access.packets.clear();
                for(String cmd:List.of(
                        "scoreboard objectives modify points numberformat fixed {selector:'@a'}",
                        "scoreboard objectives modify points numberformat styled {font:'minecraft:default'}",
                        "scoreboard players display name Bob points {translate:'example.key'}",
                        "scoreboard players display numberformat Bob points styled {click_event:{action:'suggest_command',command:'/say hi'}}")){
                    if(board.execute(cmd,4,true,null,List.of(),access).isPresent())
                        throw new AssertionError("unsupported "+cmd);
                }
                if(board.execute("scoreboard players display name Bob points 'denied'",1,true,null,List.of(),access).isPresent())
                    throw new AssertionError("authority changed");
                if(!access.packets.isEmpty()||!Arrays.equals(committed,Files.readAllBytes(path))||journal(logs).batches().size()!=batches)
                    throw new AssertionError("refusal changed presentation");
            }
            Files.delete(path);
            try(var world=SavedWorldStart.openWithRescueJournal(root,logs,"world",8L<<20)){
                if(!Arrays.equals(committed,Files.readAllBytes(path)))throw new AssertionError("cold rescue replay");
                var board=StockScoreboardCommands.open(world);
                var snapshot=board.joinSnapshot().stream().map(raw->{try{return PlayScoreboardPackets.decode(raw);}
                    catch(IOException fail){throw new java.io.UncheckedIOException(fail);}}).toList();
                if(snapshot.size()!=4||snapshot.stream().filter(x->x instanceof PlayScoreboardPackets.SetScore).count()!=2)
                    throw new AssertionError("reopened snapshot "+snapshot);
                var view=((PlayScoreboardPackets.Add)((PlayScoreboardPackets.SetObjective)snapshot.getFirst()).action()).view();
                if(view.render()!=PlayScoreboardPackets.Render.INTEGER||view.format().isPresent())throw new AssertionError("reopened format");
                // Refused stale writes must restore owner state and never send packets.
                var image=WorldTimeFiles.Image.capture(path);
                var fields=new LinkedHashMap<>(saved(path).children());fields.put("outside",new IntTag(9));
                byte[] external=WorldTimeFiles.writeSavedData(image,new CompoundTag(fields),ignored->{}).bytes();
                access.packets.clear();
                try{board.execute("scoreboard objectives modify points numberformat blank",4,true,null,List.of(),access);
                    throw new AssertionError("stale write accepted");}
                catch(IOException expected){}
                if(!access.packets.isEmpty()||!Arrays.equals(external,Files.readAllBytes(path)))throw new AssertionError("stale write escaped");
                var reopened=PlayScoreboardPackets.decode(board.snapshot().getFirst());
                if(!reopened.equals(snapshot.getFirst()))throw new AssertionError("stale rollback");
            }
            System.out.println("StockScoreVisualOwnerTest: "+(ROWS.size()-1)+" native commands, "+packetCount+" raw packets, "+batches+" exact journal batches; static formats, no-op/deltas and cold replay");
        }finally{try(var files=Files.walk(scratch)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
