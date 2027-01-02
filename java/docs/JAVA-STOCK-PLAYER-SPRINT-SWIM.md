# Stock held player sprint/swim source

Pinned upstream: Calx `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`, compiler `ff3db0fa`.
Predecessor: ordinary held player water/current, private random and body/view
owner. This extends that actual source, not client motion admission.

- The already accepted loaded player-command start/stop records its real
  sprint bit and modifier/flag revisions. The known previous wet base is
  mandatory for the active lane: native `sprint_particle` consults the
  preceding in-water flag before refreshing fluids. Unknown initial,
  prior dry sprint, shift, unrepresented movement and random histories are
  not repaired by inventing a cursor or meter.
- The current exact held fluid cut decides start (entering eye and feet in
  swimmable water) versus retain (already swimming and still swimmable).
  The old dimensions remain throughout the current base and Living body.
  Following the current push and tiny-velocity snap, Player.travel pulls
  toward the native table sine of the existing accepted pitch, by .085 or
  .06; upward pull requires actual fluid at feet+0.9. Sprint water drag is
  .9f across, .8f vertical, without fluid_falling. The same real collision,
  private body RNG, SWIM meter/sound/post and inside ownership remain.
- The source verifies both height envelopes on the real temporary feet.
  With no obstructed/dynamic geometry, update_pose settles the desired
  standing/swimming dimensions using a single body receipt before snap.
  The existing output owner sends dirty shared flags/pose/air followed by
  the transient movement_speed instance with native sprinting modifier
  .3f ADD_MULTIPLIED_TOTAL. No saved sprint phase, packet acceptance,
  client movement check, loading/ticket or external authority is added.
  On loss of the narrow source proof the former ordinary standing fallback
  is restored, not a guessed continuing short-body permission.

The native reference exercises the actual current, attribute sprint,
Living.travel, emission, inside and pose-fit routines and the pinned
Network decisions; Java enters the real loaded command/rotation and
environment/body owners over physical held Anvil terrain. 96/96 rows
byte-identical SHA-256:

`927cfb2476c1e04af0b277b71030b0fdf74071a5cd54927b7678036b32d6e7eb`

12 scenarios, 48 sprint turns (30 true swim poses and 18 shallow sprint
without swim), 96 cold player records, 192 temporary/snap views, 12 SPLASH,
22 SWIM, 62 air changes, 28 UNKNOWN issue/expiry receipts, 32 differing
mean-current cases, actual native modifier-value/flag/pose rows and Java
dirty presentation packets. The independent history/observer controls
include loss of proof after a positive real swim. Original non-sprint
water and dry body controls remain exact.

This is not a claim for general swimming or all player tick order. Dry
sprint particles, sprint combat/slowdown, new player-input admission,
changed-position client emission, active observer/receiver callbacks,
obstructed or ground-water travel, unsupported loading, flight, heavy
equipment/effects, drowning, arbitrary player histories and broader
player action notices remain outside this source. No new network
capability or acceptance change is made.
