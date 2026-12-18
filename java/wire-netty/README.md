# Experimental Netty wire backend

This is an **optional server-list listener only**, not the complete Calcite
wire backend. It accepts Minecraft 26.4.1 status and ping over loopback and
refuses login. The main Java server still uses its existing JDK listener.
The separate login/configuration test in the base project does not use this
Netty listener or contact Mojang.

## Build and run (Java 21)

From the repository root:

```sh
mvn -B -DskipTests install
mvn -B -f wire-netty/pom.xml verify
mvn -B -f wire-netty/pom.xml exec:java \
    -Dexec.mainClass=calcite.wire.netty.NettyStatusMain -Dexec.args=25565
```

The optional backend pins [Netty 4.2.22.Final](https://netty.io/news/2026/12/07/4-2-22-Final.html)
and keeps third-party libraries out of the main JDK-only build. It uses
[Netty's NIO event loops](https://netty.io/4.2/api/io/netty/channel/MultiThreadIoEventLoopGroup.html)
and pooled I/O buffers.

- The frame decoder does not advance its index until the bounded frame is
  complete. It transfers one retained reference to an auto-releasing
  consumer, which does not store frame contents. Netty owns the outbound
  buffer after `writeAndFlush`. See the Netty
  [frame decoder API](https://netty.io/4.2/api/io/netty/handler/codec/ByteToMessageDecoder.html)
  and [reference-count rules](https://netty.io/wiki/reference-counted-objects.html).
- Status replies are bounded to 32 KiB. Netty write watermarks are 16/32 KiB,
  with inbound reads disabled when the socket is not writable. An absolute
  handshake/status lifetime and fixed active connection limit bound slow
  connections. The test checks frame reference counts, fragmentation, local
  compatibility, slot exhaustion and expiry.
- This path does not implement encrypted Netty login, signed chat, play
  packets, chunk streaming, or transport migration of existing sessions.

## Measured loopback status path

```sh
mvn -B -f wire-netty/pom.xml test-compile exec:java \
  -Dexec.classpathScope=test -Dexec.mainClass=calcite.wire.netty.NettyStatusBenchmark \
  -Dexec.args="4000 16"
```

On the same cloud host (JDK 21.0.13.1+2, 9 reported processors, 4 Netty workers),
the two measured rounds per backend each used 4,000 sequential connection
lifecycles distributed across 16 client workers, after 1,000 warmup requests
each. The client verified the exact JSON and pong on every connection, with
no errors. The two-round ranges were:

| Status backend | Requests/s | p95 connection time | p99 connection time |
| --- | ---: | ---: | ---: |
| Base JDK | 39,666–44,242 | 0.804–0.806 ms | 1.830–2.987 ms |
| Netty NIO | 20,195–24,447 | 1.390–1.841 ms | 3.448–5.677 ms |

In this short connect/handshake/status/ping/close test, the existing JDK
backend won. This test is not a Calx comparison, GC profile, long-lived
connection measurement, or gameplay benchmark; it cannot establish any of
those results.
