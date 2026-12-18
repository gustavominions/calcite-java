package calcite.wire.netty;

import calcite.wire.LegacyStatus;
import calcite.wire.LoginPackets;
import calcite.wire.MinecraftProtocol;
import calcite.wire.PacketReader;
import calcite.wire.ProtocolException;
import calcite.wire.WireServer;
import io.netty.bootstrap.ServerBootstrap;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.PooledByteBufAllocator;
import io.netty.channel.Channel;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.ChannelOption;
import io.netty.channel.FixedRecvByteBufAllocator;
import io.netty.channel.MultiThreadIoEventLoopGroup;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.channel.WriteBufferWaterMark;
import io.netty.channel.group.ChannelGroup;
import io.netty.channel.group.DefaultChannelGroup;
import io.netty.channel.nio.NioIoHandler;
import io.netty.channel.socket.SocketChannel;
import io.netty.channel.socket.nio.NioServerSocketChannel;
import io.netty.handler.codec.ByteToMessageDecoder;
import io.netty.util.ReferenceCountUtil;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/** Experimental Netty 4.2 status-only backend. Publish and login are deliberately disabled. */
public final class NettyStatusServer implements AutoCloseable {
    static final int MAX_FRAME = 128 * 1024;
    private static final int MAX_WRITE = 32 * 1024;
    private static final int RECV_BUFFER = 16 * 1024;
    private final InetSocketAddress bind;
    private final Supplier<WireServer.Status> status;
    private final Semaphore slots;
    private final long lifetimeMillis;
    private final boolean legacyStatus;
    private final MultiThreadIoEventLoopGroup acceptor, workers;
    private final ChannelGroup connections;
    private Channel listener;
    private boolean closed;

    /** Status supplier is called synchronously on a channel event loop and must not block. */
    public NettyStatusServer(InetSocketAddress bind, Supplier<WireServer.Status> status,
                             int maxConnections, long lifetimeMillis, int workerThreads) {
        this(bind, status, maxConnections, lifetimeMillis, workerThreads, true);
    }

    public NettyStatusServer(InetSocketAddress bind, Supplier<WireServer.Status> status,
                             int maxConnections, long lifetimeMillis, int workerThreads, boolean legacyStatus) {
        this.bind = Objects.requireNonNull(bind);
        this.status = Objects.requireNonNull(status);
        if (maxConnections < 1 || lifetimeMillis < 1 || workerThreads < 1) throw new IllegalArgumentException("invalid listener limits");
        this.slots = new Semaphore(maxConnections);
        this.lifetimeMillis = lifetimeMillis;
        this.legacyStatus = legacyStatus;
        var factory = NioIoHandler.newFactory();
        acceptor = new MultiThreadIoEventLoopGroup(1, factory);
        workers = new MultiThreadIoEventLoopGroup(workerThreads, factory);
        connections = new DefaultChannelGroup(workers.next(), true);
    }

    public synchronized void start() throws IOException {
        if (closed || listener != null) throw new IllegalStateException("listener already closed or started");
        var result = new ServerBootstrap().group(acceptor, workers).channel(NioServerSocketChannel.class)
                .childOption(ChannelOption.TCP_NODELAY, true)
                .childOption(ChannelOption.ALLOCATOR, PooledByteBufAllocator.DEFAULT)
                .childOption(ChannelOption.RECVBUF_ALLOCATOR, new FixedRecvByteBufAllocator(RECV_BUFFER))
                .childOption(ChannelOption.WRITE_BUFFER_WATER_MARK, new WriteBufferWaterMark(MAX_WRITE / 2, MAX_WRITE))
                .childHandler(new ChannelInitializer<SocketChannel>() {
                    @Override protected void initChannel(SocketChannel channel) {
                        var requests = new Requests();
                        if (legacyStatus) channel.pipeline().addLast(new FirstRead(requests));
                        channel.pipeline().addLast(new VarintFrameDecoder(), requests);
                    }
                })
                .bind(bind).awaitUninterruptibly();
        if (!result.isSuccess()) throw new IOException("could not bind Netty status listener", result.cause());
        listener = result.channel();
    }

