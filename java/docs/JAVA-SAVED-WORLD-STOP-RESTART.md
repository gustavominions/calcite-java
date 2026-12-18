# Controlled saved-world Play stop and cold restart

The test-only `calcite.world.SavedWorldStopRestartTest` drives two independent
JVM processes with separate loopback endpoints, fresh authenticated fixture
sessions and the verified local Minecraft 26.4.1 registry export. It composes
`SavedWorldStart`, `ConfigSpawnBridge`, `BoundedPlayTranscript`,
`SavedLightingWorld`, the explicit world writer and `PlayerSaveFiles`;
it does not change any production source or listener.

The first JVM joins at the stored position, moves and genuinely breaks an
ordinary saved glowstone as a creative player over encrypted, compressed
TCP. Its player snapshot and cross-region relight are real owner state.
Block/light updates and their sequence acknowledgement arrive on the
socket, but disk still contains the original player and terrain bytes.

An explicit fixture stop shuts down the coordinator with the peer still
connected. The owner freezes its final player data and its detached terrain
write plan. Only after the owner and the Play transport drain does a
separate storage lane write the fixture Anvil plan and the verified UUID's
player file, while the older world lease is still demonstrably held.
Disk omits empty block-light layers. Rebuilding the lighting owner from those
saved files reproduces the published center light packet byte for byte.
The write does not pretend that separate region and player-file writes form
one crash-atomic transaction.

The second fresh JVM takes the released lock, receives a new entity ID and
its own handshake, loads the previously saved position and angles, sees the
updated chunk bytes and extinguished neighboring light, and accepts another
control packet. It leaves without writing. The parent tests the previous
player-save bytes, confirms the client-claimed UUID is untouched, and opens the
world lock again after both generations exit.

The child can write only to the parent-created temporary fixture carrying
the expected ownership marker. No real-world folder, production auth, server
command interface, autosave, live/default listener or same-socket hot-restart
handoff is involved. This test skips unless
`CALCITE_TEST_REGISTRY_SNAPSHOT` names the hash-checked local export.

## Original Calcite region read

Run the optional re-read after building the production and test classes:

```sh
python3 tools/reference/verify-stop-restart.py --upstream "$PINNED_UPSTREAM" \
  --native-adapter "$NATIVE_ADAPTER" --native-receipt "$NATIVE_RECEIPT" \
  --classes target/jdk-build/classes --classes target/jdk-build/test-classes \
  --registry-snapshot "$LOCAL_REGISTRY_EXPORT"
```

The same locked restart fixture exports two temporary regions after the
second JVM exits. The original and Java `region` probes read the center
chunk and the cross-region neighbor without diagnostics and agree on the
uncompressed NBT bytes. The check does not run Play on the original server,
compare independently generated saves, or normalize the chunk's NBT.
