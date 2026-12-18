# Stock flat Void chunk saves

`VoidChunkGeneration.saveNew` generates one chunk of the pinned 26.4.1 flat
Void preset, with its single air layer, no structures or lakes, and the
registered Void platform. It writes the result as an unlit
`minecraft:features` Anvil protochunk. Pass the existing verified feature and
surface exports and an exclusively owned writable `AnvilRegionFile` for that
world. Existing slots aren't overwritten.

The original scheduler orders decoration of overlapping regions by color
rank. The Void platform writes only the decoration's center chunk, so
neighboring jobs cannot change its output. The authenticated saved-chunk
path still rejects these protochunks.

`finishParked` reads all nine freshly parked Void chunks around a requested
center. It checks their exact bytes before accepting them, initializes the
nine columns, and runs block light and skylight for the center through the
existing engine. The center goes to a separate empty Anvil slot as a full,
lit chunk and can be opened by `SavedChunkFeed`. The input region files are
read-only. This is not a generic relighter, a procedural scheduler, or a
server hook: it only finishes these fresh Void protochunks.

`VoidChunkGenerationTest` reopens 11 saved chunks across four Anvil regions
for each of two seeds (22 chunks total). Their uncompressed NBT matches the original
`Generator.decorated` → `parked_data` → `write_bytes` output, including every part of the platform and an empty chunk beyond it.
The test also checks that request order doesn't affect the resulting platform,
that existing slots aren't changed, and that a features-stage chunk is not
streamed as a full chunk. Run with `CALCITE_TEST_FEATURE_FACTS` and
`CALCITE_TEST_SURFACE_ASSETS` set to the same local assets as in the
[placed-feature tests](JAVA-PLACED-FEATURES.md).

To regenerate the reference hashes, place `java/tools/native/void_chunk.calx`
at `src/void_chunk.calx` in the pinned original checkout
(`2246d8100a78d9ab7784a3907e5d95fb0e051c80`), build that target in release
mode with the pinned Calx compiler, and run the result where
`oracle/jars/server-26.4.1.jar` points to the verified local bundle. The
native helper writes only hashes to stdout.

`VoidChunkFinalizationTest` writes and reopens a staged 3×3, finishes the
center, reopens its Anvil save and encodes and decodes its chunk-with-light
packet. The uncompressed NBT matches the original across 10 cases on two
seeds: the origin, a platform edge and corner, an empty chunk lit beside the
platform, and a distant empty chunk. Missing or edited inputs and occupied
output slots are rejected.

For these hashes, copy `java/tools/native/void_lit.calx` to
`src/void_lit.calx` instead. The original generator deserializes its parked
chunks, finishes the center, initializes the saved 3×3 through the native
`LightService`, and saves the center with `saved_bytes`. The hashes are of
the uncompressed NBT payload.
