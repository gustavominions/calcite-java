# Calcite Java distribution

Install Java 21 or newer. Supply an existing world and the local assets listed
below. Back up the world before starting. This port remains in development.

Run `./start.sh` on Linux or macOS, or `start.cmd` on Windows. The launcher
uses the distribution directory as its working directory and starts online
play. It defaults to `world`, `assets`, `127.0.0.1:25565` and 20 players.
Online authentication requires access to the Mojang session service.

Set `CALCITE_WORLD`, `CALCITE_ASSETS`, `CALCITE_HOST`, `CALCITE_PORT` and
`CALCITE_PLAYERS` in the environment to change those values. Relative paths
are resolved from this directory. Extra launcher arguments are passed to
`--play`, for example `./start.sh --operator UUID=4`. Do not repeat options
already supplied by the launcher. Use `java -jar calcite-java.jar --play --help`
for the full option list. Java plugins execute with process privileges.

Place these files in the assets directory.

- registry-wire-779.bin
- surface.json.gz
- carvers.json.gz
- features.gz
- structures.json.gz
- server-26.4.1.jar
- recipe-properties.tsv
- stonecutter.tsv
- recipe-book.tsv

Game assets and worlds are not included. Obtain inputs locally using the
project's documented export procedures. The `server.properties` file controls
the online tick watchdog through `max-tick-time` in milliseconds.

Run `python3 diagnose.py --world world --assets assets` to check the local
environment. This read-only diagnostic checks presence and hashes, not full
world compatibility. Run `java -jar calcite-java.jar --check-world world
--registry-snapshot assets/registry-wire-779.bin` as a separate preflight.
The preflight does not start a listener or test gameplay.

`SHA256SUMS` contains the distribution file hashes. `build-info.properties`
records the compiler, source hash and JAR hash. Keep a backup of your world
before upgrading or attempting recovery.
