# Ordinary passive stock farm adult cooldown

Pinned Calx `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`:
`Mob.set_age`, `animal_step` and the ordinary late age step.
A positive adult age is the post-breeding cooldown; the native body
does not resize, lose its ordinary goals, or restart its Navigation
or RNG when it reaches zero. The previously exact Stroll (cow,
mooshroom, pig), EatBlock/Stroll (sheep), and chicken movement lanes
rejected a saved positive age, leaving the same admitted body to
its generic movement fallback. The existing late AnimalGrowth owner
already decremented that counter independently of the body turn.

The precise saved-constructor lifecycle now retains that actual
private history through the ordinary 1..6000 adult cooldown and
its expiry, for these five already admitted stock resident species.
A positive saved Age must be a typed int; no LoveCause, nonzero
InLove or ForcedAge, rider, equipment, alternate shape, active
effect, damage or new path/terrain/source admission. Only the
existing isolated headless grounded neutral support path is used;
a sheep with mobGriefing stays outside this new cooldown receipt.
The former age-zero player/goal lanes remain unchanged; a history
started at positive age retains this headless restriction even
after expiry. A peer or unproved geometry still withdraws the
private candidate and keeps the saved bodies. No new breed,
birth, player, loot, egg-lay, block mutation or authority.

The chicken movement receipt already advances its independent
ordinary egg clock. Its existing positive cooldown now runs only
the late AnimalGrowth age step as well, not a duplicate egg tick.
Other ordinary movement receipts already call that growth owner.

## Physical source proof

`java/tools/reference/stock_farm_cooldown_fixture.calx` executes the
actual native `Mob.loaded`, `Seeds.take`, `Entities.tick_next`,
stock registered goals, body movement, EAT/STEP and late age/egg
owners. Compiler `ff3db0faa92327a95489169732761d34c24ce9a7`,
release x86-64-v3. One actual resident on neutral grass.
Run, for each species cow, mooshroom, pig, chicken, sheep in that
order (id=3983, except sheep id=99):

```
species id 1785 25 0 80
species 2 1785 50 8 80
species id 1785 6000 0 80
```

The modes test expiry, cold reload of an actual still-positive
cooldown, and the first 80 turns of the native 6000-tick clock.
1,200 native rows, TSV SHA-256
`b33120e6de0ea0997cb37cd1b05870a5f9e327e93e86f5aeb1e3467e67562947`.
The old Java body withdraws at the first ordinary positive-age
frame. The new `StockFarmCooldownOwnerTest` uses both existing
saved-constructor seed paths: **2,400 exact physical Java frames**,
480 per species, 1,530 positive-age and 870 zero-age states,
20 actual expiry cuts, 40 physical cold reopens (10 mid-cooldown),
440 physical moves, 14 STEP events, four actual EatBlock starts
and four EAT receipts. Compare raw position/motion/fall and
body/head rotation, grounded, actual RNG, no-action, path state,
sheep meal clock/wool, sounds and ordered source event positions,
physical age/love/forced age, independent chicken egg clock, actual
Anvil reopens and unchanged held columns. No new birth gate
invocation or additional entity.

Eight physical guard controls retain the previous boundaries:
age>6000, nonzero forced age, positive love, a saved love cause,
untyped age, airborne body, a second existing resident, and
mobGriefing sheep. Existing prior movement and lifecycle suites
still pass: 4,026 shared farm, 1,200 chicken, 2,378 sheep,
1,140 grounded Breed, 2,192 FollowParent and 640 isolated
meal-growth frames. This is ordinary passive source ownership,
not a claim of full #1785, new entity admission or server performance.
