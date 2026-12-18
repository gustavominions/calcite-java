# Crop ticks on a saved chunk

`SavedLightingWorld.tickCrop` accepts one already-selected block in the
editable center chunk and the owner's existing legacy level random stream.
It ports the stock wheat, carrot, potato, beetroot, and torchflower crop
ticks. The tick reads raw light at the crop, the farmland and moisture
under the surrounding 3×3, and nearby planting of the same crop. Beetroot
and torchflower use their preliminary one-in-three skip, and the final
torchflower stage replaces the crop with the flower. Successful growth
uses the existing block-update and explicit Anvil save paths.

The test opens real saved columns, gives the owner one selected position,
and compares the resulting state and raw RNG state with 19 vectors from the
pinned original. It encodes the changed block, saves the edit, and reopens
the same chunk. The cases cover low light, block light, dry and hydrated
farmland, crowding, mature crops, skipped draws and the torchflower conversion.

There is no automatic random-position selection, tick scheduling, crop
survival or other crop interaction here. No listener calls this method.

To regenerate the vectors, copy `java/tools/native/crop_tick.calx` to
`src/crop_tick.calx` in the pinned original checkout
(`2246d8100a78d9ab7784a3907e5d95fb0e051c80`). Build that target in release
mode with the pinned Calx compiler and run it where
`oracle/jars/server-26.4.1.jar` points to the verified local bundle. It calls
the original level's `random_tick_active` and prints the resulting state and
RNG state for each selected block.
