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

## Initial clock-bound factory no-drop owner (historical)

The ordinary exclusive, non-recording stock factory can now admit
the same canonical dry headless support subset through its existing
precise native saved-root constructor reservation. This production
route is limited to `entity_drops=false`: a native hanging break with
that rule consumes no new ItemEntity constructor or private RNG.
This does not activate the explicitly seeded fixture's true-drop route
in the ordinary factory. The saved body still uses the original
constructor ID/seed position and existing level sound supplier.

The narrow production receipt is retired, leaving its row opaque,
if an observed active turn encounters enabled drops, or a due check
cannot establish the prior owner ordering, exact support geometry,
unique identity or physical before-image. It cannot spuriously restart
after a refused interval. No additional player audience, item birth,
ticket, mount or generic hanging actor is admitted.

`OnlineNoDropCushionTest` uses the actual pinned registry/stock asset
factory, not a substitute item seed bind. Four canonical roots on
stone, dirt, bedrock and grass survive turn 101, all four physically
break on turn 202 after support removal; two audible draws correspond
to the same shared level supplier and two are Silent. An additional
Silent root survives 100 turns, unloads/re-admits, preserves the exact
cold reset/stale-cut behavior and breaks on the next native turn 101.
Eight ordered native constructor reservations, no new item bodies or
outgoing packets, an enabled-drop transition and a mixed opaque row
refusal are observed. A fresh exclusive cold owner confirms five
removed physical rows; a true-drop production owner and actual recorded
factory each refuse a canonical unsupported root with no reservation,
birth or sound draw. The same real baseline owner leaves an unsupported
root present at turn 101. No source revision closure, audience support
or generic constructor claim.

## Actual ordinary clock-bound true-drop birth

The previously refused normal exclusive factory root with
`entity_drops=true` now uses the same native unique constructor
reservation already used for its saved cushion, but only on the
proved isolated due headless support loss. `cushionDrop` reserves
the next shared owner ID/seed, constructs the native
`ItemEntity.new` UUID/bob/yaw/velocity and private RNG state and emits
one ordinary matching colored stock item at the exact body position.
The existing persisted item owner's age zero and pickup delay ten
remain unchanged; the birth removes the saved cushion and publishes
the item in the same sidecar owner cut. The generic `createItem`
route and all-body seeded fixture remain unchanged. The newborn's
private stream is limited thereafter to the existing bounded
ordinary item escape receipt, not general seeded simulation.

The positive owner is restricted to a precise constructor sequence,
one ordered active/held column, canonical dry support geometry, a
complete no-recipient level roster and exact saved before-image.
Any observed production uncertainty permanently retires the receipt;
a new generated UUID cannot replace a physical saved occupant.
The existing no-drop-only admission still refuses a later false to
true rule transition; a true-drop-admitted root may see the rule
disabled at break and then draws no fresh constructor. The native
break sound precedes make_drop; Java reserves the exact item before
retiring its old owner to avoid partial publication on a refused
birth. The independent sound and body streams remain exact, and no
outgoing sound/particle packet is introduced in this headless slice.

The extended actual `OnlineNoDropCushionTest` verifies sixteen
canonical roots in their native row order and all sixteen dyes,
correct shared IDs 17..32 from the actual owner clock, UUIDs,
f64 constructor motion, f32 yaw and postbirth private RNG state,
exact one-item saved body and delay/age. Eight non-Silent breaks
advance the ordinary level sound stream, eight Silent breaks do not.
One true→false no-drop break draws no new constructor; a stale
physical sidecar replacement draws neither birth nor sound, retains
its replacement row. The separate subsequent recorded factory
refuses a fresh cushion birth, cold-reopens all sixteen saved item
rows and retains the five earlier no-drop removals. No general
fresh-item RNG, live cushion audience, rider, frame, mount, or
complete #1753 behavior claim.

## Dry ordinary slab/stair outline anchor

A canonical saved stock cushion may stand at an integer or half-block
foot height. The existing headless owner now reads the real held current
cell, and the cell below only for integer height. For dry stock slabs
and stairs, its native anchor is the bounding union of the empty-context
outline, not an individual stair collider; at a half-block surface it
overlaps the lower 1/64 strictly. The pinned collision catalog shares
that union for every selected dry slab/stair state. Air or a dry partial
shape in the body cell proves no fire/fluid or suffocation; a full
body cell, wet state, dynamic/unknown outline, missing held source,
noncanonical position, unstable edit or actual player remains refused.
The ordinary due timer, sound/drop policy, constructor and physical
sidecar CAS are unchanged.

The pinned Calx `stock_cushion_outline_fixture.calx` runs actual
`MovementStates.outline_boxes` and `Aabb.intersects`: 4,398 dry stock
states, 106 whole slabs, 8,796 half/integer strict anchor results and
native partial-state suffocation checks. The Java owner reproduces
the whole transcript byte-for-byte and refuses all 4,398 wet states.
The real exclusive factory fixture saves top slabs, bottom slabs and
two stair orientations in physical Anvil, preserves sixteen cushions
at the first due check, removes their anchors and produces sixteen
ordered native ItemEntity births only at the next due interval.
Exact dye, position (including fractional Y), UUID/ID, velocity, yaw,
private RNG, saved delay/age, shared sound seeds and cold reopen
remain covered. No fire/lava/covered-body simulation, audience,
placement, arbitrary moving shape or generic hanging owner added.
