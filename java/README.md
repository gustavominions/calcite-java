# Calcite Java

**Continuação do porte** — consulte o [README atualizado com regras, estado e checklist](README-PORT.md).

An in-progress Java 21 port of [Calcite](https://github.com/ellipog/calcite),
based on upstream commit `2246d8100a78d9ab7784a3907e5d95fb0e051c80`
and targeting Minecraft Java Edition 26.4.1 (protocol 779).

## Build and run

For a portable release ZIP, launcher configuration and diagnostics, see
[building and operating a distribution](docs/JAVA-DISTRIBUTION.md).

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

The seven standalone recipe-export tests need local arguments supplied
explicitly as described in [the pinned recipe book docs](docs/JAVA-PINNED-STOCK-RECIPE-BOOK.md).
The default test runner reports them as skipped, not passed. It also
reports whole-class skips when the local registry, feature, surface, carver
or structure input required by a class was not configured. The pass total
is a class count, not a count of fixture checks: some classes run baseline
assertions while leaving optional asset replays out. The standalone runner
reserves process exit code 77 for entirely skipped classes.

The development server starts a 20 TPS tick loop and supports Minecraft
server-list status and ping. **It refuses player login; it is not playable.**
Its default bind is loopback. `--port 0` selects an available port and
`--ticks N` makes it exit after N completed ticks. The default listener uses
only the JDK. The [optional Netty module](wire-netty/README.md) also supports
status and ping only; it does not enable playable login.

The separate `--play` mode opens a stock world with Mojang online verification.
Run `java -jar target/jdk-build/calcite-java.jar --play --help` for its required
local inputs. See the [stock-client acceptance gate](docs/JAVA-STOCK-CLIENT-ACCEPTANCE.md)
for the two-player join, edit, and restart checks. This mode is not the default
status listener.

For a no-listener check of an existing save:

```sh
java -jar target/jdk-build/calcite-java.jar --check-world /path/to/world \
  --registry-snapshot /path/to/registry-wire-779.bin
```

The [preflight](docs/JAVA-SAVED-WORLD-BOOTSTRAP.md#packaged-preflight) checks
pinned registry data and the required saved spawn columns. It does not
start the server or change the save.

## Offline recovery to a copy

On POSIX, stop the source server and supply its stock format-2 journal directory:

```sh
java -cp target/jdk-build/calcite-java.jar calcite.world.OfflineWorldRecovery \
  /path/to/source-world /path/to/journals /path/to/new-world
```

To inspect first, use `--preview SOURCE_WORLD JOURNAL_DIRECTORY [LEVEL]` in
place of the positional arguments. Preview reads the journals and affected
source records under the shared world lock and reports expected changes. It
does not make a copy or write anything.

The paths must be separate and the destination must not exist. Pass the journal
level name as a fourth argument if it differs from the source folder name.
Recovery keeps a shared lock on the stopped source while it copies and applies
the journals to the new directory only. It does not write, move or delete the
source world or journal files. Supported records include level and player data,
saved-data files, advancement and stat JSON up to 8 MiB, and inline
terrain/entity chunks. Target directories must already exist in the copy.
Pending native recovery markers, POI,
provider journals and external chunk records are not supported. Failed copies
keep an incomplete marker and cannot be opened by the Java saved-world loader.
Keep the source and journals; this is not an automatic or crash-atomic recovery.

## Evidence and limits

- The [controlled Play save test](docs/JAVA-PLAY-DIG-SAVE.md) edits and reopens an actual fixture chunk. [Ordinary placement](docs/JAVA-PLAY-PLACE-SAVE.md) is verified over the same opt-in Play path. The JDK-only build passes, including a packaged-JAR TCP smoke test for
  status, exact pong, refused login and 80-tick shutdown.
- The test suite includes 841 exact binary64 movement-fixture comparisons.
- The baseline oracle replay matches 4,250 of 85,976 sealed cases against the
  compiled original Calcite. Local optional assets expand the replay: the
  [registry export](docs/JAVA-REGISTRIES-ORACLE.md) adds 167 cases and the
  [verified official bundle](docs/JAVA-ENVIRONMENT-ORACLE.md) adds 92
  environment cases, and the [local material graph export](docs/JAVA-SURFACE-MATERIALS.md) adds 246 surface cases. The [carver](docs/JAVA-CARVERS.md) and [structure](docs/JAVA-STRUCTURES-SEALED-RESULT.md) exports add 227 and 89 cases respectively when their local dependencies are supplied. See the [parity matrix](docs/JAVA-PARITY-STATUS.md) for
  the current count, Linux exclusions, and upstream divergences. None of these assets are bundled. Both full replay gates remain incomplete.
- The optional login transcript reaches the first 22 Play packets in a verified
  clean join, with spawn preparation before FinishConfiguration and admission
  checked after the client acknowledgement. [Pinned vanilla registries](docs/JAVA-VANILLA-REGISTRIES.md) can be generated locally and loaded on both known-pack paths.
  It also tests the optional code-of-conduct and resource-pack tasks. It does
  not open login on the development listener. The [isolated Play test](docs/JAVA-LOOPBACK-PLAY.md) crosses a saved chunk boundary. A [two-peer reconnect test](docs/JAVA-PLAYER-RECONNECT.md) persists and restores one player without blocking the other. [Inventory ingress](docs/JAVA-INVENTORY-LOOPBACK.md) is tested on the same owner. [Concurrent saved-world transfers](docs/JAVA-CONCURRENT-SAVED-REALMS.md) keep teleport acknowledgements, held slots and terrain independent across two encrypted fixture clients.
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
  The `--play` path includes a stock-world runtime and a Mojang verifier.
  The sealed-case score and controlled tests do not certify end-to-end client
  interoperability, complete live gameplay, or production readiness.
- Trusted Java plugins run with process privileges, not in a sandbox. No
  Minecraft JAR, client, or original resource files are bundled; compact numeric compatibility tables are documented with their extractors.

See [parity status and release gates](docs/JAVA-PARITY-STATUS.md), [deterministic QA and fixture provenance](docs/JAVA-ORACLE.md) and
[Java plugins](docs/JAVA-PLUGINS.md). Upstream copyright and MIT terms are
included in the JAR and preserved in the fork's root license.

[Saved-world bootstrap](docs/JAVA-SAVED-WORLD-BOOTSTRAP.md) and the [climate selector](docs/JAVA-CLIMATE-BIOMES.md) are independently tested components.

A [local TCP saved-world admission test](docs/JAVA-SAVED-WORLD-TCP.md) joins an Anvil-backed fixture through the authenticated Play path with a synthetic verifier.

A [saved-world stop/restart fixture](docs/JAVA-SAVED-WORLD-STOP-RESTART.md) verifies that gameplay changes survive two separate local JVM sessions.