    public synchronized InetSocketAddress boundAddress() {
        if (listener == null) throw new IllegalStateException("listener not started");
        return (InetSocketAddress) listener.localAddress();
    }

    /** Close and join the listener groups from the owning thread, not from a Netty channel callback. */
    @Override public synchronized void close() {
        if (closed) return;
        closed = true;
        if (listener != null) listener.close().awaitUninterruptibly();
        connections.close().awaitUninterruptibly();
        var acceptorDone = acceptor.shutdownGracefully(0, 2, TimeUnit.SECONDS);
        var workersDone = workers.shutdownGracefully(0, 2, TimeUnit.SECONDS);
        acceptorDone.awaitUninterruptibly();
        workersDone.awaitUninterruptibly();
    }

    static final class VarintFrameDecoder extends ByteToMessageDecoder {
        @Override protected void decode(ChannelHandlerContext ctx, ByteBuf buffer, List<Object> out) throws ProtocolException {
            int start = buffer.readerIndex();
            int incoming = buffer.readableBytes();
            int length = 0;
            for (int i = 0; i < 3; i++) {
                if (i >= incoming) return;
                int b = buffer.getUnsignedByte(start + i);
                length |= (b & 127) << (i * 7);
                if ((b & 128) != 0) continue;
                if (length < 1 || length > MAX_FRAME) throw new ProtocolException("invalid Netty frame length");
                int header = i + 1;
                if (incoming - header < length) return;
                buffer.skipBytes(header);
                // Transfer one retained reference. Requests auto-releases and retains no socket data.
                out.add(buffer.readRetainedSlice(length));
                return;
            }
            throw new ProtocolException("Netty frame length exceeds three bytes");
        }
    }

    private static final class FirstRead extends ChannelInboundHandlerAdapter {
        private final Requests requests;
        private boolean first = true;

        private FirstRead(Requests requests) { this.requests = requests; }

        @Override public void channelRead(ChannelHandlerContext ctx, Object message) {
            if (!first || !(message instanceof ByteBuf bytes) || !bytes.isReadable()) {
                ctx.fireChannelRead(message);
                return;
            }
            first = false;
            if (bytes.getUnsignedByte(bytes.readerIndex()) == 0xfe) {
                var probe = LegacyStatus.classify(bytes.nioBuffer());
                if (probe.kind() != LegacyStatus.Kind.MODERN) {
                    try { requests.legacy(ctx, probe.kind()); }
                    finally { ReferenceCountUtil.release(message); }
                    return;
                }
            }
            ctx.fireChannelRead(message);
        }
    }

    private enum State { HANDSHAKE, STATUS, LOGIN, DONE }

    private final class Requests extends SimpleChannelInboundHandler<ByteBuf> {
        private State state = State.HANDSHAKE;
        private boolean reserved, sentStatus;
        private ScheduledFuture<?> deadline;

        @Override public void channelActive(ChannelHandlerContext ctx) {
            reserved = slots.tryAcquire();
            if (!reserved) {
                ctx.close();
                return;
            }
            connections.add(ctx.channel());
            deadline = ctx.executor().schedule(() -> { ctx.close(); }, lifetimeMillis, TimeUnit.MILLISECONDS);
            ctx.fireChannelActive();
        }

        @Override public void channelInactive(ChannelHandlerContext ctx) {
            if (deadline != null) deadline.cancel(false);
            if (reserved) {
                reserved = false;
                slots.release();
            }
            ctx.fireChannelInactive();
        }

        @Override public void channelWritabilityChanged(ChannelHandlerContext ctx) {
            ctx.channel().config().setAutoRead(ctx.channel().isWritable() && state != State.DONE);
            ctx.fireChannelWritabilityChanged();
        }

        @Override public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) { ctx.close(); }

