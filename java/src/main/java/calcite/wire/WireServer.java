package calcite.wire;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.SequenceInputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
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
    private final boolean legacyStatus;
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
        this(address, status, maxConnections, readTimeoutMillis, true);
    }

    public WireServer(InetSocketAddress address, Supplier<Status> status, int maxConnections, int readTimeoutMillis,
                      boolean legacyStatus) {
        if (maxConnections <= 0 || readTimeoutMillis <= 0) throw new IllegalArgumentException("positive server limits required");
        this.address = Objects.requireNonNull(address);
        this.status = Objects.requireNonNull(status);
        this.connectionSlots = new Semaphore(maxConnections);
        this.readTimeoutMillis = readTimeoutMillis;
        this.legacyStatus = legacyStatus;
    }

    public record PlayerSample(UUID id, String name) {
        public PlayerSample {
            Objects.requireNonNull(id);
            Objects.requireNonNull(name);
            if (name.length() > 16) throw new IllegalArgumentException("sample name too long");
        }
    }

    public record Status(int maxPlayers, int onlinePlayers, String description, List<PlayerSample> sample,
                         Optional<StatusIcon> favicon, boolean enforcesSecureChat, String contact) {
        public Status(int maxPlayers, int onlinePlayers, String description) {
            this(maxPlayers, onlinePlayers, description, List.of(), Optional.empty(), false, "");
        }

        public Status {
            if (maxPlayers < 0 || onlinePlayers < 0) throw new IllegalArgumentException("negative player count");
            Objects.requireNonNull(description);
            if (description.length() > 4000) throw new IllegalArgumentException("description too long");
            sample = List.copyOf(sample);
            if (sample.size() > 12) throw new IllegalArgumentException("too many sampled players");
            Objects.requireNonNull(favicon);
            Objects.requireNonNull(contact);
            if (contact.length() > 4000) throw new IllegalArgumentException("contact too long");
        }

        /** Play advertises the same literal description and checked icon as the status response. */
        public PlayJoinBootstrap.ServerData playServerData() {
            return new PlayJoinBootstrap.ServerData(new NbtCodec.StringTag(description),favicon.map(StatusIcon::png));
        }

        public String json() {
            StringBuilder out = new StringBuilder("{");
            if (!description.isEmpty()) {
                out.append("\"description\":");
                quoteStatus(out, description);
                out.append(',');
            }
            out.append("\"players\":{\"max\":").append(maxPlayers).append(",\"online\":").append(onlinePlayers);
            if (!sample.isEmpty()) {
                out.append(",\"sample\":[");
                for (int i = 0; i < sample.size(); i++) {
                    if (i != 0) out.append(',');
                    PlayerSample player = sample.get(i);
                    out.append("{\"id\":\"").append(player.id()).append("\",\"name\":");
                    quoteStatus(out, player.name());
                    out.append('}');
                }
                out.append(']');
            }
            out.append("},\"version\":{\"name\":");
            quoteStatus(out, MinecraftProtocol.VERSION_NAME);
            out.append(",\"protocol\":").append(MinecraftProtocol.PROTOCOL_VERSION).append('}');
            favicon.ifPresent(icon -> out.append(",\"favicon\":\"data:image/png;base64,").append(icon.base64()).append('"'));
            if (enforcesSecureChat) out.append(",\"enforcesSecureChat\":true");
            if (!contact.isEmpty()) {
                out.append(",\"contact\":");
                quoteStatus(out, contact);
            }
            return out.append('}').toString();
        }
    }

    private static void quoteStatus(StringBuilder out, String value) {
        out.append('"');
        for (int i = 0; i < value.length(); i++) {
            char ch = value.charAt(i);
            switch (ch) {
                case '"', '\\' -> out.append('\\').append(ch);
                case '\b' -> out.append("\\b");
                case '\f' -> out.append("\\f");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (ch < 32 || ch == 0x2028 || ch == 0x2029) {
                        out.append("\\u");
                        for (int bit = 12; bit >= 0; bit -= 4) out.append(Character.forDigit((ch >>> bit) & 15, 16));
                    } else out.append(ch);
                }
            }
        }
        out.append('"');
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
        InputStream raw = client.getInputStream();
        OutputStream out = new BufferedOutputStream(client.getOutputStream(), 8192);
        if (legacyStatus) {
            byte[] first = new byte[8192];
            int size = raw.read(first);
            if (size < 0) return;
            var probe = LegacyStatus.classify(ByteBuffer.wrap(first, 0, size));
            if (probe.kind() != LegacyStatus.Kind.MODERN) {
                out.write(LegacyStatus.response(probe.kind(), status.get()));
                out.flush();
                return;
            }
            raw = new SequenceInputStream(new ByteArrayInputStream(first, 0, size), raw);
        }
        InputStream in = new BufferedInputStream(raw, 8192);
        byte[] payload = PRE_AUTH.read(in);
        if (payload == null) return;
        var handshake = MinecraftProtocol.Handshake.decode(payload);
        if (handshake.intent() == MinecraftProtocol.Intent.STATUS) {
            serveStatus(in, out, status);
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

    static void serveStatus(InputStream in, OutputStream out, Supplier<Status> status) throws IOException {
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
                    String json = status.get().json();
                    if (json.length() > 32767) throw new ProtocolException("status response exceeds string budget");
                    send(out, new PacketWriter().varInt(0).string(json, 32767).toByteArray());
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
