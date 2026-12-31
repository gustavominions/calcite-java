# stock neutral ground cow and mooshroom motion

Pinned upstream 0a957126, #1785. A continuously source-owned ordinary
stock classic-voice, persistent adult Cow or Mooshroom can now run its
actual TemptGoal's native ground path through MoveControl.MOVE_TO/WAIT
and Living.travel_in_air, rather than the old normalized 0.10-per-tick
steering plus approximate carried delta.

The admitted body retains the actual saved constructor RNG and voice
clock. The existing ground temptation/path owner must have remained
exact from that body constructor. MoveControl turns through the native
table atan2 and at-most-90-degree clamp, then applies the stock forward
input/speed register, f32 friction-speed formula, source f32 radians
and sine/cosine tables and f64 relative acceleration. Existing body
collision reads must prove the complete neutral flat dry floor and
unclipped horizontal sweep. The native pre-move snap, neutral Y
restitution, post-move gravity and f32 drag retain their source order.
The source body look/control clocks, initial ambient draw and resolved
movement emission/step use the existing actual owners, not invented
player contact or a second entity. Geometry edits and holder turnover
still retire the separately ported native path receipt.

The 576 real native rows from java/tools/reference/stock_ground_cow_motion_fixture.calx
run Mob.loaded + Entities.tick, with the real ordinary TEMPT_COW
Follower, path search/controller/travel and Shown STEP event. Two
species, two constructor IDs and four actual moving-target histories
cover straight movement, changes of target direction, diagonal turns,
nonzero saved velocity/yaw, a live cold constructor midway, and a
Silent variant. Native record SHA-256 is
b10fae9fd2a6824e0662c56dd737449565bed0d344e04d0563b558a14ee70409.

StockGroundCowMotionOwnerTest runs the actual Java entity/held terrain
and physical Anvil writes with both direct and selected saved-constructor
sources: 1,152 complete motion frames. Every f64 feet/delta/fall word,
f32 yaw/pitch/head yaw, ground state, exact seeded body RNG, path
index/number, currently selected player, no-action value, every audible
step/ambient sound and actual step event match. Native 32 STEP events
include the four Silent events (64 Java events over both source lanes),
28 audible steps and eight ambient sounds. Actual native event source,
position, standing block and current held-read receipt are checked;
the physical NBT feet, velocity, fall and rotation reopen unchanged.
The old movement immediately moves x=8.6 instead of native 8.5625 on
the first straight Cow turn, even though its target and path were
already correct.

Unknown body attributes or variant, uncertain constructor, actual
near-peer contact and withheld existing step-event authority are
explicit controls. Each refuses or retires without restarting an
unproved seed stream or changing stock ordinary admission. A required
step still must satisfy the existing native step/event authority
(including its present audience/receiver guards); this port never
weakens that gate. Actual same-player food withdrawal from a continuously
proved flat Tempt body may transfer into the separate
[Tempt/Stroll transition owner](JAVA-STOCK-FARM-TEMPT-TRANSITION.md).
This original witness does not infer jump/ledge/wall collision,
arbitrary terrain, non-temptation goals, cross-column movement,
other active entity AI, dynamic recomputation or official clients.
