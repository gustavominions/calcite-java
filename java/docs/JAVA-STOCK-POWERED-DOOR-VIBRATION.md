# Source-less powered intact door pair vibration

Native `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`,
`src/world/block_updates.calx` DoorBlock neighborChanged: power in
either half, but not feedback from its own block; a real swing sounds
and posts source-less BLOCK_OPEN/CLOSE at the **triggering half's**
center, then sets flags2. The existing Java intact-pair owner verifies
both matching halves, support and power OR before acting.

The real powered door swing now prepares the existing bounded
source-less ordinary receiver against its old triggered half, never
a manual/player/guest door path. The same vanilla-only non-replay
owner and conservative source geometry apply: sole canonical inactive
ordinary sensor in the same held column, all source-dispatch chunks
FULL/block-ticking/no wool, no other saved sculk listener or adjacent
resonator, exact native radius/frequency and selector. No arbitrary
recipient or source UUID/owner attribution.

The source-less candidate is checked against the previous receiver
row and folded into the existing **same-column intact pair**
replacement. Both halves and the new selector share one durable
receipt; the existing pending owner retries the checked image rather
than reselecting or sounding twice. Failure publishes neither half,
candidate, particles nor RNG/sound. Native sound precedes its private
live selector update; as for the powered trapdoor receipt, Java
commits both halves and private candidate atomically, then emits
sound before both outward flag2 publications and before future
receiver processing. No comparator/particle/receiver tick runs within
the source sound callback. This does not claim identical separate
native physical-write timing.

Validation:

* `tools/reference/reproduce-stock-powered-door-order.sh` extracts the
  actual native DoorBlock branch unchanged into a trace-only
  facts/level fixture. 64 old-open/powered/half, own/other signal, and
  source-kind combinations; native SHA-256
  `e2b255e4ab5edb67daf905f605462b55d7b4b38dff405599ffaaf30b9e60f5eb`.
  Shows source-kind refusal, own/other power OR, sound→post→flags2,
  silent power-only transition and no-op. Existing native
  BLOCK_OPEN/CLOSE 902 rows and native saved received-power/selector
  vectors remain the direct scalar references.
* Two actual ticketed, physical Anvil fixtures deliberately deny the
  combined pair-and-candidate write. Both halves remain physically
  closed with the untouched listener; no RNG, sound, half update or
  receiver processing. Repeated pending retry emits exactly one sound,
  triggering-half publication and matching other-half publication,
  after all three physical components are committed. Real redstone
  at the lower half produces its own center (6.5,6.5,8.5), frequency10
  and power12; later real lower closing edge produces frequency9 and
  power12. Real redstone at the upper half produces center
  (6.5,7.5,8.5), frequency10 and power11, a native f32 distance
  sqrt(5) with two travel ticks. Five native-format particle bodies
  (including the upper position golden from stock_saved_vibration_wire.py),
  receiver active30 queues and exact source sound pitches/draws.
* Combined StockSavedVibrationOwnerTest: 18 actual held/physical
  fixtures and 30 source-format particle bodies. Existing
  StockPoweredDoorTest: 22 stock types, 92 ordered half publications,
  38 exact registered broadcast bodies/draws, both-half signal OR,
  no-swing edges, intact-pair refusal and atomic save retry/reopen.

Not player-triggered door events, mismatched half repair, source
attribution, multi-listener, cross-column receiver, wool-ray testing,
calibrated input admission, other entity listeners or whole-server
parity. No performance claim.
