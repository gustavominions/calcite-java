# stock flat first-decoration layer phase

Native `Scheduler.job` passes its `decorated` flag into both `Job.Starts`
and `TerrainJob.adjusted`, and sets it when dispatching its first
`Job.Decorate`, not on completion. `Worker.flat_as` selects the original
flat layer column for starts sent before that cut, and the adjusted
column after it. Native `flat_terrain` likewise uses the actual layers
chosen when each terrain job was sent. The original column can contain
non-motion-blocking layers, which are removed by
`adjustGenerationSettings` for subsequent jobs and filled in the
existing final decoration step.

Java previously selected the adjusted column for every flat start and
terrain job. Furthermore, its explicit `FlatWorldSettings.column/terrain`
original-layer call removed non-motion layers inside `FlatTerrain`
itself, so even selecting original did not yet preserve their blocks
or world-surface height. The original pure column/terrain source now
retains each non-air layer and uses the ordinary heightmap predicates
independently; the existing adjusted/public constructors remain as
before.

The live layer phase is scoped to the actual proved ordinary stock
Overworld (standard -64/384 bounds), fixed plains, explicit selected
villages only, no extra features/lakes, simple solid base beginning
with bedrock and ending with grass plus one stock default snow layer.
`StockWorldGeneration` owns one phase for this scheduler lifetime. A
fresh `FreshFlatDecoration` captures the starts column phase at its
creation. Its existing terrain advances choose the phase at execution,
and the first existing decoration advance marks adjustment before
executing the decoration. An already-dispatched starts owner retains
its original column. The flag is not persisted or inferred from a
saved chunk; a new stock generator lifetime begins unadjusted. Existing
nonempty retained-neighbor inputs, the direct detached flat APIs,
other flat settings, other dimensions and all existing source/ticket/
placement/feature/save gates remain on the previous path. This does
not claim a general flat scheduler or a retained-start rewrite.

## actual native source and physical receipts

`java/tools/native_flat_layer_lifecycle.calx` executes the original
native `Worker.starts_one` on four actual village placement candidates
in the same verified 26.4.1 world configuration, seed 42, with the
original and adjusted layers. Both cuts are independent theoretical
fresh starts; nothing already persisted is replaced. It also runs the
actual native `Scheduler` and original Worker prerequisites up to the
first decoration dispatch, queues a distant starts request while that
decoration remains outstanding, and observes 36 initial false starts
flags and the later true flag. Finally it executes actual native
`Job.Terrain` in both configurations. The native `RegionChunk.of`
representation retains nine versus eight nonempty top sections and
trims the remaining top air. The receipt contains 605,678 bytes,
SHA-256
`2e7d36c2445f557b5958445e0b9723f79a997be399e8467df4b95c430b63cc27`.

The former Java owner exactly matches all four later native starts
but none of the four initial native starts; the original and adjusted
WG surface was incorrectly identical. The pre-change stock owner
actually completed the existing ordinary village/snow cohort at
(9,11) and saved and cold-reopened a 58,032-byte current FULL.
No new admission is necessary to correct this source.

`NativeFlatLayerLifecycleTest` verifies eight complete native start NBT
rows with 600 native piece compounds, 196,608 full-column terrain
states (69,632 stored in the native compact buffers, remaining native
air) and 1,024 WG heights. It uses the actual `StockWorldGeneration`
construction, ordinary fresh phase dispatch, an already-dispatched
start still bound to its initial column, and two independent actual
stock cohort completions; their 58,063 and 60,899 byte FULL documents
are each physically written and cold-reopened with identical Java
bytes and the correct complete native start NBT. This proves native
start and pre-decoration terrain equivalence, not equality of the
entire final native FULL's binary body. A new owner lifetime, retained
neighbor refusal of the new phase and unsupported extra-feature
selection controls preserve their previous behavior. No retained
physical start is regenerated or overwritten by this test.

Run `NativeFlatLayerLifecycleTest` with `CALCITE_TEST_PLAY_ASSETS`
pointing to the existing verified pinned stock assets; reproduce the
fixture using the pinned d41d6e11 native compiler with the stock jar
in `oracle/jars/server-26.4.1.jar`.
