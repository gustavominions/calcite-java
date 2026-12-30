# Existing stock dry UpgradeData owner

Native `server/level.calx:post_process_chunk` clears generation marks,
promotes waiting block entities, then takes the chunk's upgrade data and
runs `world/upgrade_data.calx:upgrade_chunk` (CAL-74). Previously Java
preserved this field but never took the active upgrade pass at block
readiness. This is distinct from `PostProcessing`: `Indices` use x/z/y
rather than x/y/z packed offsets; the six fixer directions start down,
up, then north, south, west, east. The eight sides are traversed in
Direction8 order with x first, then y then z, excluding corners from the
four straight side scans. Earlier edits in this same pass are visible
in its later reads, including duplicate entries.

The existing physical stock `FULL` holder only invokes the dry pass
after the preceding mark/waiting-body work. The storage adapter admits
only the exact currently held, canonical 3×3 stock FULL read cut, using
its existing ordinary region read lane and lease, with byte-for-byte
physical rereads of every member across region seams. It cannot read a
missing column, request generation, use a historic/unproved source,
reuse rescue/provider/custom registries, or accept a pending source
promotion. Replay is unchanged. The pass's targets are confined to its
center; no new neighbor write authority is issued. The entire ordered
plan is computed before the first mutation.

The admitted fixers are the native dry static/inert states, native
blacklist without a block-entity body, the complete dry static
fence/pane/wall join family, stairs, dry gates, snowy dirt-family states,
huge mushroom face joins, and stems with known stock farmland support
and horizontal fruit. Native drop/air-producing, fluid scheduling,
unknown/dynamic collision, chest inventory swaps, neighbor tick rows,
block-entity work and other shape classes remain outside this pass.
Unrecognized data stays in the original source. Existing behavior of
other unresolved historical cuts is unchanged. No native custom pack,
player action, arbitrary provider, guest or live loot authority grows.

Changes use the already-held light owner. The `UpgradeData` removal is
in the same center physical write as the changed block body, rather
than an intermediate changed but still pending center. The existing
flags 18 client update sink is used only after the held center save and
light flush have succeeded. No block drops or neighbor callbacks are
invented by this dry route. An empty proved pass consumes only the
existing source field.

## Native and physical evidence

`java/tools/native_saved_dry_upgrade.calx` directly calls the actual
unmodified native `world.upgrade_data.upgrade_chunk` on a native Level
with the official 26.4.1 registry/collision facts and native full held
columns. It exercises 12 interior entries (including a duplicate and
non-coordinate list order) and all eight side bits, including corner
and straight cuts, the blacklist, unmarked neighbors, mature stems,
snowy dirt and dry gate/stair/mushroom/fence/pane/wall shapes. The
compiler is Calx `ff3db0faa923` (the newer pinned compiler with the
required native SQLite Backup API); this is separately labeled from
older `d41d6e11` detached native probes. No native server connections
or native storage admission are claimed by this direct source test.

The direct native output is 7,077,952 bytes (SHA-256
`0ec292e6a4568c3676c90e2e52d69b5954c5c2c1af3121d12e7a501c4013c7b4`),
including 1,769,472 complete before/after state words across the native
nine-column cut and its ordered index lists. Compiler executable
SHA-256 `310ba01f18f4dd9092e26ff827bc372b4a5d10682a46e3081c5b5549658df47c`.
`calcite.runtime.SavedDryUpgradeTest <native-binary>` verifies the full
native output: 34 actual changed voxels, every neighbor native voxel
unchanged, and all exact ordered Java transitions. Its private fixture
initializes source light via the existing detached 5×5 ordinary light
owner before writing the actual nine physical FULL columns, straddling
four region files; no extra physical columns or runtime generation.
The actual holder retains the original marker until block readiness,
then emits all 34 accepted block updates only after its physical center
receipt. Complete cold center states and exact persisted bytes agree.
A physical neighbor changed after the holder cut refuses the pass
before any center mutation/notification, retaining its exact marker.
Across both physical runs and their independent reopen, all 32 raw
neighbor comparisons are byte-identical. Unsupported neighbor ticks,
waterlogged and chest fixer controls refuse preparation. This is the
whole ordered dry cut, not full live UpgradeData drops/chests/ticks,
not official-client or server-wide parity.
The subsequent specific same-center player-free chest proof is in
`JAVA-STOCK-SAVED-CHEST-UPGRADE.md`; cross-column and unsupported inventory
work remains fenced.
