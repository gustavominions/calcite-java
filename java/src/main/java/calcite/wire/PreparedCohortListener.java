package calcite.wire;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.HashSet;
import java.util.Set;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

/** An explicitly bound listener for independently verified connections. */
public final class PreparedCohortListener implements AutoCloseable {
    /** The listening socket is healthy, but one accepted socket could not be admitted. */
    public static final class RejectedConnection extends IOException {
        private RejectedConnection(IOException cause) { super("cohort connection rejected",cause); }
    }
    private final ServerSocket listener;
    private final Set<Connection> connections = new HashSet<>();
    private final int readTimeout, capacity;
    private final boolean loopbackOnly;
    private final Optional<Supplier<WireServer.Status>> status;
    private boolean closed;

    private PreparedCohortListener(ServerSocket listener,int readTimeout,int capacity,boolean loopbackOnly,
            Optional<Supplier<WireServer.Status>> status) {
        this.listener=listener;this.readTimeout=readTimeout;this.capacity=capacity;this.loopbackOnly=loopbackOnly;this.status=status;
    }

    public static PreparedCohortListener bind(PreparedLoopbackLauncher.Family family,int port,
            int acceptTimeout,int readTimeout,int capacity)throws IOException {
        byte[] address=switch(family) {
            case IPV4 -> new byte[]{127,0,0,1};
            case IPV6 -> {var bytes=new byte[16];bytes[15]=1;yield bytes;}
        };
        return bind(new InetSocketAddress(InetAddress.getByAddress(address),port),acceptTimeout,readTimeout,capacity,true,Optional.empty());
    }

    /** Bind a configured server address; every accepted connection still requires direct verification. */
    public static PreparedCohortListener bind(InetSocketAddress address,int acceptTimeout,int readTimeout,int capacity)throws IOException {
        return bind(address,acceptTimeout,readTimeout,capacity,false,Optional.empty());
    }

    /** Serve modern status and ping on the same socket as verified login. */
    public static PreparedCohortListener bind(InetSocketAddress address,int acceptTimeout,int readTimeout,int capacity,
            Supplier<WireServer.Status> status)throws IOException {
        return bind(address,acceptTimeout,readTimeout,capacity,false,Optional.of(Objects.requireNonNull(status)));
    }

    private static PreparedCohortListener bind(InetSocketAddress address,int acceptTimeout,int readTimeout,int capacity,
            boolean loopbackOnly,Optional<Supplier<WireServer.Status>> status)throws IOException {
        if(address==null||address.isUnresolved()||acceptTimeout<1||readTimeout<1||capacity<2||capacity>4096)
            throw new IllegalArgumentException("invalid cohort listener limits or address");
        var socket=new ServerSocket();
        try {
            socket.setSoTimeout(acceptTimeout);
            socket.bind(address,capacity);
            return new PreparedCohortListener(socket,readTimeout,capacity,loopbackOnly,status);
        } catch(IOException|RuntimeException failure) {
            try { socket.close(); } catch(IOException close) { failure.addSuppressed(close); }
            throw failure;
        }
    }

    public InetSocketAddress boundAddress(){return (InetSocketAddress)listener.getLocalSocketAddress();}

    /** Stop admission while existing connections finish their Play writers. */
    public void stopAccepting()throws IOException {listener.close();}

    /** Accepts without holding the listener lock. A full listener closes only the new socket. */
    public Connection accept()throws IOException {
        var socket=listener.accept();
        try {
            socket.setSoTimeout(readTimeout);
            synchronized(this) {
                if(closed||connections.size()>=capacity||loopbackOnly&&!socket.getInetAddress().isLoopbackAddress())
                    throw new IOException("cohort listener cannot admit this connection");
                var connection=new Connection(socket);
                connections.add(connection);
                return connection;
            }
        } catch(IOException failure) {
            try { socket.close(); } catch(IOException close) { failure.addSuppressed(close); }
            throw new RejectedConnection(failure);
        } catch(RuntimeException failure) {
            try { socket.close(); } catch(IOException close) { failure.addSuppressed(close); }
            throw failure;
        }
    }

    public final class Connection implements AutoCloseable {
        private final Socket socket;
        private boolean used;
        private Connection(Socket socket){this.socket=socket;}

        /** Returns null for a status-only connection, which never enters login. */
        public LoginConfigurationSession.Result run(LoginConfigurationSession session,
                LoginConfigurationSession.VerifiedSpawnPreparation preparation)throws IOException {
            synchronized(this){
                if(used)throw new IOException("cohort connection already used");
                used=true;
            }
            try(var lifetime=this){
                if(!session.usesDirectVerifier())throw new IOException("cohort requires a direct verifier");
                var handshake=PreparedLoopbackLauncher.readHandshake(socket.getInputStream());
                if(handshake.intent()==MinecraftProtocol.Intent.STATUS&&status.isPresent()){
                    WireServer.serveStatus(socket.getInputStream(),socket.getOutputStream(),status.orElseThrow());
                    return null;
                }
                if(handshake.intent()!=MinecraftProtocol.Intent.LOGIN||handshake.protocolVersion()!=MinecraftProtocol.PROTOCOL_VERSION)
                    throw new ProtocolException("cohort requires a supported login handshake");
                return loopbackOnly ? session.runWithPreparedLoopback(socket,preparation)
                        : session.runWithPreparedConnection(socket,preparation);
            }
        }

        @Override public void close()throws IOException {
            try { socket.close(); }
            finally { synchronized(PreparedCohortListener.this){connections.remove(this);} }
        }
    }

    @Override public void close()throws IOException {
        Set<Connection> remaining;
        synchronized(this){
            if(closed)return;
            closed=true;
            remaining=Set.copyOf(connections);
        }
        IOException failure=null;
        try { listener.close(); } catch(IOException error){failure=error;}
        for(var connection:remaining)try { connection.close(); }
        catch(IOException error){if(failure==null)failure=error;else failure.addSuppressed(error);}
        if(failure!=null)throw failure;
    }
}
