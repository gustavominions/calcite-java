package calcite.wire;

import java.io.IOException;
import java.io.ByteArrayInputStream;
import java.io.PushbackInputStream;
import java.io.SequenceInputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.HashSet;
import java.util.Set;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.function.BooleanSupplier;
import java.nio.ByteBuffer;

/** An explicitly bound listener for independently verified connections. */
public final class PreparedCohortListener implements AutoCloseable {
    private static final int MAX_PENDING_HANDSHAKES=32;
    /** The listening socket is healthy, but one accepted socket could not be admitted. */
    public static final class RejectedConnection extends IOException {
        private RejectedConnection(IOException cause) { super("cohort connection rejected",cause); }
    }
    private final ServerSocket listener;
    private final Set<Connection> connections = new HashSet<>();
    private final int readTimeout, capacity;
    private final PendingConnectionLimit pending;
    private final boolean loopbackOnly,acceptsTransfers,legacyStatus;
    private final Optional<Supplier<WireServer.Status>> status;
    @FunctionalInterface public interface LocalTransportGate {void verify(Socket connection)throws IOException;}
    private volatile LocalTransportGate localTransportGate;
    private volatile ResourcePackDownloads downloads;
    private int admitted;
    private boolean closed,idleAdmissionClosed;

    private PreparedCohortListener(ServerSocket listener,int readTimeout,int capacity,boolean loopbackOnly,boolean acceptsTransfers,
            Optional<Supplier<WireServer.Status>> status,boolean legacyStatus,PendingConnectionLimit pending) {
        this.pending=pending;
        this.listener=listener;this.readTimeout=readTimeout;this.capacity=capacity;this.loopbackOnly=loopbackOnly;
        this.acceptsTransfers=acceptsTransfers;this.status=status;this.legacyStatus=legacyStatus;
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

    /** Accept transfer intents only when explicitly enabled. They still require direct verification. */
    public static PreparedCohortListener bind(InetSocketAddress address,int acceptTimeout,int readTimeout,int capacity,
            Supplier<WireServer.Status> status,boolean acceptsTransfers)throws IOException {
        return bind(address,acceptTimeout,readTimeout,capacity,false,acceptsTransfers,Optional.of(Objects.requireNonNull(status)));
    }

    public static PreparedCohortListener bind(InetSocketAddress address,int acceptTimeout,int readTimeout,int capacity,
            Supplier<WireServer.Status> status,int perAddress,boolean logIps)throws IOException {
        return bind(address,acceptTimeout,readTimeout,capacity,false,false,Optional.of(Objects.requireNonNull(status)),true,perAddress,logIps);
    }

    public static PreparedCohortListener bind(InetSocketAddress address,int acceptTimeout,int readTimeout,int capacity,
            StockStatusRoster roster,StockServerList settings,int perAddress,boolean logIps)throws IOException {
        return bind(address,acceptTimeout,readTimeout,capacity,false,false,
                settings.enabled()?Optional.of(roster):Optional.empty(),settings.legacyEnabled(),perAddress,logIps);
    }

    private static PreparedCohortListener bind(InetSocketAddress address,int acceptTimeout,int readTimeout,int capacity,
            boolean loopbackOnly,Optional<Supplier<WireServer.Status>> status)throws IOException {
        return bind(address,acceptTimeout,readTimeout,capacity,loopbackOnly,false,status);
    }

    private static PreparedCohortListener bind(InetSocketAddress address,int acceptTimeout,int readTimeout,int capacity,
            boolean loopbackOnly,boolean acceptsTransfers,Optional<Supplier<WireServer.Status>> status)throws IOException {
        return bind(address,acceptTimeout,readTimeout,capacity,loopbackOnly,acceptsTransfers,status,true,PendingConnectionLimit.DEFAULT,true);
    }

    private static PreparedCohortListener bind(InetSocketAddress address,int acceptTimeout,int readTimeout,int capacity,
            boolean loopbackOnly,boolean acceptsTransfers,Optional<Supplier<WireServer.Status>> status,boolean legacyStatus,int perAddress,boolean logIps)throws IOException {
        if(address==null||address.isUnresolved()||acceptTimeout<1||readTimeout<1||capacity<2||capacity>4096)
            throw new IllegalArgumentException("invalid cohort listener limits or address");
        var socket=new ServerSocket();
        try {
            socket.setSoTimeout(acceptTimeout);
            socket.bind(address,capacity);
            return new PreparedCohortListener(socket,readTimeout,capacity,loopbackOnly,acceptsTransfers,status,legacyStatus,
                    new PendingConnectionLimit(perAddress,logIps,System.err::println));
        } catch(IOException|RuntimeException failure) {
            try { socket.close(); } catch(IOException close) { failure.addSuppressed(close); }
            throw failure;
        }
    }

    /** Called on the world owner; arbitrary fixed status providers need no roster maintenance. */
    public void refreshStatus(long now,boolean changed,int count,Supplier<java.util.List<WireServer.PlayerSample>> ordered){
        if(status.orElse(null) instanceof StockStatusRoster roster)roster.refresh(now,changed,count,ordered);
    }

    /** Owner installs a published-catalog responder before accepting any connection. */
    public synchronized void withPackDownloads(ResourcePackDownloads responder){
        if(closed||!connections.isEmpty()||downloads!=null)throw new IllegalStateException("pack responder binding");
        downloads=Objects.requireNonNull(responder);
    }

    /** Local holder transport proof precedes the existing Minecraft handshake,
     * but never substitutes the online verifier. Static loopback owner only. */
    public synchronized void withLocalTransportGate(LocalTransportGate gate){
        if(closed||!connections.isEmpty()||localTransportGate!=null||downloads!=null||!listener.getInetAddress().isLoopbackAddress())
            throw new IllegalStateException("local gate binding refused");
        localTransportGate=Objects.requireNonNull(gate);
    }
    public InetSocketAddress boundAddress(){return (InetSocketAddress)listener.getLocalSocketAddress();}

    /** Stop admission while existing connections finish their Play writers. */
    public void stopAccepting()throws IOException {listener.close();}

    /** Exclusive idle cut, for explicitly local supervised operation only.
     * A socket accepted concurrently with this cut is refused before login; any
     * connection already tracked (including a handshake/status ping) blocks sleep. */
    public synchronized boolean idleAdmissionClosed(){return idleAdmissionClosed;}
    /** Native empty-world clock: admitted login/Play counts as a player;
     * a status probe or an unclassified transport does not reset that clock.
     * All transports still block the separate atomic idle admission cut below. */
    public synchronized boolean hasActiveLogin(){return admitted!=0;}

    public synchronized boolean idle(boolean stop)throws IOException {
        if(closed||idleAdmissionClosed||!listener.getInetAddress().isLoopbackAddress()||!connections.isEmpty())return false;
        if(stop){idleAdmissionClosed=true;listener.close();}
        return true;
    }

    /** Accepts without holding the listener lock. A full listener closes only the new socket. */
    public Connection accept()throws IOException {
        var socket=listener.accept();
        try {
            socket.setSoTimeout(readTimeout);
            socket.setTcpNoDelay(true);
            synchronized(this) {
                if(closed||idleAdmissionClosed||loopbackOnly&&!socket.getInetAddress().isLoopbackAddress())
                    throw new IOException("cohort listener cannot admit this connection");
                var ip=socket.getInetAddress();
                long key=pending.key(ip);
                if(!pending.acquire(key,ip,System.nanoTime()))throw new IOException("pre-join address limit reached");
                if(connections.size()-admitted>=MAX_PENDING_HANDSHAKES){
                    pending.release(key);
                    throw new IOException("cohort listener cannot admit this connection");
                }
                var connection=new Connection(socket,key);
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
        private boolean used,loginAdmitted,declaredPreview;
        private volatile MinecraftProtocol.HandshakeInfo handshakeInfo;
        public InetSocketAddress peerAddress(){return (InetSocketAddress) socket.getRemoteSocketAddress();}
        /** No new listener, remote binding or transfer protocol for declared
         * read-only presentation. The existing run() and verifier still own admission. */
        public boolean declaredPreviewLoopback(){
            return loopbackOnly&&!acceptsTransfers&&listener.getInetAddress().isLoopbackAddress()
                    &&socket.getInetAddress().isLoopbackAddress();
        }
        /** Owner-thread finite read cut after the existing Play transport has
         * started. Only narrows the already admitted local socket's deadline. */
        public void declaredPreviewReadDeadline(int millis)throws IOException{
            if(!declaredPreview||!declaredPreviewLoopback()||!used||!loginAdmitted||millis<1||millis>5000)
                throw new IOException("declared preview read deadline outside admitted local owner");
            socket.setSoTimeout(millis);
        }

        public Optional<MinecraftProtocol.HandshakeInfo> handshakeInfo(){return Optional.ofNullable(handshakeInfo);}
        private long pendingKey;
        private Connection(Socket socket,long key){this.socket=socket;this.pendingKey=key;}
        private void joinedOrClosed(){
            synchronized(PreparedCohortListener.this){
                pending.release(pendingKey);
                pendingKey=PendingConnectionLimit.EXEMPT;
            }
        }

        /** Activate the finite read cut only for this explicit local preview.
         * Admission remains the ordinary run() path, not a second login route. */
        public LoginConfigurationSession.Result runDeclaredPreview(LoginConfigurationSession session,
                LoginConfigurationSession.VerifiedSpawnPreparation preparation)throws IOException{
            synchronized(this){
                if(used||declaredPreview||!declaredPreviewLoopback())throw new IOException("invalid declared preview transport");
                declaredPreview=true;
            }
            try{return run(session,preparation);}
            finally{synchronized(this){declaredPreview=false;}}
        }

        /** Returns null for a status-only connection, which never enters login. */
        public LoginConfigurationSession.Result run(LoginConfigurationSession session,
                LoginConfigurationSession.VerifiedSpawnPreparation preparation)throws IOException {
            return run(session,preparation,()->true);
        }

        /** Status probes do not consume player capacity. The callback reserves a service slot for login. */
        public LoginConfigurationSession.Result run(LoginConfigurationSession session,
                LoginConfigurationSession.VerifiedSpawnPreparation preparation,BooleanSupplier reserveLogin)throws IOException {
            Objects.requireNonNull(reserveLogin);
            synchronized(this){
                if(used)throw new IOException("cohort connection already used");
                used=true;
            }
            try(var lifetime=this){
                if(!session.usesDirectVerifier())throw new IOException("cohort requires a direct verifier");
                var local=localTransportGate;if(local!=null)local.verify(socket);
                var handshake=readHandshake();
                if(handshake==null)return null;
                handshakeInfo=handshake.info();
                if(handshake.intent()==MinecraftProtocol.Intent.STATUS){
                    if(status.isPresent())WireServer.serveStatus(socket.getInputStream(),socket.getOutputStream(),status.orElseThrow());
                    return null;
                }
                if(handshake.intent()==MinecraftProtocol.Intent.TRANSFER&&!acceptsTransfers){
                    refuse("multiplayer.disconnect.transfers_disabled");
                    throw new ProtocolException("transfers are disabled");
                }
                if(handshake.intent()!=MinecraftProtocol.Intent.LOGIN&&handshake.intent()!=MinecraftProtocol.Intent.TRANSFER)
                    throw new ProtocolException("cohort requires a login handshake");
                if(handshake.protocolVersion()!=MinecraftProtocol.PROTOCOL_VERSION){
                    refuse(handshake.protocolVersion()<754 ? "multiplayer.disconnect.outdated_client" : "multiplayer.disconnect.incompatible",
                            MinecraftProtocol.VERSION_NAME);
                    throw new ProtocolException("unsupported protocol version");
                }
                boolean accepted;
                synchronized(PreparedCohortListener.this){
                    accepted=!closed&&admitted<capacity&&reserveLogin.getAsBoolean();
                    if(accepted){loginAdmitted=true;admitted++;}
                }
                if(!accepted){
                    refuse("multiplayer.disconnect.server_full");
                    throw new ProtocolException("server is full");
                }
                return session.runWithPreparedConnection(socket,preparation,loopbackOnly,this::joinedOrClosed);
            }
        }

        /** Classify the first read as the native legacy handler does, then replay modern bytes. */
        private MinecraftProtocol.Handshake readHandshake()throws IOException {
            java.io.InputStream input=socket.getInputStream();
            var responder=downloads;
            if(responder!=null){
                // Preserve the ordinary first-read timeout for game clients. GET/HEAD cannot
                // be a Minecraft handshake: modern's second byte is packet ID zero.
                int first=input.read();
                long deadline=System.nanoTime()+ResourcePackDownloads.HEAD_NS;
                if(first<0)throw new java.io.EOFException("connection closed before handshake");
                byte[] want=first=='G'?new byte[]{'G','E','T',' '}:first=='H'?new byte[]{'H','E','A','D',' '}:null;
                byte[] prefix=new byte[want==null?1:want.length];prefix[0]=(byte)first;int n=1;
                if(want!=null){
                    while(n<want.length){
                        long left=deadline-System.nanoTime();
                        if(left<=0)throw new java.net.SocketTimeoutException("pack prefix deadline");
                        socket.setSoTimeout((int)Math.min(readTimeout,Math.max(1,(left+999999L)/1_000_000L)));
                        int next=input.read();if(next<0)throw new java.io.EOFException("connection ended in prefix");
                        prefix[n]=(byte)next;
                        if(prefix[n++]!=want[n-1])break;
                    }
                    if(n==want.length&&java.util.Arrays.equals(prefix,want)){
                        responder.serve(socket,input,prefix,deadline);return null;
                    }
                }
                socket.setSoTimeout(readTimeout);
                input=new SequenceInputStream(new ByteArrayInputStream(prefix,0,n),input);
            }
            if(status.isEmpty()||!legacyStatus)return PreparedLoopbackLauncher.readHandshake(input);
            int first=input.read();
            if(first<0)throw new java.io.EOFException("connection closed before handshake");
            if(first!=0xfe)return PreparedLoopbackLauncher.readHandshake(
                    new SequenceInputStream(new ByteArrayInputStream(new byte[]{(byte)first}),input));
            var probe=new PushbackInputStream(input,8192);
            byte[] bytes=new byte[8192];
            bytes[0]=(byte)first;
            int size=1;
            // A modern frame starting FE must have the next length byte and packet ID.
            int available=Math.min(probe.available(),2);
            if(available>0)size+=probe.readNBytes(bytes,size,available);
            if(size==3&&(bytes[1]&255)==1&&(bytes[2]&255)==0xfa){
                // FA cannot be the packet ID of a modern handshake.
                available=Math.min(probe.available(),bytes.length-size);
                if(available>0)size+=probe.readNBytes(bytes,size,available);
            }
            var kind=LegacyStatus.classify(ByteBuffer.wrap(bytes,0,size)).kind();
            if(kind!=LegacyStatus.Kind.MODERN){
                var output=socket.getOutputStream();
                output.write(LegacyStatus.response(kind,status.orElseThrow().get()));
                output.flush();
                return null;
            }
            probe.unread(bytes,0,size);
            // The probe reads no bytes past a modern handshake, so the session can take the socket.
            return PreparedLoopbackLauncher.readHandshake(probe);
        }

        private void refuse(String key,String... arguments)throws IOException {
            var output=socket.getOutputStream();
            TcpFrameCodec.uncompressed().write(output,LoginPackets.writeTranslatedDisconnect(key,arguments));
            output.flush();
        }

        @Override public void close()throws IOException {
            try { socket.close(); }
            finally { synchronized(PreparedCohortListener.this){
                joinedOrClosed();
                if(connections.remove(this)&&loginAdmitted)admitted--;
            } }
        }
    }

    @Override public void close()throws IOException {
        Set<Connection> remaining;ResourcePackDownloads packResponder;
        synchronized(this){
            if(closed)return;
            closed=true;
            remaining=Set.copyOf(connections);packResponder=downloads;
        }
        if(packResponder!=null)packResponder.close();
        IOException failure=null;
        try { listener.close(); } catch(IOException error){failure=error;}
        for(var connection:remaining)try { connection.close(); }
        catch(IOException error){if(failure==null)failure=error;else failure.addSuppressed(error);}
        if(failure!=null)throw failure;
    }
}
