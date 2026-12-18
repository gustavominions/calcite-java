# Calcite Java

An in-progress Java 21 port of [Calcite](https://github.com/ellipog/calcite),
based on upstream commit `2246d8100a78d9ab7784a3907e5d95fb0e051c80`
and targeting Minecraft Java Edition 26.4.1 (protocol 779).

## Build and run

From this directory:

```sh
mvn -B verify
java -jar target/calcite-java-0.1.0-SNAPSHOT.jar --host 127.0.0.1 --port 25565
```

Without Maven:

```sh
./build.sh test
./build.sh package
java -jar target/jdk-build/calcite-java.jar --help
python3 tools/smoke_server.py target/jdk-build/calcite-java.jar
```

The development server starts a 20 TPS tick loop and supports Minecraft
server-list status and ping. **It refuses player login; it is not playable.**
Its default bind is loopback. `--port 0` selects an available port and
`--ticks N` makes it exit after N completed ticks. The default listener uses
only the JDK. The [optional Netty module](wire-netty/README.md) also supports
status and ping only; it does not enable playable login.

## Evidence and limits

- The [controlled Play save test](docs/JAVA-PLAY-DIG-SAVE.md) edits and reopens an actual fixture chunk. [Ordinary placement](docs/JAVA-PLAY-PLACE-SAVE.md) is verified over the same opt-in Play path. The JDK-only build passes, including a packaged-JAR TCP smoke test for
  status, exact pong, refused login and 80-tick shutdown.
- The test suite includes 841 exact binary64 movement-fixture comparisons.
- The independent oracle scorer matched 4,065 of 85,976 cases against the
  compiled original Calcite, including 210 biome and climate cases and 265 legacy chunk-NBT absence cases. Separate corrected chunk fixtures match both references on actual data and errors.
  4,061 also match the published Vanilla hashes; four deep SNBT outcomes
  differ in the references (see [NBT inspection](docs/JAVA-NBT-INSPECTION.md)). On Linux, 381 Windows-only
  fixtures are excluded rather than passed. Using the optional [locally generated registry export](docs/JAVA-REGISTRIES-ORACLE.md), 167 more cases match both references: 4,232 match original Calcite and 4,228 match published Vanilla hashes. The generated export is not included. Both [full replay gates](docs/JAVA-ORACLE.md#full-parity-inventory) fail.
- The optional login transcript reaches the first 22 Play packets in a verified
  clean join, with spawn preparation before FinishConfiguration and admission
  checked after the client acknowledgement. [Pinned vanilla registries](docs/JAVA-VANILLA-REGISTRIES.md) can be generated locally and loaded on both known-pack paths.
  It also tests the optional code-of-conduct and resource-pack tasks. It does
  not open login on the development listener. The [isolated Play test](docs/JAVA-LOOPBACK-PLAY.md) crosses a saved chunk boundary. A [two-peer reconnect test](docs/JAVA-PLAYER-RECONNECT.md) persists and restores one player without blocking the other. [Inventory ingress](docs/JAVA-INVENTORY-LOOPBACK.md) is tested on the same owner.
- [Saved chunk streaming](docs/JAVA-WORLD.md#chunk-data-for-authenticated-play-sessions)
  can encode already-lit 26.4.1 Anvil chunks. The incremental
  [direct sky-source tracker](docs/JAVA-SKY-SOURCES.md), [dynamic light propagation](docs/JAVA-LIGHT-PROPAGATION.md), [saved chunk owner lighting](docs/JAVA-SAVED-LIGHTING-OWNER.md), player movement and
  digging, and region-snapshot plugin calls have standalone parity tests. No
  production listener is wired to the [chunk-view scheduler](docs/JAVA-CHUNK-VIEW.md).
- [Startup compatibility](docs/JAVA-STARTUP.md) covers arguments, properties, and
  first-run EULA handling as standalone components.
- **Performance is below upstream.** In matched oracle round trips against
  the pinned Calx release build, the initial Java adapter delivered
  0.14–0.43× upstream throughput across four verified workloads.
  See [the prior A/B measurements](docs/JAVA-PERFORMANCE.md). Optimization
  is deferred until functional parity.
- Foundations include region scheduling, protocol and storage codecs,
  partial world/light and gameplay models, and a trusted Java plugin host.
  Full online login, playable world streaming, vanilla world generation,
  entities/AI/redstone, native and Wasm plugin execution, and full oracle
  replay/parity are not provided by this milestone.
- Trusted Java plugins run with process privileges, not in a sandbox. No
  Minecraft JAR, client, or original resource files are bundled; compact numeric compatibility tables are documented with their extractors.

See [parity status and release gates](docs/JAVA-PARITY-STATUS.md), [deterministic QA and fixture provenance](docs/JAVA-ORACLE.md) and
[Java plugins](docs/JAVA-PLUGINS.md). Upstream copyright and MIT terms are
included in the JAR and preserved in the fork's root license.

[Saved-world bootstrap](docs/JAVA-SAVED-WORLD-BOOTSTRAP.md) and the [climate selector](docs/JAVA-CLIMATE-BIOMES.md) are independently tested components.

A [local TCP saved-world admission test](docs/JAVA-SAVED-WORLD-TCP.md) joins an Anvil-backed fixture through the authenticated Play path with a synthetic verifier.

A [saved-world stop/restart fixture](docs/JAVA-SAVED-WORLD-STOP-RESTART.md) verifies that gameplay changes survive two separate local JVM sessions.
