# Witnessed held player water travel

Native source pin: Calx `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`,
compiler `ff3db0fa`.

The existing single registered held stock player body now has a
free-water continuation from an actually completed ordinary local
dry/wet body and inside turn. This is not an admission/teleport route,
and it does not replace accepted client movement. It does not infer
a first-tick wet history from a saved pose, an unrepresented loading
tick, earlier client movement or a random seed. The existing current
body, known movement-emission meter, returned private RNG cursor,
ordinary standing profile, empty inventory/effects, fire and held
FULL geometry retain their previous owner fences.

The native `player_fluids` cut uses real `LiveFluidCurrents` from
the same level: fluid lookups and FULL peeks are ordered like
`fluids_seen`, actual immersion and eyes are sampled. The player
receives the **mean** current at scale .014, with the native minimum
push rule, not a mob's normalized direction. On a witnessed dry-to-wet
transition the real private RNG supplies the native splash pitch and
client-local particle draw budget; its registered self-excluded sound
is produced at the old feet before body travel and the empty
receiver's native event-read cut is retained. The ordinary air-supply
state is updated from the sampled eyes before body travel; the old
environment fallback is not allowed to decrement it a second time.

The actual existing client-owned collider resolves a completely free
water move on the held source. The non-sprinting,
non-swimming-pose stock body's native water branch applies its coupled
tiny-motion snap, .8F drag and the exact falling adjustment. No
invented movement from a velocity request: the resolved move,
raw movement-emission distances, standing water and actual temporary
body view decide whether `Living.emit` crosses the next swim step.
That true SWIM consumes two draws in the exclusive private body RNG
loan, returns it before the existing local-view publication, then
plays the real `entity.player.swim` positional sound with the existing
independent level seed/audience. The body then completes the
water/air inside owner and returns to the original feet, retaining
velocity, collision flags, native movement meter and fall state.

No sprint or swimming modifier is guessed from input flags. An
observed existing sprint command invalidates this water cohort for the
current lifetime without changing the accepted command's behavior.
Initial unknown wet history, imprecise earlier random, active
water-entry observer, unsupported body/terrain, unloaded/source
change, positive hazard/drowning boundary, collision/ledge jump,
bubble/lava/waterlogged blocks, other actors, and positive unexplained
event receivers remain outside this owner. The stock non-sprinting
standing water travel and SWIM emission are implemented; active
sprint-swimming pose/attribute/look pull is not. Nothing here admits a
new fluid update, advances an unrelated owner or relaxes a movement
or authority gate.

## Witness

The actual native fixture uses `Living.player_body`, stock attributes,
native `fluids_seen/current_impulse/apply_impulses`,
`splash_draws`, `Living.travel`, `step_on_block_fast`,
`final_moves`, `inside_told` / Collector and
`check_fall_along` with the real signed chunk read cache and native
sound seed draw. The dry predecessor is executed first. Its terrain
then changes to stock still or flowing water with shallow and submerged
eye cuts.

The Java test writes/reopens actual FULL Anvil, applies actual held
world edits to the water terrain, runs the production vitals and
player travel sources and checks physical cold motion/fire/fall/air
saves, real self-excluded sound packets, exact RNG cursor and FULL read
slots/UNKNOWN tickets. It also checks a positive water current whose
mean differs from nonplayer normalization and guards the initial
unknown wet, sprint command, unproved RNG and existing active
observer cases. No new terrain loads, no water terrain writes during
the tested travel turns and no changes to existing client movement
counters.

All 96 native/Java rows agree byte for byte (SHA-256
`0468a2b78609abf58e3fc1bcaee67fff603b4db7a8a9f829b0e603f91dbe9f85`).
Six signed source profiles with eight continuous water turns each in two
columns show 12 actual SPLASH, 20 actual SWIM, 64 air changes, 192
temporary/snap view publications, 26 real UNKNOWN issue/expiry
receipts, 32 positive differing player-mean-current rows and four
history/observer refusal controls. All 96 player states were reopened
from physical saves. The existing mixed-floor 144, dry ground 112,
vertical 72, player random 24, quiet water 512 and gliding 3840
regressions remain unchanged. This is scoped water-source parity, not
whole-server or all swimming behavior.
