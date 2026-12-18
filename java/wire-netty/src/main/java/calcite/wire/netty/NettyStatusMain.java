package calcite.wire.netty;

import calcite.wire.WireServer;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.concurrent.CountDownLatch;

/** Runs the separate, fail-closed Netty development listener on loopback. */
public final class NettyStatusMain {
    private NettyStatusMain() {}
    public static void main(String[] args) throws Exception {
        if (args.length > 1 || (args.length == 1 && args[0].equals("--help"))) {
            System.out.println("Usage: NettyStatusMain [port=25565]; all binds are loopback; login is unavailable.");
            return;
        }
        int port = args.length == 0 ? 25565 : Integer.parseInt(args[0]);
        var bind = new InetSocketAddress(InetAddress.getLoopbackAddress(), port);
        var server = new NettyStatusServer(bind, () -> new WireServer.Status(20, 0, "Calcite Java (Netty status)"),
                128, 5000, Math.min(4, Runtime.getRuntime().availableProcessors()));
        try {
            server.start();
            var done = new CountDownLatch(1);
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                server.close();
                done.countDown();
            }, "calcite-netty-shutdown"));
            System.out.println("Calcite Java experimental Netty listener on " + server.boundAddress());
            done.await();
        } finally {
            server.close();
        }
    }
}
