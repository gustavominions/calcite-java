# Source-less powered trapdoor same-column candidate receipt

Native `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`:
`src/world/block_updates.calx` TrapDoorBlock neighborChanged, where real
open/close swings sound then post source-less BLOCK_OPEN/CLOSE while
the old state remains, next set open+powered flags2, then schedule
water if waterlogged. Same native event frequency/radius (10/9, 16/8)
and candidate rules proved by reproduce-stock-powered-gate.sh.
No post on a power-bit-only change.

The actual Java powered trapdoor owner now prepares the same bounded
source-less held ordinary sensor candidate against the old, still
held geometry. This is restricted to a real changed open bit, not
manual/player/guest action. The existing stock vanilla-only non-replay
bound source geometry and sole ordinary saved recipient check applies:
same source column, FULL block-ticking dispatch cube, no wool in
required sections, no other sculk recipient, no adjacent resonance,
strict canonical selector, inactive and no in-flight event. No
arbitrary event/recipient method, source UUID or projectile owner.

The prepared candidate has an exact expected receiver row. Trapdoor
terrain and that one updated listener are staged in the **same** checked
column replacement and existing pending durable save/feedback owner.
An unsuccessful write neither commits the candidate nor source cell,
nor consumes a sound draw or publishes any feedback; retry reuses the
same receipt. Existing pre-publication sound and post-publication
water scheduling remain. Native sound precedes its private live
selector update; Java makes the physical source+listener receipt
atomic before delivering sound, as required by the existing durable
feedback policy. There is no separate particle/comparator/event packet
or listener tick during that sound; externally observable feedback
still precedes block publication and later receiver processing. This
is not a claim of identical independent native disk-write timing.

Validation:

* `tools/reference/reproduce-stock-powered-trapdoor-order.sh` extracts
  the actual native TrapDoorBlock branch unchanged and executes it
  against a small trace-only facts/level fixture, 16 old-open/powered/wet
  and input combinations. Native trace SHA-256
  `62d38b98678c372f4b7dbcaaaa26e274669af370bd3ec312c6835042b82265a2`;
  it distinguishes sound→post→set flags2→optional water, power-only
  state change, and no-op. The existing 902 byte-identical native
  BLOCK_OPEN/CLOSE candidate and radius rows are reused; no claim
  that this trace-only fixture is a native world's durable save.
* Two new actual held/physical Anvil fixtures, dry and waterlogged oak
  trapdoor, both deny the initial combined storage write. Their physical
  trapdoor remains closed and listener empty; no sound/update/particle,
  no level draw. Repeated real pending retry publishes exactly one
  same-column source+selector image and one sound before the outward
  block update. The sensor selects only on the next turn. Dry open
  eventually reaches frequency10/power12 and later actual redstone
  close reaches frequency9/power12; five level draws, three exact
  source-format particles and two atomic source receipts. Wet open
  reaches frequency10/power12 with two exact particles, two level
  draws and the water schedule's physical remaining three ticks plus
  sensor active30. No fluid turn or receiver arrival is emitted during
  source publication.
* Combined StockSavedVibrationOwnerTest now passes 16 held/physical
  fixtures and 25 source-format particle bodies. Existing
  StockPoweredTrapdoorTest passes 22 types, 44 state transitions, 37
  native-format broadcast sound bodies/draws before publication, refusal
  and retry, 11 deduplicated wet ticks across physical reopen.

Not a general dispatcher, actor/source attribution, powered door or
manual trapdoor event, cross-column/other receiver, calibration, wool
ray testing, custom pack or full server parity. No performance claim.
