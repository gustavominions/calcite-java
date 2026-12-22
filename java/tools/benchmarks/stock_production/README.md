# Stock production world equivalence gate

Compare the **real server entry points** before timing them. This driver does not
measure speed. It uses local, independent worlds; it never joins, uploads a save,
or replaces a generator with an oracle implementation.

It creates one stock seed-42 save and copies it byte-for-byte into two new
directories. The Overworld spawn is already materialized; the 5×5 target square
is empty. One saved forced ticket at chunk (64, -64) asks both servers to generate,
light and save exactly the same target columns. Random ticks and natural mobs
are disabled. Use the default End (a nonempty island) or the classic flat
Overworld. Both processes run serially on the same Linux CPU, bind only
127.0.0.1 on an ephemeral port, and use one chunk worker. No client joins.
Both servers keep online authentication and normal service discovery; no
credentials or client connections are used. Each server has a private temporary
home and does not inherit the caller's environment variables. The native server's updater and
telemetry are disabled. If the normal online startup cannot complete in your
environment, stop there rather than disabling authentication.

The gate checks these independently after clean shutdown and a cold reopen:

- All 25 requested coordinates are FULL with saved light. Anvil file presence
  alone is not accepted.
- Exact block and biome IDs, section light presence and nibble bytes, heightmaps,
  and a deterministic reconstruction of the chunk packet from each saved chunk.
  It does **not** claim to capture a live wire packet.
- Canonically ordered saved NBT (only LastUpdate is ignored) and the set of new
  Anvil slots in all three stock dimensions. Any sidecar records are outside this
  empty-sidecar fixture and fail the gate. Extra persisted protochunks fail it too.

The tool returns 0 for an accepted witness and 2 for divergent outputs. Acceptance
does not prove identical internal execution or overall 1:1 parity. This is a
bounded workload, not a server TPS test, and it does not compare updates to the
contents of pre-existing spawn slots. A world that virtualizes simple flat chunks
instead of persisting them can serve the same terrain while correctly failing
this *persistence* gate. Turning off lighting, preloading the target, ignoring
extra slots, or comparing against the terrain-only probe would answer a different
question.

## Run

Use a full local JDK 21 or newer (and Python 3.11+) on Linux with taskset.
Build the real Java server from the desired source checkout. Supply its complete
stock play assets; see [the distribution instructions](../../../docs/JAVA-DISTRIBUTION.md).
Supply the full native **server** executable and its independently verified
source commit/build profile, not the framed Calcite rig adapter. The driver
records the actual executable hash alongside the operator-supplied provenance.
The native cache input is the local 26.4.1 client data stretch documented by the
native source in src/pack/pin.calx: 5,672,648 bytes at offset 14,950,254. It is
verified against the pinned hash, and is neither downloaded nor redistributed
by this driver. Use the explicit EULA flag only after accepting the applicable
Minecraft EULA.

From this directory, with JAVA_CLASSES pointing to the production build output:

    javac --release 21 -cp "$JAVA_CLASSES" -d /path/to/witness-classes StockProductionWitness.java
    python3 run.py --java /path/to/jdk/bin/java --classes /path/to/witness-classes \
      --classes "$JAVA_CLASSES" --assets /path/to/play-assets \
      --native /path/to/native-server --client-data /path/to/vanilla-26.4.1.data \
      --java-commit "$JAVA_SHA" --native-commit "$NATIVE_SHA" --native-profile release \
      --accept-eula --cpu 4 --out /path/to/new-output

The directory retains both isolated saves, server logs, coordinate witnesses,
and equivalence.json. Add --realm overworld for the flat fixture. Change
--timeout if a machine needs longer to persist the target. Nothing here
publishes or uploads outputs. A non-release or no-LTO native build can help
diagnose output equivalence, but is not a substitute for release timing.

The parser and gate tests do not need assets or a server:

    python3 -B -m unittest test_run.py
