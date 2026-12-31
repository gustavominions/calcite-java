# configured stock initial origin

Native `Worker.origin` chooses the chunk around which first-world
spawn is searched, using the actual generator's named noise-settings
spawn targets (CAL-499). Flat/debug generators and settings without
targets return the zero chunk.

The Java climate radial search already existed, but both ordinary
first-world callers supplied the normal Overworld settings even when
the saved generator was large_biomes. For example, seed 42 in normal
selects chunk (-2,0), whereas the real large_biomes generator selects
(1,-3). Seed -43 selects (-5,-1) in normal and (-23,-20) with large
biomes. The mistake could pick a different real safe terrain column
and thus write a different initial spawn.

`StockWorldGeneration.initialOrigin` delegates to the same existing
stock climate search with the selected generator's verified noise
settings and seed (or zero for the existing flat/debug kinds).
`StockWorldInitializer`'s existing private creation and
`SavedWorldStart.initializeStockSpawn`'s existing exclusive first
startup now use this single pure owner. No initialization, creation or
generator-admission gate changes; the radial math, spawn search,
bonus chest, settings and physical terrain/save owners are unchanged.
The already-initialized and existing special debug paths remain as
before.

## native and physical evidence

`java/tools/native_configured_initial_origin.calx` builds real native
`Worker`s with the pinned original 26.4.1 settings/source and registry
data and calls their actual `origin`. It does not render or generate
terrain. There are 34 exact rows for seven ordinary presets plus
Nether/End, including six signed seeds (zero and i64.MIN) on the
ordinary noise presets. Five large_biomes rows differ from normal.
The native TSV is 779 bytes, SHA-256
`43048820b0c00d2b8c20367aeff2e6afc8627e9c5c4aefd7f93858b225008f90`.
Compile with pinned compiler d41d6e11 and run with
`oracle/jars/server-26.4.1.jar` present. Compare the output with
`java/src/test/resources/calcite/world/native-configured-initial-origin.tsv`.

`ConfiguredInitialOriginTest` opens every listed actual configured
Java generator against the same stock assets and compares its exact
origin. Two first-stock-startup cases use the genuine
`createFromProperties` metadata-only owner, then hold two different
current physical FULL columns, one at the native large_biomes origin,
the other at the old erroneous normal origin. Both provide a safe dry
floor, with different heights. The existing general pre-initialization
generation guard still refuses. The actual exclusive
`initializeStockSpawn` selects (16,71,-48) for seed 42 and
(-368,71,-320) for seed -43, writes the initialized level metadata,
and is a no-op when called again. No additional terrain or generated
sidecar file appears; both raw MCA images and the configured settings
are unchanged. Cold metadata has the same chosen spawn. This checks
the native origin computation and Java's actual startup consumer
independently, not an independent complete native world generation.

The regression owner uses `CALCITE_TEST_PLAY_ASSETS`. This is a
correctness/source-port change, not a throughput, new placement
authority or official-client compatibility claim.
