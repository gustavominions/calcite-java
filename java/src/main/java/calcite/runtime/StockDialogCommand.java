package calcite.runtime;

import calcite.command.CommandParser;
import calcite.command.StockPlayerSelectors;
import calcite.wire.DialogPackets;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.TranslatableText;
import calcite.world.CommandSnbtPrefix;
import java.io.IOException;
import java.util.List;
import java.util.Optional;

import static calcite.runtime.StockCommandFeedback.*;

/** Send registered or supported inline dialogs to the selected live players. */
public final class StockDialogCommand {
    private StockDialogCommand() {}

    public static Optional<List<byte[]>> execute(String command,int permission,boolean feedback,
            PreparedCohortService.Player source,List<PreparedCohortService.Player> players,
            PinnedVanillaRegistrySnapshot registry,PreparedCohortService.CommandAccess access)throws IOException {
        if(permission<2||permission>4||!command.startsWith("dialog "))return Optional.empty();
        var in=new StockCommandInput(command);
        in.take();
        String action=in.take();
        if(!action.equals("show")&&!action.equals("clear"))return Optional.empty();
        if(!in.more())return Optional.empty();
        String selector=in.take();
        String dialog=action.equals("show")&&in.more()?in.take():null;
        if(in.more()||action.equals("show")&&dialog==null)return Optional.empty();
        try {
            var parsed=CommandParser.parse(command,permission,name->name.equals("minecraft:dialog")?registry.entryNames(name):null);
            if(parsed.output().get("error")!=null)return Optional.empty();
        } catch(CommandParser.UnsupportedArgument unsupported){return Optional.empty();}
        List<PreparedCohortService.Player> targets;
        try {targets=StockPlayerSelectors.select(selector,source,players);}
        catch(StockPlayerSelectors.UnsupportedOption unsupported){return Optional.empty();}
        if(targets.isEmpty())return reply(true,true,"argument.entity.notfound.player");
        DialogPackets.Packet packet;
        if(dialog==null)packet=DialogPackets.Clear.INSTANCE;
        else if(dialog.startsWith("{")){
            var read=CommandSnbtPrefix.read(dialog,0);
            if(read.isEmpty()||read.get().value()==null||read.get().end()!=dialog.length())return Optional.empty();
            packet=new DialogPackets.Show(new DialogPackets.Inline(read.get().value()));
        } else {
            String name=dialog.indexOf(':')<0?"minecraft:"+dialog:dialog;
            var id=registry.networkId("minecraft:dialog",name);
            if(id.isEmpty())return Optional.empty();
            packet=new DialogPackets.Show(DialogPackets.Registered.atIndex(id.getAsInt()));
        }
        access.sendTo(targets.stream().map(PreparedCohortService.Player::id).toList(),
                DialogPackets.write(calcite.wire.MinecraftProtocol.State.PLAY,packet));
        String key="commands.dialog."+action+(targets.size()==1?".single":".multiple");
        return reply(feedback,false,key,targets.size()==1?text(targets.getFirst().name()):number(targets.size()));
    }
}
