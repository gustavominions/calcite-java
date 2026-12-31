# stock pig, sheep and chicken temptation chase

Calx `0a957126`, `world/mob.calx::register_kind_goals` and
`tempt_goal` give the ordinary adult pig's two temptation goals
(food and carrot-on-a-stick) speed modifier 1.2, the sheep's 1.1, and
the chicken's 1.0. Their ordinary `move_to_entity` runs the same
ground navigation as the cow. The base movement attributes in
`world/living_attr_table.calx` are 0.25, f64(0.23f32), and 0.25.
The old Java owner admitted the exact path lifetime for cow and
mooshroom alone, even though its stock evaluator already supported
these three ordinary body dimensions. It lost the next-node advance
and timeout clock on the other species' reduced selector turns.

The existing stock adult pig, sheep and chicken Tempt controllers now
consume the real held native reach-one grounded search, preserve the
unfinished route when the target block is unchanged, run the path
cursor every actual turn, and carry their own native movement speed
register into the watchdog. STOP within 2.5 blocks still leaves no
remaining path; rebuilding uses the retained navigation clocks.
Only the existing ordinary held, dry, unmounted and attribute-free
body can enter this source-owner cut from its first constructor turn.
A rider/jockey/saddle, foreign equipment or modified attributes cannot
take this route. Changed holder identity or block version still
withdraws the private exact owner without restarting partial clocks.
No new dynamic path recomputation, chunk demand, player, entity, or
cross-region authority is introduced.

## evidence

Pinned compiler `d41d6e119a66983359184bdde464281da7c4debb`, x86-64-v3;
source hashes:

* `world/navigation.calx`: 7dc0ecabc381ac0c6cb25e4f4930d71d10e14071c965558d6d35e0fb38c618c0
* `world/mob.calx`: 0831628a5cc15f168f4812786a2e44f84d8f9f39002ff863c2828a7a705d9cef
* `world/living_attr_table.calx`: a4f397459cd5cb74ef3bf49279abf05d25c42e7741b9873a8b7025ffda32f37e

`StockGroundTemptChaseOwnerTest` reads its input coordinates from the
prior real flushed Anvil entity, asserts the current live body, runs
the actual food/stick-player observation and resident tick, then
checks native route ID, target, node cursor, remaining nodes, timeout
countdown, stuck/done, f32 speed/tolerance and wanted point. The
native fixture invokes actual `Navigation.move_to_entity`,
`Navigation.stop`, and `Navigation.tick` over the preceding
physical observations, not over the Java path. All **248 rows** across
four 62-turn traces match the native executable literally (food pig,
stick pig with a three-high held stone wall detour, sheep, chicken).
There are 110 explicit movement requests, 14 stop-near requests, and
124 reduced turns. Four actual cold entity reopens retain the body
with no transient path saved. Three nonstandard movement attribute
controls and three in-world cobweb withdrawal/restore controls remain
out of the exact owner; held ticket demand is unchanged.

Reference TSV SHA-256
`729796cbe579df7a042da1562cf0d14c4812ef6917ca9a9c82f9755a018fee0a`.
Regeneration: copy
`java/tools/reference/stock_ground_tempt_chase_fixture.calx` to the
pinned native checkout's `src/test/` with the same filename; compile
with the pinned compiler, and provide the first seven space-separated
columns (observations, not expected path output) of Java's
`StockGroundTemptChaseOwnerTest trace` stdout as the input file.
The fixture emits the complete TSV. Compare literal bytes.

This is native navigation lifetime at the actual body observations.
The existing Java locomotion, body random stream, and unrelated
goals are not claimed exact by this witness. No new species, new
body shape, dynamic recomputation, or full-server parity claim.