        @Override protected void channelRead0(ChannelHandlerContext ctx, ByteBuf frame) throws ProtocolException {
            if (!reserved || state == State.DONE) return;
            switch (state) {
                case HANDSHAKE -> {
                    // This NIO view shares a retained frame. It is consumed before auto-release.
                    var packet = new PacketReader(frame.nioBuffer());
                    var handshake = MinecraftProtocol.Handshake.decode(packet);
                    if (handshake.intent() == MinecraftProtocol.Intent.STATUS) {
                        state = State.STATUS;
                    } else if (handshake.protocolVersion() != MinecraftProtocol.PROTOCOL_VERSION) {
                        sendArray(ctx, LoginPackets.writeDisconnect(
                                "Unsupported Minecraft version. This development server targets " + MinecraftProtocol.VERSION_NAME + "."), true);
                    } else {
                        state = State.LOGIN;
                    }
                }
                case STATUS -> readStatus(ctx, frame);
                case LOGIN -> {
                    LoginPackets.readHello(new PacketReader(frame.nioBuffer()));
                    sendArray(ctx, LoginPackets.writeDisconnect("Calcite Java development build: playable login is not implemented."), true);
                }
                case DONE -> { }
            }
        }

        private void legacy(ChannelHandlerContext ctx, LegacyStatus.Kind kind) {
            if (!reserved || state != State.HANDSHAKE || !ctx.channel().isWritable()) {
                ctx.close();
                return;
            }
            byte[] raw = LegacyStatus.response(kind, status.get());
            var out = ctx.alloc().ioBuffer(raw.length, raw.length);
            out.writeBytes(raw);
            transfer(ctx, out, true);
        }

        private void readStatus(ChannelHandlerContext ctx, ByteBuf frame) throws ProtocolException {
            var packet = new PacketReader(frame.nioBuffer());
            switch (packet.varInt()) {
                case 0 -> {
                    packet.finish();
                    if (sentStatus) {
                        ctx.close();
                        return;
                    }
                    sentStatus = true;
                    byte[] json = status.get().json().getBytes(StandardCharsets.UTF_8);
                    int size = 1 + varIntSize(json.length) + json.length;
                    ByteBuf out = allocate(ctx, size);
                    if (out == null) return;
                    try {
                        writeVarInt(out, size);
                        out.writeByte(0);
                        writeVarInt(out, json.length);
                        out.writeBytes(json);
                    } catch (RuntimeException failure) {
                        out.release();
                        throw failure;
                    }
                    transfer(ctx, out, false);
                }
                case 1 -> {
                    long nonce = packet.i64();
                    packet.finish();
                    ByteBuf out = allocate(ctx, 9);
                    if (out == null) return;
                    out.writeByte(9).writeByte(1).writeLong(nonce);
                    transfer(ctx, out, true);
                }
                default -> throw new ProtocolException("unexpected Netty status packet");
            }
        }

        private void sendArray(ChannelHandlerContext ctx, byte[] payload, boolean done) {
            var out = allocate(ctx, payload.length);
            if (out == null) return;
            try {
                writeVarInt(out, payload.length);
                out.writeBytes(payload);
            } catch (RuntimeException failure) {
                out.release();
                throw failure;
            }
            transfer(ctx, out, done);
        }

        private ByteBuf allocate(ChannelHandlerContext ctx, int payload) {
            int size = varIntSize(payload) + payload;
            if (size > MAX_WRITE || !ctx.channel().isWritable()) {
                ctx.close();
                return null;
            }
            return ctx.alloc().ioBuffer(size, size);
        }

        private void transfer(ChannelHandlerContext ctx, ByteBuf encoded, boolean done) {
            if (done) {
                state = State.DONE;
                ctx.channel().config().setAutoRead(false);
            }
            // writeAndFlush assumes ownership; the Netty outbound buffer releases after write/failure.
            ctx.writeAndFlush(encoded).addListener(done ? ChannelFutureListener.CLOSE : ChannelFutureListener.CLOSE_ON_FAILURE);
        }
    }

    private static int varIntSize(int n) { return n < 128 ? 1 : n < 16384 ? 2 : 3; }
    private static void writeVarInt(ByteBuf out, int n) {
        while (n >= 128) {
            out.writeByte((n & 127) | 128);
            n >>>= 7;
        }
        out.writeByte(n);
    }
}
