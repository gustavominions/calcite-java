package calcite.wire;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

public final class PreparedLoopbackLauncherTest {
    private static final int TIMEOUT=3000;
    private static final TcpFrameCodec FRAMES=TcpFrameCodec.uncompressed();
    private static final LoginConfigurationSession.VerifiedSpawnPreparation UNUSED=new LoginConfigurationSession.VerifiedSpawnPreparation() {
        @Override protected LoginConfigurationSession.VerifiedPreparedSpawn prepareVerified(LoginConfigurationSession.VerifiedPreparation receipt) {
            throw new AssertionError("launcher test must not reach admission");
        }
    };

    public static void main(String[] args)throws Exception {
        preservesNextFrame();
        var config=new LoginConfigurationSession.Configuration("test",List.of("minecraft:vanilla"),List.of(),List.of(),List.of());
        var fixture=new LoginConfigurationSession((name,digest,peer)->{throw new AssertionError("launcher test must not reach verification");},
                config,new UUID(0,1),TcpFrameCodec.DISABLED,false);
        rejectsForwarding(config);
        exercise(PreparedLoopbackLauncher.Family.IPV4,fixture);
        cancelled(fixture);
        cohortHandshakeInfo(fixture);
        localStatusSlots(fixture);
        boolean ipv6=ipv6Available();
        if(ipv6)exercise(PreparedLoopbackLauncher.Family.IPV6,fixture);
        System.out.println("Prepared loopback launcher: exact LOGIN handshake, one accept and socket cleanup; IPv6 "+(ipv6?"verified":"unavailable"));
    }

    private static void localStatusSlots(LoginConfigurationSession fixture)throws Exception {
        var at=new InetSocketAddress(InetAddress.getByName("127.0.0.1"),0);
        try(var listener=PreparedCohortListener.bind(at,TIMEOUT,TIMEOUT,2,()->new WireServer.Status(2,0,"local"),1,false);
            var first=new Socket();var second=new Socket()){
            first.connect(listener.boundAddress(),TIMEOUT);
            second.connect(listener.boundAddress(),TIMEOUT);
            first.setSoTimeout(TIMEOUT);second.setSoTimeout(TIMEOUT);
            try(var a=listener.accept();var b=listener.accept()){
                int nonce=0;
                for(var pair:List.of(java.util.Map.entry(first,a),java.util.Map.entry(second,b))){
                    var sock=pair.getKey();
                    FRAMES.write(sock.getOutputStream(),handshake(779,MinecraftProtocol.Intent.STATUS));
                    FRAMES.write(sock.getOutputStream(),new PacketWriter().varInt(1).i64(++nonce).toByteArray());
                    sock.getOutputStream().flush();
                    expect(null,pair.getValue().run(fixture,UNUSED));
                    var pong=new PacketReader(FRAMES.read(sock.getInputStream()));
                    expect(1,pong.varInt()); expect((long)nonce,pong.i64()); pong.finish();
                }
            }
        }
    }

    private static void cohortHandshakeInfo(LoginConfigurationSession fixture)throws Exception {
        try (var listener=PreparedCohortListener.bind(PreparedLoopbackLauncher.Family.IPV4,0,TIMEOUT,TIMEOUT,2);
             var peer=new Socket()) {
            peer.connect(listener.boundAddress(),TIMEOUT);
            try (var con=listener.accept()) {
                expect(true,con.handshakeInfo().isEmpty());
                FRAMES.write(peer.getOutputStream(),new MinecraftProtocol.Handshake(779,
                        "node.example?_o=play.example%3A25565\0FML3\0",25565,MinecraftProtocol.Intent.LOGIN).encode());
                try {
                    con.run(fixture,UNUSED,()->{
                        var info=con.handshakeInfo().orElseThrow();
                        expect("node.example",info.details().host());
                        expect("play.example",info.details().typedHost());
                        expect(List.of("FML3"),info.markers());
                        return false;
                    });
                    throw new AssertionError("expected admission refusal");
                } catch(ProtocolException refused){expect("server is full",refused.getMessage());}
            }
        }
    }

    private static void preservesNextFrame()throws IOException {
        var hello=new LoginPackets.Hello("LocalProbe",new UUID(0,2));
        var bytes=new ByteArrayOutputStream();
        FRAMES.write(bytes,handshake(779,MinecraftProtocol.Intent.LOGIN));
        FRAMES.write(bytes,LoginPackets.writeHello(hello));
        var input=new ByteArrayInputStream(bytes.toByteArray());
        PreparedLoopbackLauncher.readLoginHandshake(input);
        expect(hello,LoginPackets.readHello(FRAMES.read(input)));
        expect(null,FRAMES.read(input));
    }

