# Physical stock cushions: bounded headless support check and quiet break

Native reference Calx `0a957126`, CAL-3052/#1753:
`world/hanging.calx:Hanging.tick,sound,break_sound,own_item,drop_place`;
`server/network.calx:check_hanging,cushion_anchored,cushion_covered,
cushion_fluid,cushion_in_fire,hanging_loot,cushion_particles,
hanging_dropped,make_drop`; `server/level.calx:play_sound_from_source`.

A retained cushion checks the *old* transient `since_check`, then
increments. The first support check is on entity tick 101 and resetting
the counter repeats that interval. It is not present in the saved body.
Native requires an outline anchor intersecting the bottom sixty-fourth
and rejects a completely covered body. For a centered one-block-wide
body with integer Y in an air cell, the inward next-float bounds select
one X/Z cell: the previous Y cell's full cube provides an anchor;
air below means no anchor. Air body excludes fire, fluid, and coverage.

The stock owner now admits this canonical dry geometry using the
actual existing held collision/terrain read, with no new tickets. A
stable physical stock edit cut is required. A normal due survival
retains the saved body; a known missing anchor discards it and uses
the already-bound `entity_drops` rule. If enabled, the existing seeded
ordinary item constructor creates the matching colored cushion at the
body position, count one, pickup delay 10, original constructor UUID,
motion and yaw. The real sidecar persists removal and item together.
The tiny intermediate counter is discarded on cold load; constructor
ID/seed reservation follows original row order.

The recipient scope is deliberately limited to a level with **no**
registered players. Native break particles and sound then have no
recipients. Audible break still advances the existing level sound-seed
stream exactly once; Silent break does not. The independent body/level
streams retain their source values (the new item's body allocation is
staged before the sound seed so unavailable births do not remove the
physical occupant). A before-image read occurs only for a due actual
break and is shared across that column's rows. The final sidecar CAS
still protects against external replacement. Other normal tick/listing
cuts cannot advance this transient clock. A mixed or uncertain entity
ordering, multiple simultaneous active cushion columns or other live
body types refuses the break: their cross-region Check act ordering
against other sound/body RNG is not yet ported.

This does not advertise a cushion to clients or alter their effect
audience. Unheld/uncertain geometry, custom color or fields, body
coverage, special anchor shapes, fluid/fire, a present player, unknown
support/edit state and stale physical identities remain opaque or
refused. This is the actual quiet-break path for the proven headless
stock subset; generic playable cushion placement/tracking/attacks,
particles and live support break to a nonempty audience are separate.

## Validation

`StockHeadlessCushionSupportTest` exercises 64 actual due support breaks
after 64 valid support checks: all sixteen colors and both Silent and
entity-drop flags. The 32 seeded physical drops match constructor ID,
UUID, exact location/body motion/yaw, saved age zero and pickup delay
10; 32 audible breaks take a level sound seed and 32 Silent breaks do
not. Clock cold restart, inactive/stale listing, six headless/shape/
order/stale physical refusals, and a cold reread of the surviving item
owners pass. A baseline physical probe with an unanchored silent stock
cushion still finds its row after due tick 101; the changed owner
removes it. Earlier below-world cushion, fixed map-frame/passive frame,
retained corpse, and the 4,096 native item constructor fixture suite
pass. Cushion movement/behavior expectations are source-derived;
no freshly executed Calx cushion binary or whole-server parity claim.
