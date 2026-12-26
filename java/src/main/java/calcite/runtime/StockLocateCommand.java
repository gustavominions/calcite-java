package calcite.runtime;

import calcite.command.CommandParser;
import calcite.game.BlockPos;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayChatPresentation;
import calcite.wire.TranslatableText;
import java.io.IOException;
import java.util.*;
import static calcite.runtime.StockCommandFeedback.*;

/** The direct existing operator structure command, with no new nested execution or selector authority. */
public final class StockLocateCommand {
    static final String REGISTRY="minecraft:worldgen/structure";
    private StockLocateCommand(){}
    static Optional<String> requested(String command,int permission,Set<String> verifiedNames)throws IOException{
        if(permission<2||permission>4||verifiedNames.isEmpty())return Optional.empty();
        var in=new StockCommandInput(command);
        if(!in.more()||!in.take().equals("locate")||!in.more()||!in.take().equals("structure")||!in.more())
            return Optional.empty();
        String name=in.take();if(in.more())return Optional.empty();
        if(name.indexOf(':')<0)name="minecraft:"+name;
        if(!verifiedNames.contains(name))return Optional.empty();
        try{
            return CommandParser.parse(command,permission,r->r.equals(REGISTRY)?verifiedNames:null).output().get("error")==null
                    ?Optional.of(name):Optional.empty();
        }catch(CommandParser.UnsupportedArgument unsupported){return Optional.empty();}
    }
    public static Optional<List<byte[]>> execute(String command,int permission,boolean feedback,
            PreparedCohortService.Player source,PreparedCohortService.CommandAccess access)throws IOException{
        if(permission<2||permission>4||!source.dimension().equals("minecraft:the_nether"))return Optional.empty();
        // The expiring access validates the original source, current operator level, name and command.
        if(!command.startsWith("locate "))return Optional.empty();
        var result=access.knownLocate(command);
        if(result.isEmpty())return access.queuePrivateLocate(command,feedback)?Optional.of(List.of()):Optional.empty();
        return Optional.of(feedback?List.of(response(result.orElseThrow())):List.of());
    }
    public record Located(BlockPos from,LocateSearchTape.Found found){}
    static byte[] response(Located located)throws IOException{
        var f=located.found();var to=f.at().orElseThrow();var from=located.from();
        // Native show_located's integer horizontal square and f32 sqrt. The narrow owner
        // has already excluded unknown distant candidates, but keep its arithmetic order.
        int dx=to.x()-from.x(),dz=to.z()-from.z(),distance=(int)Math.floor((float)Math.sqrt((float)(dx*dx+dz*dz)));
        var coord=new TranslatableText("chat.coordinates",Optional.empty(),List.of(number(to.x()),text("~"),number(to.z()))).toNbt();
        var bracket=new HashMap<String,Tag>(new TranslatableText("chat.square_brackets",Optional.empty(),
                List.of(new TranslatableText.Text(coord))).toNbt().children());
        bracket.put("color",new StringTag("green"));
        var click=new HashMap<String,Tag>();
        click.put("action",new StringTag("suggest_command"));click.put("command",new StringTag("/tp @s "+to.x()+" ~ "+to.z()));
        bracket.put("click_event",new CompoundTag(click));
        var hover=new HashMap<String,Tag>();
        hover.put("action",new StringTag("show_text"));hover.put("value",new TranslatableText("chat.coordinates.tooltip").toNbt());
        bracket.put("hover_event",new CompoundTag(hover));
        return new PlayChatPresentation.SystemMessage(new TranslatableText("commands.locate.structure.success",Optional.empty(),
                List.of(text(f.structure()),new TranslatableText.Text(new CompoundTag(bracket)),number(distance))).toNbt(),false).encode();
    }
}
