package calcite;

import calcite.wire.MinecraftProtocol;
import calcite.wire.PacketReader;
import calcite.wire.PacketWriter;
import calcite.wire.TcpFrameCodec;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.*;
import java.util.concurrent.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** Explicit numeric local-only gate; the child still performs the ordinary
 * encrypted online verifier. The gate never reads a Login packet or credential. */
final class LocalDeepSleepGate implements AutoCloseable {
    private static final int MAX_PENDING=64, HANDSHAKE_LIMIT=4108;
    private static final long WAIT_NANOS=TimeUnit.SECONDS.toNanos(60);
    private static final TcpFrameCodec STATUS=new TcpFrameCodec(TcpFrameCodec.DISABLED,131072,131072);
    private static final SecureRandom RANDOM=new SecureRandom();
    private final InetAddress loopback;
    private final ServerSocket listener;
    private final Set<Socket> active=new HashSet<>();
    private final Thread accepts;
    private Backend backend;
    private Optional<String> status=Optional.empty();
    private boolean parked,wake,closed;
    record Backend(int port,String secret,Optional<String> status){}
    record Handshake(MinecraftProtocol.Handshake packet,byte[] raw){}

    LocalDeepSleepGate(int port)throws IOException{
        loopback=InetAddress.getByName("127.0.0.1");
        if(port<1||port>65535)throw new IOException("deep-sleep gate requires fixed numeric IPv4 loopback");
        listener=new ServerSocket();
        try{listener.bind(new InetSocketAddress(loopback,port),MAX_PENDING);}
        catch(IOException failure){listener.close();throw failure;}
        accepts=Thread.ofVirtual().name("local-deep-sleep-gate").start(this::accept);
    }
    private void accept(){
        try{
            while(!listener.isClosed()){
                var s=listener.accept();
                synchronized(this){
                    if(closed||active.size()>=MAX_PENDING||!s.getInetAddress().equals(loopback)){s.close();continue;}
                    active.add(s);
                }
                Thread.ofVirtual().name("local-deep-sleep-peer").start(()->serve(s));
            }
        }catch(IOException failed){if(!listener.isClosed())try{close();}catch(IOException ignored){}}
    }
    synchronized void starting(){backend=null;parked=false;wake=false;notifyAll();}
    synchronized void ready(Backend value){
        if(closed)return;backend=Objects.requireNonNull(value);status=value.status;wake=false;notifyAll();
    }
    synchronized void park(){backend=null;parked=true;notifyAll();}
    synchronized boolean wakeRequested(){return parked&&wake;}
    synchronized boolean closed(){return closed;}
    private record Route(Backend target,Optional<String> cachedStatus){}
    private synchronized Route awaitRoute(MinecraftProtocol.Handshake handshake,Backend refused,long end)throws InterruptedException{
        // A transferred client also came to play. The real successor decides
        // whether transfers are enabled and still owns direct authentication.
        boolean join=(handshake.intent()==MinecraftProtocol.Intent.LOGIN||handshake.intent()==MinecraftProtocol.Intent.TRANSFER)
                &&handshake.protocolVersion()==MinecraftProtocol.PROTOCOL_VERSION;
        while(!closed){
            if(backend!=null&&(refused==null||!backend.secret.equals(refused.secret)))return new Route(backend,null);
            // The old target may still be listed while its atomic idle cut
            // drains. Only the holder can retire that generation or publish a successor.
            if(backend==null){
                if(parked&&handshake.intent()==MinecraftProtocol.Intent.STATUS)return new Route(null,status);
                if(parked&&!join)return null;
                if(join){wake=true;notifyAll();}
            }
            long remaining=end-System.nanoTime();if(remaining<=0)return null;
            TimeUnit.NANOSECONDS.timedWait(this,remaining);
        }
        return null;
    }
    private void serve(Socket client){
        try(client){
            client.setSoTimeout(5000);client.setTcpNoDelay(true);
            Backend target;
            synchronized(this){target=backend;}
            Backend refused=null;Handshake hello=null;long deadline=System.nanoTime()+WAIT_NANOS;
            // An awake child receives the original stream, including a still
            // incomplete handshake or legacy probe, without parsing by the gate.
            while(!closed()){
                if(target==null){
                    if(hello==null){hello=readHandshake(client.getInputStream());if(hello==null)return;}
                    var route=awaitRoute(hello.packet,refused,deadline);if(route==null)return;
                    if(route.target==null){if(route.cachedStatus.isPresent())serveStatus(client,route.cachedStatus.orElseThrow());return;}
                    target=route.target;
                }
                try(var server=new Socket()){
                    try{
                        server.bind(new InetSocketAddress(loopback,0));server.connect(new InetSocketAddress(loopback,target.port),2000);
                        server.setSoTimeout(3000);server.setTcpNoDelay(true);
                        authenticateClient(server,target.secret);
                    }catch(IOException beforeProof){
                        // No application byte has crossed this backend. A concurrent
                        // idle cut can refuse precisely here; retain the original client
                        // and wait for a distinct, holder-confirmed generation. Never
                        // retry the same proof or send its bytes to the failed target.
                        refused=target;target=null;continue;
                    }
                    // After proof the real child has already admitted this transport.
                    // Any later failure is terminal, never a reissued Login stream.
                    if(hello!=null){server.getOutputStream().write(hello.raw);server.getOutputStream().flush();}
                    client.setSoTimeout(0);server.setSoTimeout(0);
                    Thread downstream=Thread.ofVirtual().start(()->{
                        try{server.getInputStream().transferTo(client.getOutputStream());client.shutdownOutput();}
                        catch(IOException ignored){}
                        finally{try{client.close();}catch(IOException ignored){}}
                    });
                    try{client.getInputStream().transferTo(server.getOutputStream());server.shutdownOutput();}
                    catch(IOException ignored){}
                    downstream.join(30000);return;
                }
            }
        }catch(IOException|InterruptedException ignored){if(ignored instanceof InterruptedException)Thread.currentThread().interrupt();}
        finally{synchronized(this){active.remove(client);notifyAll();}}
    }
    static Handshake readHandshake(InputStream in)throws IOException{
        var header=new ByteArrayOutputStream(3);int len=0;
        for(int i=0;i<3;i++){
            int b=in.read();if(b<0)return null;header.write(b);len|=(b&127)<<(7*i);
            if((b&128)==0){
                if(len<1||len>HANDSHAKE_LIMIT)throw new IOException("invalid local gate handshake length");
                var body=in.readNBytes(len);if(body.length!=len)throw new EOFException("short local gate handshake");
                var packet=MinecraftProtocol.Handshake.decode(body);header.write(body);return new Handshake(packet,header.toByteArray());
            }
        }
        throw new IOException("invalid local gate frame");
    }
    static void serveStatus(Socket client,String json)throws IOException{
        boolean sent=false;
        for(int i=0;i<2;i++){
            var body=STATUS.read(client.getInputStream());if(body==null)return;
            var r=new PacketReader(body);
            switch(r.varInt()){
                case 0->{r.finish();if(sent)return;sent=true;STATUS.write(client.getOutputStream(),new PacketWriter().varInt(0).string(json,32767).toByteArray());}
                case 1->{long nonce=r.i64();r.finish();STATUS.write(client.getOutputStream(),new PacketWriter().varInt(1).i64(nonce).toByteArray());client.getOutputStream().flush();return;}
                default->{return;}
            }
            client.getOutputStream().flush();
        }
    }
    private static byte[] random(){byte[] b=new byte[32];RANDOM.nextBytes(b);return b;}
    private static byte[] tag(String secret,String label,byte[] a,byte[] b)throws IOException{
        try{
            var mac=Mac.getInstance("HmacSHA256");mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.US_ASCII),"HmacSHA256"));
            mac.update(label.getBytes(StandardCharsets.US_ASCII));mac.update(a);mac.update(b);return mac.doFinal();
        }catch(java.security.GeneralSecurityException impossible){throw new IOException(impossible);}
    }
    private static byte[] exact(InputStream in)throws IOException{var b=in.readNBytes(32);if(b.length!=32)throw new EOFException("short local gate proof");return b;}
    static void authenticateChild(Socket socket,String secret)throws IOException{
        if(!socket.getInetAddress().equals(InetAddress.getByName("127.0.0.1")))throw new IOException("nonlocal gate peer");
        int previous=socket.getSoTimeout();socket.setSoTimeout(3000);
        try{
            var child=random();var out=socket.getOutputStream();var in=socket.getInputStream();
            out.write(child);out.flush();var holder=exact(in);
            if(!MessageDigest.isEqual(exact(in),tag(secret,"gate",child,holder)))throw new IOException("invalid local gate proof");
            out.write(tag(secret,"child",child,holder));out.flush();
        }finally{socket.setSoTimeout(previous);}
    }
    static void authenticateClient(Socket socket,String secret)throws IOException{
        var in=socket.getInputStream();var out=socket.getOutputStream();var child=exact(in);var holder=random();
        out.write(holder);out.write(tag(secret,"gate",child,holder));out.flush();
        if(!MessageDigest.isEqual(exact(in),tag(secret,"child",child,holder)))throw new IOException("wrong local child proof");
    }
    @Override public void close()throws IOException{
        synchronized(this){
            if(closed)return;closed=true;notifyAll();listener.close();
            for(var s:List.copyOf(active))try{s.close();}catch(IOException ignored){}
        }
    }
}
