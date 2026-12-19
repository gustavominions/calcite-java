package calcite.wire;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Objects;

/** An explicit one-connection launch edge for callers that already own the verified world lifecycle. */
public final class PreparedLoopbackLauncher implements AutoCloseable {
    public enum Family { IPV4, IPV6 }

    private static final TcpFrameCodec HANDSHAKE=new TcpFrameCodec(TcpFrameCodec.DISABLED,128*1024,128*1024);
    private final ServerSocket listener;
    private final InetSocketAddress bound;
    private final int readTimeoutMillis;
    private boolean claimed,closed;
    private Socket active;

    private PreparedLoopbackLauncher(ServerSocket listener,int readTimeoutMillis) {
        this.listener=listener;
        this.bound=(InetSocketAddress)listener.getLocalSocketAddress();
        this.readTimeoutMillis=readTimeoutMillis;
    }

    public static PreparedLoopbackLauncher bind(Family family,int port,int acceptTimeoutMillis,int readTimeoutMillis)throws IOException {
        if(acceptTimeoutMillis<=0||readTimeoutMillis<=0)throw new IllegalArgumentException("positive launcher timeouts required");
        byte[] address=switch(Objects.requireNonNull(family)) {
            case IPV4 -> new byte[]{127,0,0,1};
            case IPV6 -> new byte[]{0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,1};
        };
        var endpoint=new InetSocketAddress(InetAddress.getByAddress(address),port);
        var listener=new ServerSocket();
        try {
            listener.setSoTimeout(acceptTimeoutMillis);
            listener.bind(endpoint,1);
            return new PreparedLoopbackLauncher(listener,readTimeoutMillis);
        }catch(IOException|RuntimeException failed) {
            try { listener.close(); }
            catch(IOException close) { failed.addSuppressed(close); }
            throw failed;
        }
    }

    public InetSocketAddress boundAddress(){return bound;}

    /** The caller drives the owner's ticks and awaits this run before any storage flush. */
    public LoginConfigurationSession.Result run(LoginConfigurationSession session,
            LoginConfigurationSession.VerifiedSpawnPreparation preparation)throws IOException {
        Objects.requireNonNull(session);Objects.requireNonNull(preparation);
        synchronized(this) {
            if(claimed||closed)throw new IOException("prepared launcher is closed or already used");
            claimed=true;
        }
        try(var lifetime=this) {
            if(!session.usesDirectVerifier())throw new IOException("prepared launcher requires a direct session verifier");
            try(Socket peer=listener.accept()) {
                synchronized(this) {
                    if(closed)throw new IOException("prepared launcher closed during accept");
                    active=peer;
                    listener.close();
                }
                peer.setSoTimeout(readTimeoutMillis);
                readLoginHandshake(peer.getInputStream());
                return session.runWithPreparedLoopback(peer,preparation);
            }
        }
    }

    static void readLoginHandshake(InputStream input)throws IOException {
        var handshake=readHandshake(input);
        if(handshake.intent()!=MinecraftProtocol.Intent.LOGIN||handshake.protocolVersion()!=MinecraftProtocol.PROTOCOL_VERSION)
            throw new ProtocolException("prepared launcher requires a protocol 779 LOGIN handshake");
    }

    static MinecraftProtocol.Handshake readHandshake(InputStream input)throws IOException {
        byte[] packet=HANDSHAKE.read(input);
        if(packet==null)throw new EOFException("connection closed before prepared login handshake");
        return MinecraftProtocol.Handshake.decode(packet);
    }

    /** Abort pending accept or socket I/O. For an orderly drain, stop the prepared owner first. */
    @Override public synchronized void close()throws IOException {
        if(closed)return;
        closed=true;
        try(listener) { if(active!=null)active.close(); }
    }
}
