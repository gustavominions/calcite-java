package calcite;

import calcite.wire.*;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Real retained client socket across the precise idle admission/holder publication gap. */
public final class LocalDeepSleepDrainRaceTest {
    private static final TcpFrameCodec FRAMES=TcpFrameCodec.uncompressed();
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static Socket client(int port,MinecraftProtocol.Intent intent)throws IOException{
        var socket=new Socket("127.0.0.1",port);socket.setSoTimeout(300);
        FRAMES.write(socket.getOutputStream(),new MinecraftProtocol.Handshake(779,"localhost",port,intent).encode());
        if(intent==MinecraftProtocol.Intent.LOGIN)FRAMES.write(socket.getOutputStream(),LoginPackets.writeHello(new LoginPackets.Hello("DrainFixture",new UUID(1756,7))));
        else FRAMES.write(socket.getOutputStream(),new PacketWriter().varInt(0).toByteArray());
        socket.getOutputStream().flush();return socket;
    }
    private static void pending(Socket socket)throws IOException{
        try{int b=socket.getInputStream().read();throw new AssertionError("original socket prematurely returned "+b);}
        catch(SocketTimeoutException expected){}
    }
    public static void main(String[] args)throws Exception{
        int gatePort;try(var reserved=new ServerSocket(0,1,InetAddress.getByName("127.0.0.1"))){gatePort=reserved.getLocalPort();}
        var address=new InetSocketAddress("127.0.0.1",0);String json="{\"description\":\"draining\",\"version\":{\"protocol\":779}}";
        try(var gate=new LocalDeepSleepGate(gatePort);var old=PreparedCohortListener.bind(address,1000,5000,2);
                var successor=PreparedCohortListener.bind(address,5000,5000,2);
                var worker=Executors.newSingleThreadExecutor()){
            var oldPort=old.boundAddress().getPort();gate.ready(new LocalDeepSleepGate.Backend(oldPort,"retired-local-generation",Optional.of(json)));
            check(old.idle(true)&&old.idleAdmissionClosed(),"old child did not close actual idle admission");
            successor.withLocalTransportGate(socket->LocalDeepSleepGate.authenticateChild(socket,"successor-local-generation"));
            try(var login=client(gatePort,MinecraftProtocol.Intent.LOGIN);var status=client(gatePort,MinecraftProtocol.Intent.STATUS)){
                pending(login);pending(status); // old socket refuses, holder still names it
                gate.park();
                status.setSoTimeout(5000);var packet=new PacketReader(FRAMES.read(status.getInputStream()));check(packet.varInt()==0&&packet.string(32767).equals(json),"status during drain was lost");packet.finish();
                FRAMES.write(status.getOutputStream(),new PacketWriter().varInt(1).i64(1756).toByteArray());status.getOutputStream().flush();
                packet=new PacketReader(FRAMES.read(status.getInputStream()));check(packet.varInt()==1&&packet.i64()==1756,"cached status pong");packet.finish();
                long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(3);while(!gate.wakeRequested()&&System.nanoTime()<end)Thread.sleep(10);
                check(gate.wakeRequested(),"retained valid login did not wake");
                var verified=new AtomicInteger();var call=worker.submit(()->{
                    try(var c=successor.accept()){
                        var cfg=new LoginConfigurationSession.Configuration("calcite",List.of("minecraft:vanilla"),List.of(),List.of(),List.of());
                        var session=new LoginConfigurationSession((name,digest,ip)->{verified.incrementAndGet();return Optional.empty();},cfg,new UUID(1756,1),-1,true);
                        try{c.run(session,new LoginConfigurationSession.VerifiedSpawnPreparation(){protected LoginConfigurationSession.VerifiedPreparedSpawn prepareVerified(LoginConfigurationSession.VerifiedPreparation receipt){throw new AssertionError("unverified preparation");}});}
                        catch(IOException expected){} // original client closes before sending credentials
                    }return null;
                });
                gate.starting();gate.ready(new LocalDeepSleepGate.Backend(successor.boundAddress().getPort(),"successor-local-generation",Optional.of(json)));
                login.setSoTimeout(5000);var key=LoginPackets.readServerKey(FRAMES.read(login.getInputStream()));check(key.shouldAuthenticate()&&key.publicKey().length>0,"ordinary online challenge not produced by successor");
                login.close();call.get(5,TimeUnit.SECONDS);check(verified.get()==0,"authentication was attempted without credentials");
            }
        }
        System.out.println("ok: retained LOGIN and STATUS over real idle-cut gap; successor ordinary online challenge, no credentials or verifier substitution");
    }
}
