# Passive farm same-shape path lifetime

Pinned Calx `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`,
`world/entities.calx::renavigate_with_active`,
`tell_navigations` and `world/navigation.calx::should_recompute_at`.
Every sent block invalidates the raw path type, but the native
dispatcher only tells a running navigation of a changed collision
shape. A same-shape material replacement inside the actual
recompute sphere leaves the path, cursor, id, goal and clocks
unchanged. The Java ordinary path receipt previously retired
on every blockVersion change, including these equivalent edits.

The actual existing headless passive Stroll, Chicken and
FollowParent owners now use a distinct owner-local geometry stamp
for the proven vanilla stone, dirt and ordinary grass full-cube
material swaps. Its last-unproved-change stamp remains monotone;
only an actual pair of those pinned states leaves it unchanged.
All other edits, even if restored to their original bytes before
a resident turn, retire that receipt. General blockVersion still
records every change. Identity, FULL residency, weak body
identity, search-region fence and every original held read,
current path cell, actual travel/collider, disjoint peer, event
and no-audience proof remain intact. Fresh searches still inspect
the current materials and all existing selector checks; this
does not assume grass and dirt are equivalent goal targets.

The general temptation/player, breeding and hostile path fences
remain strictly tied to the full blockVersion. No new terrain
edit, holder, mob, kin, push, player or region authority.
The separate native shape-changing recomputation owner requires
the real ordered sent-block sequence, active lent Mob navigation,
path-type invalidation and delayed 20-tick retry (including the
owner-specific owed-notification order). Java's existing general
edit/holder fence cannot reconstruct that sequence from final
chunk bytes. These changes, including outside-sphere unknown
changes, remain conservatively refused. No guessed delayed
recomputation or general path dispatcher is introduced.

## Actual native and physical proof

Run existing `java/tools/reference/stock_farm_cohort_fixture.calx`
against the pinned compiler
`ff3db0faa92327a95489169732761d34c24ce9a7`,
release x86-64-v3, arguments in order:

```
2 27 1785 0 60 carry
2 116 1785 16 60 carry
5 15 1785 0 60 carry
5 25 1785 16 60 carry
7 15 1785 0 60 carry
7 25 1785 16 60 carry
0 89 1785 0 60 carry
3 93 1785 16 60 carry
1 2 1785 16 60 carry
```

The fixture selects actual held floor cells inside a current
native Navigation recompute sphere, outside current body
movement shells, and restores the cells on the next turn.
The actual native movement shape comparison, sent-block cursor,
`Entities.renavigate_changed`, no recompute/delay and unchanged
path snapshots are checked for every sent material change.
The two no-edit cold trajectories remain negative controls.
The existing native cohort fixtures regenerate unchanged.
New output: 2,220 native body rows, 540 actual native turn-order
cuts, 144 ordinary material replacements and 133 actual sphere
hits. SHA-256
`303323f80d3225415a202af77eac20ea6b88dbe9ba0e0f82beb03025deb1d2fa`.

`StockFarmCohortOwnerTest shape-carry` uses both existing precise
constructor paths and actual Java LivePlayWorld.replace/flush,
held physics, NativeResidentReads and physical Anvil saves.
**4,440 exact physical body frames**, 540 observed ordered body
cuts, 28 cold cohort reopens, 450 moves, 20 STEP, 14 EatBlock
starts, eight meals, 16 natural growth cuts, 1,040 still-young
frames, 76 sounds. All actual body, RNG, native goal states and
remaining path nodes/id/target/cursor/waypoint/watchdog agree.
There are **288** actual physical neutral replacement saves,
266 actual sphere hits (cow 18, mooshroom 52, pig 38, chicken 84,
sheep 74) and 1,844 exact retained ordered node observations.
Both constructors use real held states; the selected constructor
also observes actual body read order. The old strict path
revision rule withdraws the sheep at the first real material
edit, route 2/27 turn 38, with the rest of the candidate fixed.

The negative physical control compares the existing strict
fence with the actual passive path on the same holder, shows
the strict fence still retires after the neutral edit, then
opens and restores an actual floor cell before the next tick.
The neutral stamp records both unproved changes; actual
passive navigation withdraws despite the restored material and
does not restart old clocks. Both original bodies, no new
holders, physical terrain readback and subsequent cold entity
save remain intact. Prior 3,520 adult and 4,060 mixed-age
cohort, 1,200 Pig Stroll, 231 GroundFollow, 240 GroundAnimalPath,
1,200 ChickenTravel, 1,140 Breed, 2,192 FollowParent plus 640
isolated lamb physical frames and ResidentTurns pass.
This is an ordinary passive path lifetime owner, not complete
#1785, general dynamic navigation or whole-server parity.

The later bounded strict direct-command dispatcher is documented in
[JAVA-STOCK-PASSIVE-FARM-REPATH.md](JAVA-STOCK-PASSIVE-FARM-REPATH.md).
It can accept a real shape edit only on that independently proved
ordered source cut; the general refusals above remain for other editors.
