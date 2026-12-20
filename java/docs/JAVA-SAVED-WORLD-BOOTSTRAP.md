# Opening an existing saved world without launching a listener

## Exclusive stock startup

The ticketed stock factory can initialize a current save whose `initialized`
flag is false. It selects the Overworld spawn using the saved seed and stock
generator, loading existing columns and publishing missing columns through the
exclusive stock storage owner. It stages `level.dat_old` and the updated
`level.dat` after selection, preserving other NBT fields. The clock owner is
captured after initialization. Ordinary opens and preflight remain read-only
with respect to saved content and reject uninitialized worlds.

When the saved bonus-chest option is set, startup attempts the stock feature
at the spawn chunk using the level's nondeterministic random stream. It writes
the chest's loot-table reference and supported torches, with updated lighting
and heightmaps. If no suitable position exists, the feature places nothing.
Changes across columns and level metadata are not crash-atomic. A write failure
fences the open lease; inspect the save before reopening.

`SavedWorldStart` opens one existing 26.4.1 vanilla world under an explicit
`session.lock` lease. It reads current `level.dat`,
`data/minecraft/world_gen_settings.dat`, world clocks, and the supported
static world border and game rules. Dimension paths follow the current
`dimensions/<namespace>/<path>/region` layout. Geometry and skylight follow
the verified vanilla 26.4.1 dimension types, with the pinned generator's sea
level and dimension order. Paused or frozen clocks report zero sync rate.
Only the session lock file may be created by opening the world; no saved
content or world directories are written.

Call `prepare(verifiedResult)` on a storage lane before invoking the
configuration spawn bridge. It resolves only the verified UUID under
`players/data` with a non-writing player save reader, including
`.dat_old` fallback without creating corruption copies. It preloads a
bounded FULL, lit Anvil cohort for the saved location, or the supported
first-spawn search area. Up to 81 columns and 32 MiB of encoded chunk bodies
are accepted per prepared player. Clock, metadata, terrain, and player data
come from the same exclusively leased save. The detached owner consumes a
prepared snapshot once, uses the existing `PlayerPlacement` readiness and
commit phases without any owner disk I/O, and can project the committed
prefix, clock packet, and real chunk packet. Use the same verified local
`PinnedVanillaRegistrySnapshot` with `configuration`, `time` and `prefix`.
Close an opened lease after the owner and its requests are drained.

This path rejects missing terrain, malformed files, uninitialized or custom
registries, prior data versions, unsupported moving borders, incompatible
paths, nonempty or malformed live-entity sidecars, and block entities in the
prepared cohort. It does not generate chunks, follow symlinked directories,
load custom packs, instantiate entities, tick clocks/weather, open network
listeners, perform Mojang verification, or migrate saves. Current
`level.dat` must be readable; the bootstrap does not promote the backup.
A first search with an effective radius above 16 or with ceiling terrain
is deliberately unsupported. This is a saved-world admission seam, not
a general production launch or live world owner.

`calcite.world.SavedWorldStartTest` writes its own temporary gzip level
metadata, raw/gzip sidecars, and two actual 7×7 Anvil cohorts. It proves
locking, saved pose/mode/slot, a separate first-spawn search, corrupted-file
fallback without mutation, exact terrain packet projection and refusal to
pretend persisted entities are active. With
`CALCITE_TEST_REGISTRY_SNAPSHOT` set to the verified locally generated
registry file, the test also executes a genuine ConfigSpawnBridge owner
reservation/ack sequence, checking that no entity ID exists before the ACK,
and verifies the actual dimension type and world-clock wire values.

## Packaged preflight

Close the game or server that owns the save, then run:

```sh
java -jar target/jdk-build/calcite-java.jar --check-world /path/to/world \
  --registry-snapshot /path/to/registry-wire-779.bin
```

Use the [local pinned 26.4.1 registry export](JAVA-VANILLA-REGISTRIES.md).
Preflight verifies its digest and the save's registry references, metadata,
bounds, and FULL/lit columns required by the bounded world-spawn preload.
It includes stock block-entity projections, such as the bonus chest,
without opening the detached non-ticketed admission seam to those blocks.
It still refuses nonempty entity sidecars in the checked columns.
It takes a read-only shared lock on the existing `session.lock`; a missing,
nonregular or busy lock is refused. It neither creates nor changes world
files. It checks only the spawn preload, not every region or any player save.
No player is admitted, no spawn search is executed, and no listener is
started.

The command exits with 0 for a passing preflight, 1 for a refused world or
registry, and 2 for invalid arguments. It cannot be combined with status
server options. The default server remains status/ping only, with login
closed.
