# Ordinary non-scaring stock temptation goal (resident turn core)

Native Calx `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`,
`world/mob.calx::tempt_goal`, `goals_start_at`,
`stop_pass/start_pass/tick_running`, `world/goals.calx::nearest_player`,
`GoalSelector.replaceable`, and `world/experience_orb.calx::Follower.visibility`.

For a cow, mooshroom, pig, sheep or chicken's ordinary non-scaring
TemptGoal, the native goal searches the nearest player on both
CanUse and Continue, with its effective tempt_range attribute
and a noncombat targeting condition. The distance comes from
the body feet, inclusive within range times visibility (at
least two blocks). The first otherwise equal observer in the
supplied level order wins. The player must be alive and neither
spectating nor absent from the realm, and must be holding the
goal's food in either hand. Creative is allowed, and no line
of sight check is made. The stock visibility projection includes
crouch, invisibility/f32 armor fraction, and worn visibility
masks specific to the observing stock entity type.

On its actual full selector pass the running goal can reselect
a closer tempting player, rather than continuing to hold its
old player. It is not reselected on reduced running-only turns.
Stopping the goal stops navigation and starts a 50-try calm
clock (reduced_tick_delay(100)); the ensuing full start pass
can consume its first try. Pig carrot-on-a-stick and food
goals are separate, same-priority goals with stick registered
first. Neither replaces the other while it holds their shared
controls; their cooldowns are independent and count actual
eligible attempts, not elapsed server ticks.

The Java owner formerly used a hard-coded strictly-less-than-10
start query, retained its chosen player without checking for
another, and had no cooldown, player visibility or pig's stick
goal. It now uses the existing actual resident selector cadence,
separate ordinary temptation state and the existing stock
attribute reader (native tempt_range default 10, range [0,2048]).
It consumes the present-in-level observation already used by
natural and hostile searches, without changing peer or projectile
admission. The stock worn visibility projection now also consumes
the pinned entity-type tag sets and known direct entity references
for these five ordinary animal types. Existing zombie/blaze
visibility accessors and values are unchanged. The same owner
still performs its pre-existing movement and look operations;
new valid targets cause a repath, and stopped goals clear the
old navigation. Higher-priority ordinary breed/panic owners
stop any running temptation at their full pass without wiping
the replacement movement they just computed. No broader
goal-scheduler/pathfinder, hidden player, modded food or
dynamic-effects/vehicle implementation is inferred.

## Independent focused witness

Run

```sh
bash java/tools/reference/reproduce-resident-tempt-goal.sh <upstream checkout> <pinned calx binary>
```

It compiles the pinned native nearest_player body specialized
to the ordinary caller's sight=false, Follower.visibility,
goals_start_at, and reduced_tick_delay with ordinary observing
goal states and the source's stop-before-start and equal
priority contention rules. This is an extracted non-scaring
goal/selection witness, not a full native body, navigation,
network or world trace. The 294 ordered input/output rows
have SHA-256
`94b1f8da2eb1eb8aad429007217caae3fd155f4c1d2f1bab381a14ad99ce8b85`.

ResidentTemptGoalTest drives the existing actual FULL held
stock terrain and physical entity Anvil owner using the real
observer/inventory projections. It matches every native row
over six ordinary scenarios, including the exact 10 boundary,
reselecting the nearer player on a full rather than reduced
turn, the first repeated acquire at tick 105 after a tick-5
stop, creative first-on-tie, removed/crossing/dead updates,
priority and independent cooloff of pig's stick/food goals,
the stock saved range-4 attribute and crouch/invisibility/armor
and owner-specific visibility components including exact minimum
2 vs next representable distance. Main/off-hand and wrong food
controls are observed. The fixture's air column keeps bodies
stationary; the output is actual goal target and first-turn
look, not a native finite-path locomotion comparison. Six
physical flush/reopens re-acquire from the initial transient
goal state without saving the target or calm clock. The old
physical witness fails at the exact-range start: head yaw is
0 instead of the new actual -90. Twelve existing hostile,
kin, player-turn, damage, ambient and lifecycle suites pass
unchanged with assertions enabled.

No claim of complete native animal AI or whole-server
performance, and no new authority, seed or replay route.
