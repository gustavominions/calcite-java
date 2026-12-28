package calcite.runtime;
import calcite.command.*;
import calcite.game.Vec3;
import calcite.wire.*;
import java.nio.file.*;
import java.util.*;
public final class StockDialogCompletionOwnerTest{
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    public static void main(String[] args)throws Exception{
        String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(config==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var registry=PinnedVanillaRegistrySnapshot.load(Path.of(config,"registry-wire-779.bin"));
        var names=registry.entryNames("minecraft:dialog");
        if(names.isEmpty())throw new AssertionError("No verified dialogs");
        var request=new PlayCommandSuggestions.Request(7,"/dialog show @s ");
        var result=StockDialogSuggestions.suggestions(request,2,()->names).orElseThrow();
        eq(result.start(),request.command().length());eq(Set.copyOf(result.suggestions()),names);
        eq(StockDialogSuggestions.suggestions(request,1,()->{throw new AssertionError();}),Optional.empty());
        var who=StockLocalCommandInputTest.player(new Vec3(8,80,8),0,0);
        var packets=new ArrayList<byte[]>();
        var access=new PreparedCohortService.CommandAccess(){
            public boolean give(List<UUID> targets,ScalarItemStacks.Stack stack,int count){throw new AssertionError();}
            public void sendTo(List<UUID> targets,byte[] packet){eq(targets,List.of(who.id()));packets.add(packet);}
        };
        for(var candidate:result.suggestions()){
            var command=request.command().substring(1)+candidate;
            var response=StockDialogCommand.execute(command,2,true,who,List.of(who),registry,access).orElseThrow();
            eq(response.size(),1);
            var expected=new DialogPackets.Show(DialogPackets.Registered.atIndex(registry.networkId("minecraft:dialog",candidate).orElseThrow()));
            eq(DialogPackets.read(MinecraftProtocol.State.PLAY,packets.removeFirst()),expected);
        }
        var turn=StockTemplateSuggestions.suggestions(new PlayCommandSuggestions.Request(8,"/place template nether_fossils/fossil_5 8 80 8 90"),2,()->true).orElseThrow();
        eq(turn.suggestions(),List.of("clockwise_90","counterclockwise_90"));
        var mirror=StockTemplateSuggestions.suggestions(new PlayCommandSuggestions.Request(8,"/place template nether_fossils/fossil_5 8 80 8 none RIGHT"),2,()->true).orElseThrow();
        eq(mirror.suggestions(),List.of("left_right"));
    }
}
