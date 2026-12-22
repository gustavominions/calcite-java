package calcite.runtime;

import calcite.command.StockCommandTree;
import calcite.game.AuthoritativeMovement;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayChatPresentation;
import calcite.wire.CommandTreePacket;
import calcite.wire.ScalarItemStacks;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public final class StockTriggerCommandTest {
    private static PreparedCohortService.Player player(int id) {
        var pos=new Vec3(id,64,0);
        var zero=new Vec3(0,0,0);
        var physics=new AuthoritativeMovement.Physics(pos,zero,false,false,false,false,null,false);
        var motion=new AuthoritativeMovement.Snapshot(physics,new AuthoritativeMovement.Angles(0,0),
                AuthoritativeMovement.Profile.SURVIVAL,pos,pos,zero,0,0,0,false,0,true,false);
        return new PreparedCohortService.Player(new UUID(0,id),"peer"+id,id,"minecraft:overworld",motion);
    }
    private static String key(List<byte[]> output)throws Exception {
        var content=(CompoundTag)PlayChatPresentation.decodeSystem(output.getFirst()).content();
        if(content.children().get("extra") instanceof ListTag extra)content=(CompoundTag)extra.elements().getFirst();
        return ((StringTag)content.children().get("translate")).value();
    }
    private static CompoundTag score(Path world,String holder,String objective)throws Exception {
        var root=StockCommandFiles.read(StockCommandFiles.directory(world).resolve("scoreboard.dat"));
        var data=(CompoundTag)root.children().get("data");
        var rows=(ListTag)data.children().get("PlayerScores");
        return rows.elements().stream().map(CompoundTag.class::cast)
                .filter(t->new StringTag(holder).equals(t.children().get("Name"))
                        &&new StringTag(objective).equals(t.children().get("Objective"))).findFirst().orElseThrow();
    }
    private static final class Access implements PreparedCohortService.CommandAccess {
        final List<byte[]> packets=new ArrayList<>();
        public boolean give(List<UUID> players,ScalarItemStacks.Stack item,int count){throw new AssertionError();}
        public void broadcast(List<byte[]> bodies){packets.addAll(bodies);}
    }
    private static void expect(StockScoreboardCommands scores,String command,int permission,
            PreparedCohortService.Player source,List<PreparedCohortService.Player> players,Access access,String translation)throws Exception {
        var actual=key(scores.execute(command,permission,true,source,players,access).orElseThrow());
        assert actual.equals(translation):command+" -> "+actual;
    }
    public static void main(String[] args)throws Exception {
        var world=Files.createTempDirectory("calcite-trigger");
        try {
            var a=player(1);var b=player(2);var players=List.of(a,b);var access=new Access();
            var scores=StockScoreboardCommands.open(world);
            expect(scores,"scoreboard objectives add quest trigger",2,a,players,access,"commands.scoreboard.objectives.add.success");
            expect(scores,"scoreboard objectives add stats dummy",2,a,players,access,"commands.scoreboard.objectives.add.success");
            expect(scores,"trigger missing",0,a,players,access,"arguments.objective.notFound");
            expect(scores,"trigger stats",0,a,players,access,"commands.trigger.failed.invalid");
            expect(scores,"trigger quest",0,a,players,access,"commands.trigger.failed.unprimed");
            expect(scores,"scoreboard players set peer1 quest 2147483647",2,a,players,access,"commands.scoreboard.players.set.success.single");
            expect(scores,"trigger quest",0,a,players,access,"commands.trigger.failed.unprimed");
            expect(scores,"scoreboard players enable peer1 quest",2,a,players,access,"commands.scoreboard.players.enable.success.single");
            expect(scores,"scoreboard objectives setdisplay sidebar quest",2,a,players,access,"commands.scoreboard.objectives.display.set");
            access.packets.clear();
            var request=new calcite.wire.PlayCommandSuggestions.Request(7,"/trigger q");
            assert calcite.wire.PlayCommandSuggestions.read(request.encode()).equals(request);
            assert scores.triggerSuggestions(a,request).equals(new calcite.wire.PlayCommandSuggestions.Response(7,9,1,List.of("quest")));
            assert scores.triggerSuggestions(b,request).suggestions().isEmpty();
            expect(scores,"trigger quest",0,a,players,access,"commands.trigger.simple.success");
            assert scores.triggerSuggestions(a,request).suggestions().isEmpty();
            assert access.packets.size()==1;
            var saved=score(world,"peer1","quest");
            assert saved.children().get("Score").equals(new IntTag(Integer.MIN_VALUE));
            assert saved.children().get("Locked").equals(new ByteTag((byte)1));
            expect(scores,"trigger quest add 4",0,b,players,access,"commands.trigger.failed.unprimed");
            scores=StockScoreboardCommands.open(world);
            expect(scores,"trigger quest",0,a,players,access,"commands.trigger.failed.unprimed");
            expect(scores,"scoreboard players enable peer1 quest",2,a,players,access,"commands.scoreboard.players.enable.success.single");
            // A format already saved by vanilla must survive the changed-score packet.
            var file=StockCommandFiles.directory(world).resolve("scoreboard.dat");
            var root=StockCommandFiles.read(file);
            var data=new java.util.LinkedHashMap<>(((CompoundTag)root.children().get("data")).children());
            var row=new java.util.LinkedHashMap<>(score(world,"peer1","quest").children());
            row.put("format",new CompoundTag(java.util.Map.of("type",new StringTag("minecraft:fixed"),
                    "value",new StringTag("formatted"))));
            data.put("PlayerScores",new ListTag(10,List.of(new CompoundTag(row))));
            StockCommandFiles.write(file,StockCommandFiles.root(new CompoundTag(data)));
            scores=StockScoreboardCommands.open(world);
            access.packets.clear();
            expect(scores,"trigger quest set 42",0,a,players,access,"commands.trigger.set.success");
            var sent=(calcite.wire.PlayScoreboardPackets.SetScore)calcite.wire.PlayScoreboardPackets.decode(access.packets.getFirst());
            assert sent.format().orElseThrow().equals(new calcite.wire.PlayScoreboardPackets.Fixed(new StringTag("formatted")));
            assert score(world,"peer1","quest").children().get("Score").equals(new IntTag(42));
            var tree=StockCommandTree.ordinary(0);
            assert tree.nodes().get(tree.root()).children().stream().map(tree.nodes()::get)
                .anyMatch(node->node.kind() instanceof CommandTreePacket.Literal literal&&literal.name().equals("trigger"));
        } finally {
            try(var paths=Files.walk(world)) {
                for(var path:paths.sorted(java.util.Comparator.reverseOrder()).toList())Files.delete(path);
            }
        }
    }
}
