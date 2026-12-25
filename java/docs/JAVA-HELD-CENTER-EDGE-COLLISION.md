# Resident collision beyond a held center

Calx 0a957126, native `world/collision.calx` and
`test/cal_2849.calx` (the collision basis extended by CAL-3225,
#1816): the block-collision iterator meets no shape where its
chunk is not loaded FULL. The native test compares the ordinary
block-by-block and swept readings over chunk corners and
unavailable or remembered-none columns.

The Java stock mover formerly invented a solid cube for every
missing neighboring cell, even when an ordinary resident's center
was not moving out of its held column. A pig of width 0.9F
moving from x=15.2 by +0.7 within the same held column was clipped
to x=15.550000011920929 by an absent neighbor, instead of the
ordinary unobstructed result x=15.899999999999999.

For actual ordinary item and mob movement whose requested center
remains in the same held column, the collision walk now reads
missing neighboring cells as no collider. Actual loaded solid
shapes and dynamic-shape collection retain their existing path.
The corresponding grounded item support and ordinary landing
support lookup use the same absence rule. The preexisting
conservative fence remains when the requested center leaves its
column, and for the generic move/XP-orb/player or other existing
shape-query routes. No new chunk ticket or loading is introduced.

The directed held-root regression uses actual saved stock columns:
absent vs FULL neighboring stone wall, the pig-sized and loose-item
bodies, mirrored west/north edges, the prior outbound and generic
fences, item support and physical entity Anvil save/reopen. It
reproduces the false clip on the previous source and verifies the
actual owner after the correction, with unchanged terrain load
count. It is source-derived geometry coverage, not a new Calx
native executable receipt.

Scope excludes native quick slime travel, recent-read-cache
four-slot ordering and remembered-none semantics, real movement
whose center must enter an unheld column, and XP-orb/player
collision paths. This is a correctness source slice, not a
performance optimization.
