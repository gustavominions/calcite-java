package calcite.runtime;

import calcite.command.StockPlayerSelectors;
import calcite.command.StockWaypointArguments;
import calcite.wire.ConfigurationPackets;
import calcite.wire.NbtCodec.*;
import calcite.wire.TranslatableText;
import java.io.IOException;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import static calcite.runtime.StockCommandFeedback.*;

/** Player-owned slice of native WaypointCommand, without living-mob or other-level waypoint mutation. */
public final class StockWaypointCommand {
    private StockWaypointCommand() {}
    private static final List<String> COLORS=List.of("black","dark_blue","dark_green","dark_aqua","dark_red",
            "dark_purple","gold","gray","dark_gray","blue","green","aqua","red","light_purple","yellow","white");
    private static final int[] RGB={0x000000,0x0000aa,0x00aa00,0x00aaaa,0xaa0000,0xaa00aa,0xffaa00,0xaaaaaa,
            0x555555,0x5555ff,0x55ff55,0x55ffff,0xff5555,0xff55ff,0xffff55,0xffffff};

    public static Optional<List<byte[]>> execute(String command,int permission,boolean feedback,
            PreparedCohortService.Player source,List<PreparedCohortService.Player> players,
            PreparedCohortService.CommandAccess access)throws IOException {
        if(permission<2||permission>4||!command.startsWith("waypoint modify ")||!StockCommandInput.valid(command,permission))
            return Optional.empty();
        var input=new StockCommandInput(command);
        input.take();input.take();
        try {
            String selector=input.take();
            if(!StockWaypointArguments.playerTarget(selector))return Optional.empty();
            var picked=StockPlayerSelectors.select(selector,source,players);
            if(picked.isEmpty())return reply(true,true,"argument.entity.notfound.entity");
            if(picked.size()!=1||!picked.getFirst().dimension().equals(source.dimension()))return Optional.empty();
            String aspect=input.take(),action=input.take();
            String style=null,said,shade=null,digits=null;
            Integer color=null;
            boolean recolor=aspect.equals("color");
            if(aspect.equals("style")){
                style=action.equals("reset")?"minecraft:default":ConfigurationPackets.id(input.take());
                said="commands.waypoint.modify.style";
            }else if(action.equals("reset")){
                said="commands.waypoint.modify.color.reset";
            }else{
                said="commands.waypoint.modify.color";
                if(action.equals("hex")){
                    String hex=input.take();
                    int width=hex.length()/3,rgb=0;
                    for(int i=0;i<3;i++){
                        int part=Integer.parseInt(hex,i*width,(i+1)*width,16);
                        rgb=(rgb<<8)|((width==1?part*17:part)&255);
                    }
                    color=0xff000000|rgb; // HexColorArgument is opaque ARGB; saved data retains it.
                    digits=String.format(Locale.ROOT,"%06X",rgb);
                    shade="#"+digits;
                }else{
                    int id=COLORS.indexOf(action);
                    if(id<0)return Optional.empty();
                    color=RGB[id];digits=shade=action;
                }
            }
            if(input.more()||!access.modifyWaypointIcon(picked.getFirst().id(),style,recolor,color))return Optional.empty();
            return shade==null?reply(feedback,false,said):
                    reply(feedback,false,said,new TranslatableText.Text(new CompoundTag(Map.of(
                            "text",new StringTag(digits),"color",new StringTag(shade)))));
        }catch(IllegalArgumentException|StockPlayerSelectors.UnsupportedOption invalid){return Optional.empty();}
    }
}
