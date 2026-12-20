# Local stock-client acceptance

This gate tests the packaged Java server with **two unmodified Minecraft Java
Edition 26.4.1 clients (protocol 779)**. It is separate from the sealed parity
score, TCP fixture suite, and upstream Fabric showcase. A server boot, server-list
ping, or a synthetic client's successful transcript does not pass this gate.

## Setup

- Package the revision being tested using the [distribution build](JAVA-DISTRIBUTION.md).
  Use a fresh disposable world, not a player's real world. Record the Git
  revision, JAR SHA-256, operating system and Java version.
- Prepare the nine verified inputs listed by `--play --help` in a local assets
  directory: the [registry export](JAVA-VANILLA-REGISTRIES.md), the surface,
  carver, feature and structure exports, and the official 26.4.1 server bundle.
  Generate the [recipe properties](JAVA-PINNED-STOCK-RECIPE-PROPERTIES.md),
  [stonecutter table](JAVA-PINNED-STOCK-STONECUTTER.md), and
  [complete recipe catalog](JAVA-PINNED-STOCK-RECIPE-BOOK.md) as
  `recipe-properties.tsv`, `stonecutter.tsv`, and `recipe-book.tsv`.
  Hash the inputs and keep the bundle and exports local.
- Use the standard launcher and its included runtime. Two consenting licensed
  players sign into their own accounts in their launcher and select 26.4.1
  without Fabric, other mods, or external input relays. Do not collect, copy,
  renew, or put credentials in command arguments. The server must be able to
  reach Mojang's session service. Do not turn off online verification to get the
  test to pass.
- Use loopback when both clients are on the server computer. If the two players
  use different computers, run only on an approved, isolated test network and
  explicitly bind the server to its private interface. Do not expose or forward
  the port to the internet.

## Run

The first run creates a new flat world without structures. Both commands accept
the same JAR and assets. Substitute the verified UUID of participant A, supplied
by that participant, for `PLAYER_A_UUID`. The level 2 grant is for this disposable
world only; player B is not an operator.

```sh
java -jar calcite-java.jar --play --world acceptance-world --assets assets --host 127.0.0.1 --port 25565 --players 2 --create-flat-seed 42 --operator PLAYER_A_UUID=2 --ticks 12000
```

Wait for the online listener. Connect both clients to `127.0.0.1:25565` from
Multiplayer, not single-player. On the isolated-network variant both clients
use the server's approved private address.

1. **Join and move.** Each player reaches Play, sees the other player's avatar,
   and walks across a chunk boundary. Both observe the other's movement.
   Record the client version, coordinates and observation from both sides.
2. **Edit in game.** A uses `/give @s minecraft:glowstone 3` in the disposable
   world, then places two blocks using ordinary right-clicks and breaks one
   using normal gameplay. B independently confirms both the remaining block
   and the empty position, without reconnecting or refreshing chunks. Record
   coordinates and A's held stack. If a command or action fails, record which
   one instead of substituting a server-side block edit.
3. **Reconnect while B stays.** A records a distinctive position and selected
   slot, cleanly disconnects and rejoins while B is still moving. Verify
   A's pose, remaining inventory and the placed block; B stays connected and
   sees A again. Record IDs publicly only as A/B.
4. **Save and restart.** Stop the first process gracefully, or let its bounded
   tick count finish; do not force-kill it. Wait for the process to exit and the
   save lease to be released. Start a fresh JVM with the same world and
   **without** the creation flag:

```sh
java -jar calcite-java.jar --play --world acceptance-world --assets assets --host 127.0.0.1 --port 25565 --players 2 --operator PLAYER_A_UUID=2 --ticks 6000
```

5. **Check disk-backed state.** Both rejoin. Confirm A's position and held
   stock, and that the placed block persisted while the broken position is
   still empty. Capture both clients' observations and the two processes'
   exit results. For an independent storage check, take a copy after shutdown
   and inspect the expected player and region records without touching the
   source save.

## Evidence

Record each row as passed, failed, or not run. Keep server and both client log
excerpts, screenshots with timestamps, the revision and artifact/asset hashes,
and phase-specific failures. Redact player identifiers, local paths and private
chat before sharing; don't attach account files, launcher data or replay tapes.
Auth, the first Play/chunk handoff, motion, edits, reconnect, and cold restart
are distinct checkpoints. If a client is unavailable, mark the live gate not
run even if startup and socket fixtures pass. This test does not certify
public hosting, every game mechanic, or performance parity.
