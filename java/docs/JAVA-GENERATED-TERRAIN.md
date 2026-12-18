# generated terrain handoff

`TerrainHandoff.assemble` takes a detached stock terrain column and the nine quart columns chosen by its caller. It builds an ordinary `WorldChunk` without repeating biome-source sampling. The quart lookup clamps Y after Voronoi corner selection. The handoff preserves generated block palette order, both `_WG` heightmaps, the center quart data and ordered fluid post-processing offsets, and primes the four final heightmaps from the installed blocks.

The in-memory test uses the pinned native 26.4.1 `surface`, `terrain` and `chunk` probes. It checks all 8,192 block biomes across two checkerboard columns, including a negative chunk coordinate; an Overworld column at (-2, 3) spanning Y -16 through 15; and the ordinary section bytes, section counts, six heightmaps and 72 pending fluid offsets for that column.

The result is explicitly **unlit**. No decoration, fluid updates, lighting, chunk status promotion, Anvil writes or live chunk admission are done here. The saved-world feed still requires a saved full, lit chunk.
