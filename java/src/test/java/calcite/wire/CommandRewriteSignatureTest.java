package calcite.wire;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** A changed command must not borrow any signature for the original text. */
public final class CommandRewriteSignatureTest {
    private static AuthenticatedPlayChat adapter(boolean secure){
        var r=new LoginConfigurationSession.Result(new LoginPackets.Profile(new UUID(813,9),"Steve",List.of()),
                ConfigurationPackets.ClientInformation.defaults(),Optional.empty(),false);
        return new AuthenticatedPlayChat(r,secure,List.of(),()->true);
    }
    public static void main(String[] args)throws Exception{
        var secure=adapter(true);
        for(String text:List.of("say rewritten","msg Steve rewritten","me rewritten")){
            var d=secure.validateRewrittenUnsigned(text,4,n->null,0);
            eq(d,new AuthenticatedPlayChat.Notice("chat.disabled.invalid_command_signature"));
        }
        eq(secure.validateRewrittenUnsigned("/edit undo rewritten",4,n->null,0),
                new AuthenticatedPlayChat.CommandAccepted("/edit undo rewritten",List.of()));
        eq(secure.validateRewrittenUnsigned("say\nrewritten",4,n->null,0),
                new AuthenticatedPlayChat.Notice("chat.disabled.invalid_command_signature"));
        var current=secure.receive(PlayChatPackets.writeInbound(new PlayChatPackets.Command("help")),0);
        if(!(current instanceof AuthenticatedPlayChat.RequestRouting request))throw new AssertionError("rewrite consumed/closed conversation");
        eq(secure.validateCommand(request,4,n->null,0),new AuthenticatedPlayChat.CommandAccepted("help",List.of()));
        var unsigned=adapter(false).validateRewrittenUnsigned("say rewritten",4,n->null,0);
        if(!(unsigned instanceof AuthenticatedPlayChat.CommandAccepted accepted)
                ||accepted.arguments().size()!=1||accepted.arguments().getFirst().message().signature().isPresent())
            throw new AssertionError("rewrite was not treated as unsigned");
        System.out.println("CommandRewriteSignatureTest: secure signable rewrites refused, non-signable unchanged chain, unsecured unsigned");
    }
    private static void eq(Object a,Object b){if(!java.util.Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
}
