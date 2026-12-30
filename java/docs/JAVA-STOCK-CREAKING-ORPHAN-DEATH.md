# Canonical cold NoAI creaking: ordinary unprotected death

Reference Calx `0a957126`, CAL-412 and #1741 prerequisite:
`world/mob.calx:tick_start,base_tick_to_air,base_tick_rest,
tick_thinking_after_fox,creaking_ai_start,creaking_check_can_move`;
`world/living.calx:set_health,living_tick_end,ai_start_as`;
`world/entity_data.calx:creaking_data`;
`server/network.calx:heart_protects`.

Native Creaking's first tick checks whether its bound heart protects
it; where it does not, `set_health(0.0f32)`, before ordinary baseTick.
This is not a damage/attacker event and does not imply the separate
tearing flag. For a cold creaking that has no tearing flag, ordinary
`Living.living_tick_end` increments DeathTime on that same dying turn
and removes it at 20 with entity event 60. With an empty saved Brain
and no players, the native initial CAN_MOVE=true/ACTIVE=false do not
transition or emit an activation/freeze action. NoAI disables thinking
and travel; pure dry air, an ordinary zero motion body and zero prior
fall provide the remaining base/fall proof.

The actual saved-root owner now implements this one terminal lane.
It must be a fully canonical stock NoAI bound body, with ordinary
saved fields, empty Brain/attributes, default counters, no extra
equipment/effects/rider, normal difficulty, and ordinary cold health/
death state. Its stock .9f width and 2.7f height are checked by the
existing **held** complete dry-air collision/border proof. Native
heart relation must be a known loaded mismatch, not an unknown home.
There must be no registered level player, no mixed/opaque row or
other live entity type, and one active source-column order. The
physical sidecar must still match its held before-image.

A selected row sets only Health=0 and advances DeathTime 1..19 with
the original saved fields otherwise untouched. At 20 it is removed
through the ordinary dirty Anvil sidecar owner. The native terminal
client event has no audience under this headless proof; no generic
body, live protector state, teardown sound/particles/loot or damage/
TNT/player attribution is manufactured. A canonical dying cold row
reserves a fresh constructor ID/seed and resumes its saved timer.
The earlier saved-home roster remains an alive-only read receipt.

A matching/unknown heart, NoAI absent, nonempty Brain, custom/
special attributes or movement, mixed/uncertain entity ordering,
player presence, geometry/fluid/fire, pending edit/save, peaceful
despawn, active/tearing creaking, and heart-restored live death
transition remain outside this slice. Those bodies retain their
previous opaque treatment; this is not general creaking AI,
protection, live death presentation, or the #1741 TNT attribution.

## Validation

`StockCreakingOrphanDeathTest` runs the actual stock owner against disk
entity Anvil rows and actual held terrain heart tags: 40 ordinary
death turns, two terminal removals, a cold continuation at DeathTime 7,
constructor seed/order, unchanged other saved fields and no new
terrain demand, body/loot or recipient. Stale/inactive tick cuts and
12 fail-closed controls include known matching or unheld hearts,
custom Brain/attributes, movement, fire/fluid, opaque peer, present
player, peaceful and changed physical sidecar. The previous saved
owner fails the first physical Health/DeathTime turn by retaining
Health=1, DeathTime=0. Native source is the reference, not a newly
executed native binary.

## A restored heart cannot cancel ordinary death

With the same canonical saved NoAI body and the same existing loaded
home/terrain/sidecar checks, a matching heart preserves a *living*
creaking but cannot revive one whose health is zero. Native
`Mob.tick_start` does not set health back when `heart_protects`
becomes true. A non-tearing dying body still completes the ordinary
death timer at 20. It does not run the living ambient draw on the way.

Native `Entities.tick_next` also checks `Mob.check_despawn` before a
listed monster's own turn. Peaceful removes an already-listed creaking
even when it isn't ticking; a non-listed body remains untouched. The
same physical source and isolated geometry preflight applies. Discard
has no death event, sound, loot or later active turn. This does not add
an admission or a public observer.

The recorded `stock_creaking_lifecycle_fixture.calx` at native
`0a957126` exercises the actual native `Mob.loaded`,
`Entities.set_heart_protects`, and `Entities.tick_next`. Its 156
records occupy 15,942 bytes, SHA-256
`6a54b596a33f873318871de56599e3493bdf8258a5267a6aee732addc0bda633`.
The Java test uses all 14 native trajectories (seven cases with and
without Silent). It changes only the saved UUID in the already-held
terrain heart's row through the real FULL writer and reads the MCA back,
then applies actual ticking/listed turns, checks the full entity sidecar
and private RNG, performs six cold constructor readmissions and checks
all 14 terminal sidecars after reopening. Ordinary death, initial
stored DeathTime 7, restored/mismatched hearts, listed/non-ticking and
unlisted peaceful phases are separated. The four peaceful refusal
controls cover an unheld home, mixed rows, active AI and stale sidecar.
The old implementation stops the first physical death timer at 4 after
the heart is restored. No TNT/player attribution, active creaking AI or
live visual/tear-down chain is implemented here; #1741 remains open.
