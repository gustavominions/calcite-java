# Shared skylight publication witness

This checks a difference in *when neighboring sources are propagated*, not
a speed difference. The regression is synthetic and has no game-asset export,
world fixture, network connection or startup requirement. It does not change
which lighting path the server uses.

## Reproduction

Run the standalone test class calcite.world.SharedSkyPublicationTest with the
production classes/resources on the classpath. The three seeds (0, 42,
-8675309) make a floor, an opaque roof and nearby small pillars at three chunk
positions. All nine columns are initialized in both arms. Under the roof
near the west edge, propagating the center alone leaves light level 0;
propagating the same nine bodies together gives level 14. Each arm checks
both drain counts, the exact light packet and the sampled voxel against
the Calcite native light/v1 release adapter at source
faf2c24c2dcfba01d0c4c6195a942c7e0902e8f1. It also round-trips the
explicit saved light payload and verifies the sample after normal FULL
admission. In this fixture the loader can initialize additional implicit
layers, so that last assertion does not equate missing and explicitly saved
layers.

To regenerate the six requests and independently check the native reference,
from java/ with MAIN_CLASSES, TEST_CLASSES and the local native receipt set:

    java -ea -cp "$MAIN_CLASSES:$TEST_CLASSES" calcite.world.SharedSkyPublicationTest \
       --export-light-fixtures /path/to/new-fixtures
    python3 tools/benchmarks/stock_production/check_shared_sky.py \
       --fixtures /path/to/new-fixtures --upstream /path/to/pinned/calcite \
       --native /path/to/pinned/calcite-native --receipt /path/to/calcite-native.json

The native adapter is the framed rig program, not a replacement for the native
server in a production benchmark. These are functional checks, not timings.

## Origin of the observed End discrepancy

The production save witness used seed 42 and an isolated forced ticket at
(64,-64). The captured Java b33edc7 and Calcite nightly b612bf9 runs had
25 matching FULL coordinates, but differed at 9 saved light packets.
Only (65,-66) differs in final block states: 44 chorus-related voxels.

- Feed the same captured 25 columns of block IDs to Java and the pinned native
  light/v1 adapter. Both match the full transcript in each of three runs: Java
  blocks with a common forward batch, native blocks with that same batch, and
  Java blocks with reverse propagation and individual drains. On that common
  forward schedule, replacing the Java blocks with the native blocks changes the
  packet only at (65,-66). Changing the schedule between the two tested forms
  does not change their final packets on the same inputs. The adapter does not
  accept arbitrary serialized saved light arrays; it cannot replay the native
  server's persistence and scheduling.
- The nine interior coordinates have complete 3×3 saved block neighborhoods.
  Light the center only, as Java's current fresh publication does, and all nine
  match the Java save. Light all nine with the same initialization and inputs,
  and all nine match the native nightly save. This intervention reproduces all
  four interior differences using **either** source's captured blocks. It does
  not prove the two production implementations activate identical internal
  states; their observable snapshots can be produced by the two scopes.
- Re-admitting the explicit saved light from both sides into the Java owner
  preserves that difference in the captured 25-column case. This is already a
  difference in persisted skylight, not merely in encoding a chunk packet after
  reload.
- Five differing border coordinates remain unaccounted for by the interior
  control. The captured 5×5 does not include their complete pre-publication
  halos. The production nightly also persisted 704 extra protochunks; the pinned
  light-only adapter is not evidence that the production footprints match.

## Proposed next gate, before changing production

Keep one deterministic publication path, irrespective of CPU count or per-call
timing. The smallest intended boundary move is to let workers hand off
decorated terrain and dependency identities, not finalize lighting separately
for each center. Existing saved FULL/retrogen paths are outside the initial
change. On the dimension owner, check current leases and 3×3 readiness, admit
the batch and saved neighbor layers, tell section statuses in a fixed order,
propagate the due columns, then drain once. Construct saves and packets from that
published snapshot, preserving tick/entity/POI data. Do not set isLightOn or
mark a chunk ready until the corresponding writes succeed; do not publish a
worker whose ticket was withdrawn. Do not unconditionally recompute nine
neighbors in every worker, or expose private halo bodies as independent FULL
chunks.

For the acceptance run, capture the 25 centers and at least their 7×7 halo at
the pre-light boundary; also record any additional active dependency that the
production owner actually uses. Compare chunk/section membership, block IDs,
sky-source thresholds and already queued layers before propagation, and record
the admitted and propagated order. Compare post-drain explicit light layers,
light packets, saved NBT and clean-reopen values for all 25 centers, including
borders. Keep save or cancellation failures and stale-worker admission in the
regression set. Record the separate protochunk and sidecar footprint for both
servers; equal target bytes do not justify a throughput comparison when
different additional chunks are generated or written. Require a verified
production build of the native pin for that check. No production change or
speed claim is made here.
