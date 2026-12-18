package calcite.wire;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.function.Supplier;

/**
 * A bounded TCP status listener for the first port milestone. Login and transfer fail closed;
 * this is not a playable or online-mode server.
 */
public final class WireServer implements AutoCloseable {
    private static final TcpFrameCodec PRE_AUTH = new TcpFrameCodec(TcpFrameCodec.DISABLED, 128 * 1024, 128 * 1024);
    private final InetSocketAddress address;
    private final Supplier<Status> status;
    private final int readTimeoutMillis;
    private final Semaphore connectionSlots;
    private final Set<Socket> clients = ConcurrentHashMap.newKeySet();
    private final ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor();
    private volatile ServerSocket serverSocket;
    private volatile boolean closed;
    private volatile IOException failure;

    public WireServer(InetSocketAddress address, Supplier<Status> status) {
        this(address, status, 128, 5_000);
    }

    public WireServer(InetSocketAddress address, Supplier<Status> status, int maxConnections, int readTimeoutMillis) {
        if (maxConnections <= 0 || readTimeoutMillis <= 0) throw new IllegalArgumentException("positive server limits required");
        this.address = Objects.requireNonNull(address);
        this.status = Objects.requireNonNull(status);
        this.connectionSlots = new Semaphore(maxConnections);
        this.readTimeoutMillis = readTimeoutMillis;
    }

    public record Status(int maxPlayers, int onlinePlayers, String description) {
        public Status {
            if (maxPlayers < 0 || onlinePlayers < 0) throw new IllegalArgumentException("negative player count");
            Objects.requireNonNull(description);
            if (description.length() > 4000) throw new IllegalArgumentException("description too long");
        }

        public String json() {
            return "{\"version\":{\"name\":" + MinecraftProtocol.jsonQuoted(MinecraftProtocol.VERSION_NAME) +
                    ",\"protocol\":" + MinecraftProtocol.PROTOCOL_VERSION + "},\"players\":{\"max\":" + maxPlayers +
                    ",\"online\":" + onlinePlayers + ",\"sample\":[]},\"description\":{\"text\":" +
                    MinecraftProtocol.jsonQuoted(description) + "},\"enforcesSecureChat\":false}";
        }
    }

    public synchronized void start() throws IOException {
        if (closed || serverSocket != null) throw new IllegalStateException("listener already closed or started");
        ServerSocket socket = new ServerSocket();
        try {
            socket.bind(address);
        } catch (IOException e) {
            closeQuietly(socket);
            throw e;
        }
        serverSocket = socket;
        Thread.ofPlatform().daemon().name("calcite-wire-listener").start(() -> accept(serverSocket));
    }

    public InetSocketAddress boundAddress() {
        ServerSocket socket = serverSocket;
        if (socket == null) throw new IllegalStateException("listener has not started");
        return (InetSocketAddress) socket.getLocalSocketAddress();
    }

    /** Non-null if the accept loop failed independently of shutdown. */
    public IOException listenerFailure() { return failure; }

    private void accept(ServerSocket listener) {
        try {
            while (!closed) {
                Socket client = listener.accept();
                if (!connectionSlots.tryAcquire()) {
                    closeQuietly(client);
                    continue;
                }
                clients.add(client);
                if (closed) {
                    release(client);
                    continue;
                }
                try {
                    workers.execute(() -> {
                        try {
                            serve(client);
                        } catch (IOException ignored) {
                            // Invalid packets and per-client timeouts do not stop the acceptor.
                        } finally {
                            release(client);
                        }
                    });
                } catch (RejectedExecutionException shuttingDown) {
                    release(client);
                }
            }
        } catch (IOException e) {
            if (!closed) failure = e;
        }
    }

    private void serve(Socket client) throws IOException {
        client.setSoTimeout(readTimeoutMillis);
        client.setTcpNoDelay(true);
        InputStream in = new BufferedInputStream(client.getInputStream(), 8192);
        OutputStream out = new BufferedOutputStream(client.getOutputStream(), 8192);
        byte[] payload = PRE_AUTH.read(in);
        if (payload == null) return;
        var handshake = MinecraftProtocol.Handshake.decode(payload);
        if (handshake.intent() == MinecraftProtocol.Intent.STATUS) {
            serveStatus(in, out);
            return;
        }

        String message;
        if (handshake.protocolVersion() != MinecraftProtocol.PROTOCOL_VERSION) {
            message = "Unsupported Minecraft version. This development server targets " + MinecraftProtocol.VERSION_NAME + ".";
        } else {
            byte[] hello = PRE_AUTH.read(in);
            if (hello == null) return;
            LoginPackets.readHello(hello);
            message = "Calcite Java development build: playable login is not implemented.";
        }
        send(out, LoginPackets.writeDisconnect(message));
    }

    private void serveStatus(InputStream in, OutputStream out) throws IOException {
        boolean sentStatus = false;
        // Status then ping, or ping only. No unauthenticated request loop.
        for (int count = 0; count < 2; count++) {
            byte[] packet = PRE_AUTH.read(in);
            if (packet == null) return;
            var r = new PacketReader(packet);
            switch (r.varInt()) {
                case 0 -> {
                    r.finish();
                    if (sentStatus) return;
                    sentStatus = true;
                    send(out, new PacketWriter().varInt(0).string(status.get().json(), 32767).toByteArray());
                }
                case 1 -> {
                    long nonce = r.i64();
                    r.finish();
                    send(out, new PacketWriter().varInt(1).i64(nonce).toByteArray());
                    return;
                }
                default -> throw new ProtocolException("Unexpected status packet");
            }
        }
    }

    private static void send(OutputStream out, byte[] payload) throws IOException {
        PRE_AUTH.write(out, payload);
        out.flush();
    }

    private void release(Socket client) {
        closeQuietly(client);
        if (clients.remove(client)) connectionSlots.release();
    }

    @Override
    public synchronized void close() {
        if (closed) return;
        closed = true;
        closeQuietly(serverSocket);
        for (Socket client : clients) release(client);
        workers.shutdownNow();
    }

    private static void closeQuietly(AutoCloseable resource) {
        if (resource == null) return;
        try {
            resource.close();
        } catch (Exception ignored) {
            // The caller owns higher-level error handling.
        }
    }
}
