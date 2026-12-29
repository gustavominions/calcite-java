# stock legacy blend columns

The existing stock decoration and detached carver retrogen owners now pass
the actual dimension bounds into the legacy blender. Native old_chunk_of
interprets WORLD_SURFACE_WG words in those bounds, not in the smaller old
generation area. A valid saved proto map supplies the scan's start; invalid
length and the pre-terrain missing case prime from the actual blocks. FULL
imposter protos ignore their saved WG maps. Air outside the dimension and
clamped noise-biome columns match the old-area sampling contract.

The native northwest cell (0,0) is inside_index(0,0)=3, distinct from
index 0 (3,0). The old Java selector wrote it at index 0 and then overwrote
it when the north edge was added. Every edge now occupies its own native
index. Pure water/lava have empty ordinary collision and are not native
BlendingData ground, even though the player-spawn collision table deliberately
marks them as solid.

`LegacyBlendColumnTest` builds five cold physical MCA inputs. Its 80 rows
check all edge offsets and 400 exact f32 density results with native
`calculate`, `saved_column_heights`, `density_column` and
`height_to_offset` from Calx 0a957126. The old generation area includes
a case extending below the dimension; the actual biome read clamps to its
world-bottom quart. The native harness is an extracted scalar reference
over the same controlled old columns, not a second complete server.
Reproduce it with `java/tools/reference/reproduce-stock-legacy-blend.sh`.
When pinned surface/carver assets are supplied, the test also runs the
existing CarverTerrain.retrogen caller, checks 81,920 unchanged above-zero
block states and verifies new non-air terrain below zero. No runtime ticket,
saved-border admission, or entity scope is expanded.
