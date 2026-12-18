# Saved-realm transfer and player pose writeback

This is an explicit bounded-session path; it does not activate the default listener, change account authentication, or introduce autosaving. The operator must keep the existing world lock, run the Play/store lanes, and serialize player saves and readmission.

- After Configuration ACK, the saved-world owner obtains a realm anchor from the exact committed placement, verified profile, and current locked world. The transfer request must carry the current anchor, not an earlier anchor with the same entity or a landing for another locked world that happens to use matching dimension names. Realm transfer replaces the source anchor but retains the admission that identifies the player.
- After the owner closes the session, its close observation includes the authoritative realm and motion snapshot. On a clean close, the preparation can detach one pose write; on a failed close, it returns no write. The storage lane may explicitly commit that plan once, while the original world lock is still held. It rechecks the earlier primary document and refuses recovered, changed, or stale writes. The UUID is the verified profile ID, never the UUID suggested by the client. No network callback touches disk.
- The plan writes current DataVersion, verified UUID, Dimension (string), Pos (three doubles), and Rotation (yaw and pitch floats) to players/data/UUID.dat, preserving other tags and the exact previous primary as .dat_old. The original uses the live player's dimension via saved_player and player_tag in src/server/network.calx and the same filenames and backup convention in src/storage/players.calx. It also saves full gameplay state, statistics and advancements, which are **not** part of this pose-only path. Journal, full inventory writeback, entity sidecar changes, and data fixes remain out of scope.

## Reproducible fixture

Run calcite.world.SavedRealmPosePersistenceTest with assertions and CALCITE_TEST_REGISTRY_SNAPSHOT pointing to the verified local 26.4.1 registry export. It opens actual loopback encrypted/compressed Login → Configuration → Play twice, with independent world locks and a local fixture verifier. It refuses a landing from a second simultaneously locked world, rejects the previous source anchor after crossing, moves and collides in the destination, writes only the verified player's pose under the old lock, and reopens on the destination's actual Anvil terrain with the exact saved position and facing. A detached plan from the second session cannot write after that session's world lock closes. The claimed-UUID file, level metadata, and all source and destination regions remain byte-identical.

If CALCITE_TEST_REALM_POSE_EXPORT points to an empty existing directory, the test additionally copies its two disposable player files into it (no overwrite). Compile tools/native/saved_realm_pose.calx in a scratch copy of the original pinned Calx source tree (commit 2246d8100a78d9ab7784a3907e5d95fb0e051c80). Running the fixture on the export invokes the unmodified original compressed NBT reader and saved-position codec:

    minecraft:overworld: 8.5, 64.0, 8.65; 39.0, 9.0
    fixture:deep: -0.5, 64.0, -0.5; -45.0, 12.0

The reopened yaw is 39 rather than the first accepted move's 37 because a later wall-blocked move still accepted its look change. This is verified from the owner snapshot. The native check proves file interoperability and exact projected values, not byte-for-byte regeneration of a full vanilla player document.
