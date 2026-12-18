package calcite.wire;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import calcite.wire.MinecraftProtocol.State;

import static calcite.wire.PacketRegistry.Direction.CLIENTBOUND;
import static calcite.wire.PacketRegistry.Direction.SERVERBOUND;
import static calcite.wire.ConnectionPackets.*;

public final class ConnectionPacketsTest {
    public static void main(String[] args) throws Exception {
        List<byte[]> r;
        try(var reader=new BufferedReader(new InputStreamReader(Objects.requireNonNull(
                ConnectionPacketsTest.class.getResourceAsStream("/wire/connection-packets-779.hex")),StandardCharsets.US_ASCII))) {
            r=reader.lines().map(HexFormat.of()::parseHex).toList();
        }
        check(r.size()==12,"native fixtures");
        long challenge=-1234567891234L; int ping=-10, index=0;
        var reason=new NbtCodec.CompoundTag(Map.of("translate",new NbtCodec.StringTag("disconnect.timeout")));
        for(var s:List.of(State.CONFIGURATION,State.PLAY)) {
            for(var d:List.of(CLIENTBOUND,SERVERBOUND)) {
                var k=r.get(index++);
                check(Arrays.equals(k,keepAlive(s,d,challenge)) && readKeepAlive(s,d,k)==challenge,
                        "keepalive "+s+" "+d);
                try { readKeepAlive(s,d,Arrays.copyOf(k,k.length+1)); throw new AssertionError("bad keepalive"); }
                catch(ProtocolException expected) { }
            }
            for(var d:List.of(CLIENTBOUND,SERVERBOUND)) {
                var p=r.get(index++);
                check(Arrays.equals(p,ping(s,d,ping)) && readPing(s,d,p)==ping,"ping/pong "+s+" "+d);
            }
            var p=r.get(index++);
            check(Arrays.equals(p,disconnect(s,reason)) && readDisconnect(s,p).equals(reason),"disconnect "+s);
        }
        check(Arrays.equals(r.get(10),latency(SERVERBOUND,challenge)) && readLatency(SERVERBOUND,r.get(10))==challenge,
                "64-bit play latency request");
        check(Arrays.equals(r.get(11),latency(CLIENTBOUND,challenge)) && readLatency(CLIENTBOUND,r.get(11))==challenge,
                "64-bit play latency response");
        System.out.println("ConnectionPacketsTest: 12 actual Calx challenge/latency/disconnect fixtures and strict frames");
    }
    private static void check(boolean ok,String detail) { if(!ok) throw new AssertionError(detail); }
}
