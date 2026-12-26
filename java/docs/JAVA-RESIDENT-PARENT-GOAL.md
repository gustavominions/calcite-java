# stock FollowParentGoal full-pass state and move-to-entity receipts

Pinned Calx `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`, sources:
`world.mob::{add_follow,goals_start_at,follow_parent_goal,parent_kind}`,
`world.goals::{FollowParent,replaceable,reduced_tick_delay,Kin.found_in}`,
`world.navigation::{move_to_entity,can_update,create_paths}`.

Stock FollowParentGoal has no flags and is a full-pass-only goal. A baby
can acquire/retain its parent even while Tempt or another existing
movement goal runs. START resets its own recalc to zero; each full goal
tick decrements it; expiry makes a move-to-entity request and reloads
the reduced delay of ten (five full passes). CONTINUE tests the held
parent by identity, alive and distance squared in [9,256]. CAN_USE
still considers ordinary adult kin, including a dying adult; a
subsequent full pass stops/reacquires it. A reduced pass after the
baby's age changes does not stop the goal early.

The Java resident's existing goal loop called FollowParent only when
other goals did not pursue, and its generic navigation countdown
caused a fresh request after eleven full passes rather than five.
Give FollowParent its own cadence and let it run after the currently
implemented higher-priority paths. On non-due competing passes it
does not replace their movement; on a due pass the existing ground
navigation receives the request. The ground/rider-free stock update
gate rejects a dry airborne request for a new path. An unfinished
same-target-block path can be kept; the underlying Java path evaluator
and steering remain the existing implementation. A new body admission
starts a fresh transient parent goal and cadence.

Reproduction extracts the real native follow-parent state machine,
full-pass predicate, reduced delay, parent-kind/distance/kin-box
predicates and zero-flags replaceable branch. It supplies fixed,
known-near kin observations and counts native move_to_entity calls;
it does not simulate the full native pathfinder or motion controller.
The physical fixture has:

* an actual held stone floor with positive resident path motion;
* a separate enclosed resident where both due requests read the real
  stock canStand owner and all intervening/reduced passes do not;
* a concurrent food holder, both actual resident ID parities, repeated
  dying-parent acquisition and an age boundary before a reduced pass.

`ResidentParentGoalTest`: 57 native selector/cadence observations plus
16 additional enclosed terrain cadence turns and five actual Anvil
reopens. Both baseline behavior probes fail using existing owner
observations: missing parent during temptation and missing due
terrain read on the eleventh tick. Prior acquisition ordering,
accessibility, temptation, hurt/age, ambient and body turn suites
remain green.

The scope is the native parent goal's state and request boundary for
the existing ordinary stock resident owner. This does not claim full
Native Navigation/MoveControl, full path lifetime after GOAL_STOP or
movement with Panic/Stroll/EatBlock/fluid/plugin goals. Those paths
keep the existing Java model and no additional rider, plugin or
entity authority is admitted here.
