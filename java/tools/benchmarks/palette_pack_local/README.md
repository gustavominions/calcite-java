# native local palette pack

Compile with the corresponding classes and PalettePackLocalTest fixture.
Use the same JDK 21, heap, fixed CPU affinity and alternating processes.
Prebuilt palettes cover 4/17/128/256 local slots, a global control and
64-entry noise biomes. First-cell order and saved words form the witness;
thread allocation includes returned array/digest work, not retained memory.
