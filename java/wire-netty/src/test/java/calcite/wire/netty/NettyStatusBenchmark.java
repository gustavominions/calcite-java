package calcite.wire.netty;

import calcite.wire.WireServer;

import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/** Exact same client workload for both listeners; this is not a gameplay load test. */
public final class NettyStatusBenchmark {
    private NettyStatusBenchmark() {}
    public static void main(String[] args) throws Exception {
        if (args.length > 2) throw new IllegalArgumentException("NettyStatusBenchmark [requests=4000] [concurrency=16]");
        int requests = args.length > 0 ? Integer.parseInt(args[0]) : 4000;
        int concurrency = args.length > 1 ? Integer.parseInt(args[1]) : 16;
        if (requests < 100 || concurrency < 1 || concurrency > 64) throw new IllegalArgumentException("benchmark bounds");
        System.out.printf(Locale.ROOT, "scenario=connect-handshake-status-ping-close jdk=%s cpus=%d requests_per_backend=%d concurrency=%d%n",
                Runtime.version(), Runtime.getRuntime().availableProcessors(), requests, concurrency);
        try (var jdk = new WireServer(NettyStatusTest.LOOPBACK, () -> NettyStatusTest.STATUS, 128, 5000);
             var netty = new NettyStatusServer(NettyStatusTest.LOOPBACK, () -> NettyStatusTest.STATUS, 128, 5000, 4)) {
            jdk.start();
            netty.start();
            int warmup = Math.min(requests, 1000);
            run(null, jdk.boundAddress(), warmup, concurrency);
            run(null, netty.boundAddress(), warmup, concurrency);
            run("jdk round=1", jdk.boundAddress(), requests, concurrency);
            run("netty round=1", netty.boundAddress(), requests, concurrency);
            run("netty round=2", netty.boundAddress(), requests, concurrency);
            run("jdk round=2", jdk.boundAddress(), requests, concurrency);
        }
    }

    private static void run(String label, InetSocketAddress address, int requests, int concurrency) throws Exception {
        try (var pool = Executors.newFixedThreadPool(concurrency)) {
            var next = new AtomicInteger();
            var gate = new CountDownLatch(1);
            var ready = new CountDownLatch(concurrency);
            var latencies = new long[requests];
            var futures = new ArrayList<java.util.concurrent.Future<Void>>();
            Callable<Void> worker = () -> {
                ready.countDown();
                gate.await();
                for (int i; (i = next.getAndIncrement()) < requests;) {
                    long start = System.nanoTime();
                    NettyStatusTest.exchange(address, i, false);
                    latencies[i] = System.nanoTime() - start;
                }
                return null;
            };
            for (int i = 0; i < concurrency; i++) futures.add(pool.submit(worker));
            ready.await();
            long start = System.nanoTime();
            gate.countDown();
            for (var future : futures) future.get();
            long elapsed = System.nanoTime() - start;
            if (label != null) {
                Arrays.sort(latencies);
                System.out.printf(Locale.ROOT, "%s req/s=%.1f p50_ms=%.3f p95_ms=%.3f p99_ms=%.3f requests=%d errors=0%n",
                        label, requests * 1e9 / elapsed, quantile(latencies, 0.5), quantile(latencies, 0.95),
                        quantile(latencies, 0.99), requests);
            }
        }
    }

    private static double quantile(long[] sorted, double percentile) {
        return sorted[(int) Math.ceil(sorted.length * percentile) - 1] / 1_000_000.0;
    }
}
