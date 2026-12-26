# A stationary low-range zombie's external alert target (CAL-3171)

Source: Calx `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`,
#1785 `3554159633e7c136d7fc6476a1ae01d329a075dd`,
`src/test/cal_3171.calx::called`. Its idle zombie is summoned with
`movement_speed=0` and `follow_range=1`; an alert from another
zombie nevertheless assigns the distant golem and that target
survives the subsequent three turns. `src/world/entities.calx::
alert_others` uses the **caller**'s range and refreshes the target;
`src/world/mob.calx::alerted_to` invokes `set_target` when
`target_in` is absent. This is different from the start of
a HurtBy or Nearest TargetGoal: only a continuing TargetGoal
applies the follower's follow-range gate
(`targeting_continues`). The ordinary MoveControl walking input
is its speed modifier times the actual movement-speed attribute
(`src/world/navigation.calx::MoveControl.tick`).

The previous Java owner conflated the external assignment with
an ongoing target goal and erased it on the next turn. This slice
retains the explicit externally assigned resident target only
for the witnessed ordinary adult zombie case: no pre-existing
retaliation/nearest owner, no eligible player target, exact plain
follow-range 1/movement-speed 0 attributes, no unsupported riders,
equipment/effects, gravity or prior velocity/fall/stick, a held dry
neutral floor and a complete known/separated resident/player cut.
The assigned target must still be alive, nonallied, outside the
observer's own range and out of melee reach. A personal hurt goal
still has its original continuation gate. A dead target becomes
invalid and a later alert may assign another one. The witnessed
zero-speed observer supplies no new horizontal input or navigation
path; no moving out-of-range attacks, jump/path scheduler or full
target-goal replacement order are enabled.

`ResidentLowRangeAlertTest` uses a real held stock neutral floor
and physical Anvil resident rows. Supported resident blaze targets
stand in for the native test's unsupported golem/villager, the idle
zombie has NoGravity to isolate target and zero-input behavior.
The old owner drops the external target; the candidate keeps it
beyond the three required turns, without changing the idle's
physical pose/motion, then clears it when the target dies and
accepts another alert. The moving/opaque/own-hurt controls retain
the prior bounded behavior (not a claim of full native moving
target semantics). Three consecutive fixture runs and seven
existing resident goal, team, sight and dry-carry regressions pass.
This is actual Java source-owner evidence for a narrowly proven
target assignment, not a full native village duel or movement
oracle receipt.
