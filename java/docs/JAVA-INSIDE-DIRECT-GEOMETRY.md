# Native direct inside geometry (CAL-3242)

`InsideTraversal` ports the two public, pure `world.inside` geometry
operations from Calx 0a957126: `intersected` and `swept_boxes`.
The ordinary resident owner previously had an axis-ordered inside walk;
this helper supplies the missing direct (including genuinely diagonal)
segment geometry used by native `Movement.asked = none`.

The leading corner uses the least absolute movement axis, with native
tie/sign order. Its DDA retains strict Z/Y/X crossing ties, the
native float-rounded inward nudge, double outward nudge, strict face
clip and start/end interpolation order. Any stationary segment uses
X-fastest (Z/Y/X) order. A moving segment uses signed Y-outermost,
requested horizontal axis order, preserving each iterator's distinct
step, group, and terminal cursor even where all its positions were
already visited. The packed coordinate key matches `BlockPos.asLong`.
`sweptBoxes` returns the native overlapping closed boxes and their
union agrees with the visited geometry.

The bounded offline API refuses nonfinite values, oversized boxes and
segments. It does not ask for blocks, settle chunk demand, change a
world, call plugins, apply contact effects, or alter the server's
resident/projectile paths. This is the geometry prerequisite, **not**
a claim that all CAL-3242 level-wide chunk-cache reads or movement
effects are ported.

## Independent native CPU witness

`java/tools/native_inside_traversal.calx` calls the actual native
`intersected` and `swept_boxes`, using the CAL-3242
`inside_in_order` randomized seed-3242 movement sequence and 32
additional signed seam, exact tie, threshold, long-segment and
world-edge cases. No World or CollisionBlocks is constructed. At the
Calx compiler pin ff3db0faa923, the oracle emits:

- 20,032 geometric trajectories
- 395,079 exact block/step/group rows
- 70,089 exact iterator end cursors and 70,089 swept boxes
- 10,665,168 binary bytes, SHA-256
  `1378838540cf5ca6619ef48751cab7e4b427ee551b67bad31965f017eb97353d`

`InsideTraversalTest` regenerates the same transcript independently,
checks the box union on every trajectory, and checks the pinned native
digest by default. Supplying the native binary transcript as its one
optional argument also compares every byte. No native output is used
to calculate Java geometry.
