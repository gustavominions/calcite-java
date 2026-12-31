# Native dry attachment and surface post-generation marks

`src/world/post_process.calx:post_process` executes the original fluid and
shape branches in order. A stock dry block with no liquid or scheduled
callback uses `worldgen.shapes.update_from_neighbours` in WEST, EAST, NORTH,
SOUTH, DOWN, UP order, writing only its changed final state with flags 276.
The existing ordinary Java saved post-processing owner refused the remaining
dry attachment and surface families even where all reads belonged to the
actual center and no fluid, block entity, random draw or scheduled work was due.

The newly ported deterministic shapes are:

- snowy surfaces, shelf mushrooms, dry stock crystal clusters
  and dead wall coral fans
- cocoa, spore blossoms, dry big dripleaves and bamboo saplings
- pale moss carpet base/topper side recomputation
- dry lanterns, dead floor coral fans/plants and dry sea pickles.

The native stock shape-kind catalog contains 40 actual block types in ten
shared kinds; additional per-state flags cover the exact native snow and
support tags, downward center support, and top collision-face occupancy for
all 37,840 stock states. The production owner shares the existing FULL and
attachment face facts and refuses dynamic geometry. A base/topper re-evaluates
the native moss side transitions in the original six-update order. The
native bamboo and dripleaf conversions happen at the final upward update.
Unknown, wet, cross-column, dynamic, entity-backed and scheduled paths keep
the original refusal. No new live feature/structure placement, tick, light,
BE, readiness or persistence authority is introduced. Data is immutable
and bounded (38,176 source bytes, one flag byte per state and one shape-owner
byte per block type).

## Exact source and physical evidence

`java/tools/reference/reproduce_stock_post_dry_attachments.py` verifies the
pinned original `post_process`, `liquid_of`, shape, survival and fact source
files, extracts the two unchanged function bodies, links the actual native
shape/survival modules, and emits a single fixture with the official stock
registry. Its minimal held dry owner traps unexpected fluid/liquid, random,
scheduled, block entity, dynamic and unsupported callbacks; its only writer
requires flag 276, the existing update limit and the center position.
This uses the actual native source on a restricted local adapter, not a
native whole Level/server binary (the pinned compiler's unrelated SQLite
interface cannot compile that Level). No plugin or compiler was modified.

Pinned compiler: d41d6e119a66983359184bdde464281da7c4debb; server jar 26.4.1.
The native source fixture emitted all 40 owners, 327 marks, 196 changed
blocks and 1,769,472 full before/after voxel IDs. Its opaque center perimeter
keeps the actual Java lighting engine's luminous-block changes inside the
center. Raw transcript: 7,119,992 bytes, SHA-256
`d4bacf95e5ebef378d8da52642ddb03e9b62a8a7156c049b8aa2de38874f4b4c`.
The exact native support prefix (38,176 bytes) SHA-256
`a70cec072ef3c40276b281d4f05ae87cc6b997ac0d85f81d73ff8642761f5939`.

`SavedPostDryAttachmentsTest` checks the packaged original source transcript
and complete ordered projected edits, then writes real Anvil SPAWN and FULL
sources in four physical region files. The existing stock ticket owner
retains the marks in held FULL, executes them only when the center starts
block ticking, and clears them after the normal light writes. Every cold
block matches the native source, persisted center bytes are exact on reopen,
all eight neighbor saves are unchanged both after readiness and cold (16 raw
comparisons), the scheduled queues remain unchanged, and no visible block
update is emitted. Dynamic support, wet marks, a scheduled observer and a
missing cross-column read all remain refused. This is a bounded dry shape
source port, not a claim of whole native Level, live dynamic/fluid
post-processing or performance parity.