    private static void exercise(PreparedLoopbackLauncher.Family family,LoginConfigurationSession fixture)throws Exception {
        one(family,fixture,779,MinecraftProtocol.Intent.LOGIN,"connection closed during login/configuration");
        one(family,fixture,778,MinecraftProtocol.Intent.LOGIN,"requires a protocol 779 LOGIN handshake");
        one(family,fixture,779,MinecraftProtocol.Intent.STATUS,"requires a protocol 779 LOGIN handshake");
    }

    private static void rejectsForwarding(LoginConfigurationSession.Configuration config)throws IOException {
        var forwarded=LoginConfigurationSession.forVelocity("unused-fixture",config,new UUID(0,1),TcpFrameCodec.DISABLED);
        try(var launcher=PreparedLoopbackLauncher.bind(PreparedLoopbackLauncher.Family.IPV4,0,TIMEOUT,TIMEOUT)) {
            try{launcher.run(forwarded,UNUSED);throw new AssertionError("forwarding session accepted");}
            catch(IOException refused){expect("prepared launcher requires a direct session verifier",refused.getMessage());}
        }
    }

    private static void one(PreparedLoopbackLauncher.Family family,LoginConfigurationSession fixture,
                            int version,MinecraftProtocol.Intent intent,String refusal)throws Exception {
        try(var workers=Executors.newVirtualThreadPerTaskExecutor();
                var launcher=PreparedLoopbackLauncher.bind(family,0,TIMEOUT,TIMEOUT);
                var peer=connect(launcher)) {
            var address=launcher.boundAddress();
            expect(true,address.getAddress().isLoopbackAddress());
            expect(family==PreparedLoopbackLauncher.Family.IPV6,address.getAddress() instanceof Inet6Address);
            var running=workers.submit(()->launcher.run(fixture,UNUSED));
            FRAMES.write(peer.getOutputStream(),handshake(version,intent));
            peer.shutdownOutput();
            fails(running,refusal);
            expect(-1,peer.getInputStream().read());
            try{launcher.run(fixture,UNUSED);throw new AssertionError("second accept allowed");}
            catch(IOException refused){expect("prepared launcher is closed or already used",refused.getMessage());}
        }
    }

    private static void cancelled(LoginConfigurationSession fixture)throws Exception {
        try(var workers=Executors.newVirtualThreadPerTaskExecutor();
                var launcher=PreparedLoopbackLauncher.bind(PreparedLoopbackLauncher.Family.IPV4,0,TIMEOUT,TIMEOUT);
                var peer=connect(launcher)) {
            var running=workers.submit(()->launcher.run(fixture,UNUSED));
            FRAMES.write(peer.getOutputStream(),handshake(779,MinecraftProtocol.Intent.LOGIN));
            var socket=accepted(launcher);
            expect(false,socket.isClosed());
            launcher.close();
            fails(running,"");
            expect(true,socket.isClosed());
        }
    }

    private static Socket accepted(PreparedLoopbackLauncher launcher)throws Exception {
        var active=PreparedLoopbackLauncher.class.getDeclaredField("active");
        active.setAccessible(true);
        long deadline=System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(TIMEOUT);
        while(System.nanoTime()<deadline) {
            synchronized(launcher){if(active.get(launcher) instanceof Socket peer)return peer;}
            Thread.sleep(1);
        }
        throw new AssertionError("launcher did not accept the local connection");
    }

    private static Socket connect(PreparedLoopbackLauncher launcher)throws IOException {
        var peer=new Socket();
        try {
            peer.connect(launcher.boundAddress(),TIMEOUT);
            peer.setSoTimeout(TIMEOUT);
            return peer;
        }catch(IOException failure) {
            try { peer.close(); }
            catch(IOException close) { failure.addSuppressed(close); }
            throw failure;
        }
    }

    private static boolean ipv6Available()throws IOException {
        byte[] raw=new byte[16];raw[15]=1;
        try(var probe=new ServerSocket()) {
            probe.bind(new InetSocketAddress(InetAddress.getByAddress(raw),0));
            return true;
        }catch(SocketException unavailable){return false;}
    }

    private static byte[] handshake(int version,MinecraftProtocol.Intent intent) {
        return new MinecraftProtocol.Handshake(version,"localhost",25565,intent).encode();
    }

    private static void fails(Future<?> future,String reason)throws Exception {
        try{future.get(TIMEOUT,TimeUnit.MILLISECONDS);throw new AssertionError("launcher unexpectedly completed Play");}
        catch(ExecutionException denied) {
            if(!(denied.getCause() instanceof IOException io)||!io.getMessage().contains(reason))throw denied;
        }
    }

    private static void expect(Object expected,Object actual) {
        if(!Objects.equals(expected,actual))throw new AssertionError("expected "+expected+", got "+actual);
    }
}
