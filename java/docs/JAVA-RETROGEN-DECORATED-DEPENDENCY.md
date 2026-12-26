# CAL-3243: retained decorated retrogen dependency

Pinned source `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0` (#1821).
Native `worldgen/scheduler.calx:peeked_with` sets Saved.Decorated
after restoring below-zero target flags. Its DECORATE dependencies
include only the saved TERRAIN, and `nothing_to_do` returns true
for SAVED_DECORATED and SAVED_FULL. No second own decoration is due.

The Java existing saved-prefix owner previously required every other
cohort input to be FULL. For a guarded already-decorated retrogen center,
admit a matching ordinary stock Overworld unlit FEATURES or
INITIALIZE_LIGHT neighbor with valid SPAWN/FULL target as a *read-only*
decorated dependency. Read its existing terrain and retained quart
biomes directly; never offer its own feature job, late-write it,
promote it, or publish its queues/entities. Every member of this
scope is already decorated; a center that still needs its feature
pass or a dependency still at TERRAIN is refused. Custom generators,
earlier-target held dependencies, unsupported structures/entities,
and general writable partial-neighbor/automatic parking/renewal
remain outside scope.

The native fixture `tools/reference/reproduce-retrogen-decorated-dependency.sh`
compiles original `nothing_to_do`, with original scheduler constants
and explicit seed lookup: 15 seed/kind rows SHA-256
`6b129205fae604625627ac581007a1c31077203710f8bc3863948a0f4948aa6f`.
The actual native Saved.Decorated re-admission/dependency branches
are verified by source. This is not full native scheduler execution.

Extended physical `InterruptedBelowZeroRetrogenTest` creates two
output-derived parked neighbors (FEATURES and INITIALIZE_LIGHT),
with mixed authenticated stock cave noise biomes distinct from
the generator's fixed plains. The already-decorated center FULL
output is byte-identical (50,146 bytes) with zero feature jobs and
zero late writes; 3,072 retained quarts match, and both parked
physical bodies plus 222 original FULL neighbor slots remain
byte-identical after cold reopen. Active-center/dependency cases
refuse, and even a metadata-only neighboring change after detached
generation trips the actual pre-publication neighborhood CAS,
leaving the center and newer dependency intact. All earlier #1821
physical regressions also pass.
