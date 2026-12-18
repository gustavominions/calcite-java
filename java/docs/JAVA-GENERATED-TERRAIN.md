# generated terrain handoff

`TerrainHandoff.assemble` takes a detached stock terrain column and the nine quart columns chosen by its caller. It builds an ordinary `WorldChunk` without repeating biome-source sampling. The quart lookup clamps Y after Voronoi corner selection. The handoff preserves generated block palette order, both `_WG` heightmaps, the center quart data and ordered fluid post-processing offsets, and primes the four final heightmaps from the installed blocks.

The in-memory test uses the pinned native 26.4.1 `surface`, `terrain` and `chunk` probes. It checks all 8,192 block biomes across two checkerboard columns, including a negative chunk coordinate; an Overworld column at (-2, 3) spanning Y -16 through 15; and the ordinary section bytes, section counts, six heightmaps and 72 pending fluid offsets for that column.

The result is explicitly **unlit**. No decoration, fluid updates, lighting, chunk status promotion, Anvil writes or live chunk admission are done here. The saved-world feed still requires a saved full, lit chunk.

The next barrier, `WorldLighting.initializeFreshNeighborhood`, accepts a complete fresh 3×3 **after** features. It derives sky sources from the final blocks, tells the light engine the occupied sections in X/Z order, and drains once. Every fresh column remains disabled. The existing parked Void path uses that barrier before its separate center propagation; a general terrain column is not automatically sent through either phase.

The in-memory light test checks the pinned native `light` packet bytes, point values and flags before and after separate center propagation, with and without a sky. It also checks the propagation work count in the latter phase. No save or listener is involved.
