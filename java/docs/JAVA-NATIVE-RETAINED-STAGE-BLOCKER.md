# Original native retained-stage receipt

The follow-up [detached Java worker and native section-change proof](JAVA-NATIVE-RETAINED-WORKER.md) closes the read, private imposter, ordered section edits and FINISH below. This page records the earlier source cut. Online level mutation remains unbound.

Pinned native source 0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0,
Calx ff3db0faa92327a95489169732761d34c24ce9a7, official 26.4.1
stock assets. Production Java checkpoint 9354b86. Actual native
witness binary SHA-256
`8f6b5afdc2e209373a31f7afdf7b8175f83e31f38bd87eecce2ab8a53f773763`.

Seed 0 canonical normal Overworld, structures false, requested
center (6,1), one already existing same-source native FULL at
(3,1), outside the final 3x3 but within the original terrain
dependency closure. The supplied actual input is the existing
`native-unstructured-lit.nbt.gz` receipt (62,144B, raw SHA
`fd7ae083a488a4b317bcb82c1370453d0ecfc84f729875fd48fbcba168d3fd94`).
Native `Scheduler.peeked` classifies this immutable input
Saved.Full; only its corresponding READ request is fulfilled
with the already parsed supplied ChunkData and chunk_biomes.
No other native file read or chunk request is made. Native
`read_whole` preserves the supplied 1,536 quart IDs, hash
`690be8dcd88916184866bde3951d3407145004a785bf05bffd6056fe031b6ce1`.
The actual TERRAIN worker uses it as an imposter. The saved
FULL's DECORATE is completed without another job.

Actual native trace: one READ, 72 STARTS (1,152 empty rows),
25 BIOMES, 225 TERRAIN (one retained imposter), 93 DECORATE,
one FINISH. Native center has no block entities, entities or
structures. The actual retained 3x3 LightService and actual
chunk packet encoder produce:

- unlit FULL 35,895 bytes SHA-256
  `e7e626b616f00c5087a08480012945e5cfb73811d25de487e64625c166756c17`.
- lit FULL 50,357 bytes SHA-256
  `6a8022ae81ea9e561299375672b09a3fe2af3dfabf0cb712e0ae25c9812715d9`.
- lit packet 44,324 bytes SHA-256
  `e78fbfe945c44fd87aeb4a7a53b61838b5742927fd77f1c01a87a3489d08611d`.

## Concrete missing boundary

The existing Java active ordinary retained FULL qualification
`LegacyProtoCompletion.ordinaryStructuredFullDependency` calls
`structuredTerminalLightingDependency` then `litBody` with
`allowPacked=false`; it requires empty block-entity rows.
This actual retained same-source native FULL contains two real
dungeon block entities, a chest and a spawner. Existing
`FeatureRegion.Chunk.restoreStructuredFullImposter` restores
terrain, saved biome palettes, heights and read-only status,
but does not materialize the native imposter block entity map.
The separate retained light-only projection explicitly does not
grant active terrain/feature BE materialization or imposter write
authority. A scheduler accepting this input by silently dropping
the retained BE rows would not be a proven source-equivalent
active path.

The one reused native executable is fixed to this retained
coordinate (3,1) and requested center (6,1). The two checked
existing native roots at retained coordinate (3,1) are the native
unlit and lit receipts, both with two block entities; the other
existing native empty-BE roots have different coordinates.
There is no matching admitted empty-BE existing FULL fixture for
this executable. No synthetic removal of rows, no second native
build and no opaque/BE authority expansion is made.

This is only the actual native scheduler evidence and the
unresolved existing Java admission dependency, not a Java
retained schedule implementation or FULL/packet/cold parity claim.
Existing generic/refusal behavior is unchanged.

The source witness is `java/tools/native_stock_retained_stage.calx`.
Build in the pinned native tree at `src/native_stock_retained_stage.calx`
with its verified compiler/toolchain. Run with official jar,
uncompressed existing native retained FULL, output unlit FULL,
lit FULL and packet. The actual native trace and original
compressed output evidence are in the dedicated evidence
directory. No new native build is needed to inspect them.
