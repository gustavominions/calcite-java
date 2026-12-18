package calcite.runtime;

import calcite.wire.*;
import java.util.*;
import static calcite.runtime.ConnectionKeepAlive.*;

public final class ConnectionKeepAliveTest {
    static void eq(Object got,Object want){if(!Objects.equals(got,want))throw new AssertionError(got+" != "+want);}
    public static void main(String[] args)throws Exception{
        var play=MinecraftProtocol.State.PLAY;
        var client=PacketRegistry.Direction.SERVERBOUND;
        var server=PacketRegistry.Direction.CLIENTBOUND;
        var a=new ConnectionKeepAlive(1000);
        eq(a.tick(15999),Decision.idle());
        eq(a.tick(16000),new Decision(Kind.CHALLENGE,16000));
        eq(a.answer(16000,16080),true);eq(a.latencyMillis(),20);
        eq(a.tick(30000),Decision.idle());
        eq(a.tick(31000),new Decision(Kind.CHALLENGE,31000));
        eq(a.answer(31000,31040),true);eq(a.latencyMillis(),25);
        eq(a.answer(31000,31041),false);eq(a.tick(31042),Decision.timeout());
        var deadline=new ConnectionKeepAlive(0);deadline.configurationFinished(1200);
        eq(deadline.tick(15000),Decision.idle());eq(deadline.tick(16199),Decision.idle());
        eq(deadline.tick(16200),Decision.timeout());
        var pending=new ConnectionKeepAlive(0);eq(pending.tick(15000).kind(),Kind.CHALLENGE);
        pending.configurationFinished(28000);eq(pending.tick(30000),Decision.timeout());
        var reload=new ConnectionKeepAlive(0);reload.tick(15000);reload.reconfigure(26000);
        eq(reload.pending(),false);eq(reload.tick(40999),Decision.idle());eq(reload.tick(41000),Decision.timeout());
        var restart=new ConnectionKeepAlive(0);restart.tick(15000);
        var adopted=ConnectionKeepAlive.adopt(200,restart.handoff(15100));
        eq(adopted.answer(15000,210),true);eq(adopted.latencyMillis(),27);
        adopted.openListener(700);eq(adopted.latencyMillis(),27);
        eq(adopted.tick(15699),Decision.idle());eq(adopted.tick(15700).kind(),Kind.CHALLENGE);

        for(var phase:List.of(play,MinecraftProtocol.State.CONFIGURATION))for(var direction:List.of(client,server)){
            var body=packet(phase,direction,Long.MIN_VALUE+17);
            eq(challenge(phase,direction,body),Long.MIN_VALUE+17);
            try{challenge(phase,direction,Arrays.copyOf(body,body.length+1));throw new AssertionError("trailing keep-alive bytes accepted");}
            catch(ProtocolException ok){}
        }
        System.out.println("Keep-alive: exact 15s deadlines, rolling latency, malicious/unsolicited ACK denial, registry reconfiguration and carried challenge passed");
    }
}
