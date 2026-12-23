# stock growing-plant topology

Native reference `3184491e`: `src/world/random_ticks.calx` CAL-380
`grow_plant_head`, `src/worldgen/shapes.calx` `growing_head` and
`growing_body`, `src/worldgen/survive.calx` `growing_plant` and the
scheduled GrowingPlantBlock destruction in `src/world/block_updates.calx`.

Stock kelp, twisting vines, weeping vines and cave vines now share the
pinned head/body/age/berry state table. Random growth writes only the
new tip with flags 3; the actual neighbor shape owner changes the old
head to a body with flags 2, preserving the old berries. Removing the
part beyond a body regenerates a head with the level's one nextInt25
draw, also preserving berries. The same-family attachment and full stock
support-face checks drive the native one-tick survival recheck. The
pinned cannot_support_kelp tag excludes magma. Kelp schedules water work
and a successful unsupported kelp removal restores source water.

The physical OnlineWorldFactory fixture exercises all four families,
flowing-water kelp growth, upward/downward and cross-section writes,
exact shape flags and head-age draws, new and retained berries, max-age
no-op, magma exclusion, actual scheduled drops, the block-drops gate,
and terrain, fluid-tick and entity Anvil reopens. Dynamic lid/piston/offset
support and missing held inputs remain conservatively unsupported.
Native block_destroy game events remain pending; no substitute bus or
packet is introduced.
