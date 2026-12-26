# #1785: ordinary zombie nearest-player target continuation

Pinned Calx `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`,
`world.mob::{goals_start_at,nearest_goal,targeting_continues}`,
`world.goals::{Targeting,reduced_tick_delay}`.

Native `NearestAttackableTargetGoal` starts with its unseen counter
reset. GOAL_CONTINUE runs only on a full goal-selector pass. Its range
uses the actual follow-distance attribute, without the acquisition
visibility multiplier. A sight receipt resets the counter only on
that pass. With the ordinary default memory 60 it discards the target
when unseen full passes exceed `reduced_tick_delay(60)` = 30.

The previous Java nearest-player path tested every game tick and
used a 60-pass counter. This incorrectly let a target go or reset its
unseen memory on a reduced-running-goals pass. Distinguish the already
acquired ordinary zombie player target from the external alert and
HurtBy goal. Use native full-pass range/sight continuation, with 30
unseen full passes. Do not change acquisition's current random/scan
scheduler, Blaze behavior, the existing immediate presence/team
gates, the HurtBy 150 full-pass memory, ally alert ownership or
per-tick attack/path controller. No new target authority is introduced.

The isolated reference extracts the actual native continuation body,
full-pass predicate, target state, distance and reduced-delay helpers.
It supplies one present enemy follower, the ordinary unteamed
zombie's observed follow range and a deterministic visible/blocked
receipt; every scene starts with the goal already acquired. It does
not run the full native AI or raycast, or claim acquisition RNG parity.

`ResidentNearestContinuationTest`: 245 native target decisions in five
actual held stock owner scenes with a physical stone wall whose
collision ray is independently checked. Both resident-ID parities,
an exact 4-block range before a reduced/full crossing, an uninterrupted
LOS loss, a briefly visible reduced pass (must not reset), and a
visible full pass (must reset). Five physical entity Anvil reopens
reset the transient goal and resume normal acquisition.
Four independent baseline behavior probes using the existing
`mobGoalTarget` fail at ticks 62, 62, 2 and 102 respectively.
No mutable target/goal clock is written to saved NBT.
