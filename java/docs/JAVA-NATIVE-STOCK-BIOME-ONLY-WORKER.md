# native ordinary saved biome-only retrogen worker

The existing direct stock physical biome-only completion requires the
same lit, current FULL-target metadata, the biome-only retrogen
status list, no below-zero regeneration and no pending proto entity
handoff. Native `Scheduler.job` gives saved TERRAIN the actual saved
body and an empty surrounding biome array. The saved branch of
`Worker.make_terrain` selects one of two distinct positive sources:

* Where **any** in-world section has a saved noise-biome palette,
  the isolated native upscale initializes every quart to plains and
  overlays **only** actual saved noise-biome palettes. Java formerly
  sampled stored dense block biomes in noise-free sections, which is
  not that native source.
* Where there is **no** saved noise-biome palette, native
  `RegionChunk.saved` retains the complete dense saved body. A present
  section with no dense biome field has the native `ChunkData.parse`
  plains default. Java formerly resampled and upscaled already
  complete dense palettes, changing their authored sub-quart cells.

The direct Java owner now has those two source branches without
recomputing an already-owned dense biome body. No noise and a
genuinely absent section supplies no complete native dense
upscaled source; the direct completion refuses rather than
invent a later scheduler fallback. Duplicate, malformed, out-of-world
noise and other unavailable/unknown cases preserve the existing
physical safety bounds. No new terrain generation or placement
admission. Blocks, heightmaps, light and unrelated original fields
retain their existing ordinary owner.

## independent native Worker receipt

The six exact procedural named NBT inputs are preserved in the
compressed input archive. Aggregate raw input SHA-256:
`75cc15fbdfed0a69206dc9c1cd42095e39ea571c580edca7394127a45a7d21fc`.
Use `NativeStockBiomeOnlyRetrogenWorkerTest --prepare DIRECTORY`
to extract those exact inputs for a rerun.

`java/tools/native_stock_biome_only_worker.calx` uses pinned native
Calx d41d6e119a66 and the verified 26.4.1 bundle. It opens an actual
stock `Worker` and passes each physical root through native
`ChunkData.parse` and `Worker.run(Job.Terrain)` with the actual empty
surrounding biome input. There are three sparse actual noise-source
profiles, two dense/no-noise profiles (one parsed plains default)
and one absent-section/no-noise rejection without upscaled output.
The initial native transcript is 106,259 bytes, SHA-256
`42daec3d73bacd0684652f4bda44fff159436a3261156b38f82309ba853f58b6`.

The physical direct owner saves and cold-loads the result, which
uses a different palette representation from the transient native
Worker container. `java/tools/native_stock_biome_only_cold.calx`
consumes the **actual** native packed disk palette receipt and invokes
native `BiomeContainer.unpack` (the cold reader's codec). Its 52,703
raw transcript bytes have SHA-256
`f3a50859d0d75c485e324ef47aaf487632ce80e140143545154359c7c4dd64c2`.
No transient runtime-wire equality is claimed.

## physical current owner verification

`NativeStockBiomeOnlyRetrogenWorkerTest` consumes both sealed
native receipts (or freshly executed raw transcript paths). All
five positive profiles pass the real physical ordinary FULL
completion/save and cold load, including 120 sections and 491,520
actual block biome cells. The native disk palettes match exactly;
233,472 old dense cells in noise-free sections change on the actual
plains-filled quart path, 192,512 already saved dense cells remain
identical, and 4,096 cells retain the native present-section plains
default. Every actual cold Java biome wire body matches the native
cold container (52,127 wire bytes total). The full cold Java
packet is unchanged from the actual post-save packet. The absent
section's negative source refuses and leaves the original physical
row byte-identical. Java blocks and heightmaps remain identical to
their original physical inputs. No independent entire Anvil layout,
other retrogen status/source, provider, GPU or performance claim.

The prior `NativeStockBiomeUpscaleTest` passes all 14 native columns,
180 sections, 737,280 block biome cells, six cold MCA reopens and
the original all-noise physical migration (122,895 native wire bytes).
