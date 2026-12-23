package calcite.runtime;

import calcite.command.StockCommandTree;
import calcite.wire.*;
import calcite.wire.ConfigurationPackets.ChatVisibility;
import java.util.*;

public final class PreparedHelpVisibilityTest {
    public static void main(String[] args)throws Exception{
        for(int perm=0;perm<=1;perm++){
            var cfg=ConfigurationPackets.ClientInformation.defaults();
            var joined=new ConfigurationPackets.ClientInformation(cfg.language(),cfg.viewDistance(),ChatVisibility.HIDDEN,
                    cfg.chatColors(),cfg.modelCustomisation(),cfg.mainHand(),cfg.textFiltering(),cfg.allowsListing(),cfg.particleStatus());
            var admitted=new LoginConfigurationSession.Result(new LoginPackets.Profile(new UUID(10,11),"LocalHelp",List.of()),
                    joined,Optional.empty(),true);
            var route=PreparedOrdinaryHelp.bind(admitted,7,new PlayJoinBootstrap.EntityEvent(7,(byte)(24+perm)),
                    StockCommandTree.ordinary(perm),true);
            var out=new ArrayList<byte[]>();
            var help=PlayChatPackets.writeInbound(new PlayChatPackets.Command("help"));
            route.receive(help,ChatVisibility.HIDDEN,out::add);
            check(out.isEmpty(),"hidden");
            route.receive(help,ChatVisibility.FULL,out::add);
            check(!out.isEmpty(),"full after hidden admission");
            var full=out.stream().map(HexFormat.of()::formatHex).toList();
            out.clear();route.receive(help,ChatVisibility.SYSTEM,out::add);
            check(full.equals(out.stream().map(HexFormat.of()::formatHex).toList()),"system same bytes");
            out.clear();route.receive(help,ChatVisibility.HIDDEN,out::add);
            check(out.isEmpty(),"hide again");
            var invalid=PlayChatPackets.writeInbound(new PlayChatPackets.Command("help a §a"));
            check("multiplayer.disconnect.illegal_characters".equals(route.receive(invalid,ChatVisibility.HIDDEN,out::add)),
                    "validation unaffected by hidden chat");
        }
        System.out.println("ordinary help: HIDDEN -> FULL -> SYSTEM -> HIDDEN, same scoped command replies");
    }
    private static void check(boolean condition,String what){if(!condition)throw new AssertionError(what);}
}
