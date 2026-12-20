# Building and operating a Java distribution

The default artifact contains the JDK-only server, launchers, operator
configuration, license notices and read-only diagnostics. It excludes game
assets, worlds, plugins and optional dependency runtimes. The port is still
under development. See the [release gates](JAVA-RELEASE-CHECKLIST.md) for
outstanding verification.

## Package

Install Python 3 and a full JDK 21 or newer. From `java/` run

```sh
python3 tools/package-release.py
```

On Windows use `python` if that is the installed command. Set `JAVA_HOME`
to select a JDK. The ZIP is written under `target/release/`. Use
`--output PATH` to choose a different destination. Packaging compiles the
production sources only and does not run tests. The existing Maven and
`build.sh` workflows remain available for development.

Entries use sorted names, fixed timestamps and fixed permissions. The same
source tree, JDK and Python compression implementation produce the same
bytes. Different compiler versions can produce different class files. The
archive contains `build-info.properties` with the compiler version and
source and JAR SHA-256 hashes. `SHA256SUMS` covers each distributed file
except itself. Maven JAR builds also use a fixed output timestamp.

## Run

Extract the ZIP to a directory. Install Java 21 or newer and supply an
existing world and locally generated assets. The required filenames appear
in the distribution README and in `--play --help`. Consult the
[registry export](JAVA-VANILLA-REGISTRIES.md), [world generation inputs](JAVA-FRESH-WORLD-GENERATION.md)
and [recipe inputs](JAVA-PINNED-STOCK-RECIPE-BOOK.md) documentation for
provenance. Do not redistribute the official game JAR or local asset exports.
Back up the world and stop any other server using it first.

Run `./start.sh` on POSIX or `start.cmd` on Windows. These start online
play with the existing world. The environment variables `CALCITE_WORLD`,
`CALCITE_ASSETS`, `CALCITE_HOST`, `CALCITE_PORT` and
`CALCITE_PLAYERS` override launcher defaults. Relative paths are resolved
from the extracted directory. Additional arguments pass through to
`--play`, including explicit operator grants and trusted plugin paths.
Java plugins execute with process privileges. Online authentication needs
network access to the Mojang session service.

`server.properties` supplies the online watchdog's `max-tick-time` in
milliseconds. A nonpositive value disables the watchdog. The launcher
address and player limit come from the environment variables above.
The default invocation of the JAR without `--play` starts the development
status/ping listener with login closed. Use `--help` for its options.

## Diagnose

Run `python3 diagnose.py` in the extracted directory, optionally passing
`--world PATH --assets PATH`. This checks Java, the JAR entry point,
distribution checksums, asset presence and world metadata presence. It prints
asset hashes for comparison with local provenance. A modified configuration
will differ from the original distribution checksum. The diagnostic is
read-only and returns a nonzero status on a failed check.

For a deeper spawn preflight, stop other world owners and run

```sh
java -jar calcite-java.jar --check-world world --registry-snapshot assets/registry-wire-779.bin
```

The [preflight](JAVA-SAVED-WORLD-BOOTSTRAP.md#packaged-preflight) checks
the spawn preload. It does not exercise authentication, gameplay or every
region. Preserve the original world and the build metadata when reporting
issues. Remove player identifiers and private paths from public reports.
