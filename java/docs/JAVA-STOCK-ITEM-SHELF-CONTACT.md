# ordinary loose item shelf contact

Source base `2ef49a7c61461939e2e25f1bb54894f6a25eba93`, pinned native
`0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`, compiler
`ff3db0faa92327a95489169732761d34c24ce9a7`. Native actual
`Body.collide_move`, `restitute`, `emit_moved`, `bounce_on`,
`ItemEntity.blocks_act_last` and `Body.land`. `ShelfMushroomBlock`
can bounce an inert ordinary item; the stock table has eight
age/facing states, four partial boxes per state, support top 11/16,
restitution .75F and fall reduction .5F. The actual nonliving
restitution is .75F times .8F, retaining the move fraction/gravity
and drag. Unlike a living body, ItemEntity passes `plays=false` to
`moved_acts`: native BOUNCE is real, shelf bounce sound is not.

Generic Java movement already computes the physical shelf collision;
its receipt published BOUNCE/HIT_GROUND only for ordinary full or
slime support and omitted the shelf. The actual clipped item Move
now carries its shelf effect, exact state and restitution, consumed
in the real item turn, with no persistent support cache.
BOUNCE precedes speed/step reads and the positive HIT_GROUND post.
The shelf step has no slime speed multiplier. A prior real descending
move can retain its rest fall only while the same local partial shape
and swept path are revalidated. For 16 actual native landings the
body is at y=64.68769999980925, not at the top: `collide_move` sets
ground even when the clipped resolved squared displacement <=1e-7
does not update position. The positive supportless receipt requires
that actual exact clipped top and the real shelf immediately below.
Cold/standing proof checks the same small physical gap and real
lower support, never inferring a new body or holder.

Admission remains the already ordinary registered single item, exact
held stock shape, same column, actual inert backing block, no other
shelf or unowned inside/dynamic shape, no fluid/rain/receiver/player
or opaque nearby body. Ordinary rest items first use the incident
footprint shelf check, avoiding a new support sweep when no shelf is
there. Existing constructors, old slime receiver admission, lid/piston,
thrower and unrelated movement remain separate. No sound is synthesized.

## Native and physical evidence

`tools/reference/stock_item_shelf_contact_fixture.calx` uses actual
`ItemEntity.loaded`, `Entities.tick_next`, stock movement states and
real native body events. Eight age/facing orientations on their proper
stone backing, weak/strong/zero-distance and tiny rest cases, two
entity IDs/gravity modes, warm/cold image. Native executable SHA-256
`59aff7c25ebbbdb77b74425dee0831d21aa86cf147673126ba485281b08505c9`; native TSV SHA-256
`d53dfe0d5ff7b33158a851e77b87155673c6f60d92c601836848a23e5a4fc7a2`.

`StockItemShelfContactOwnerTest`: all 1,024 actual Java physical
entity frames equal native, 560 grounded, 208 BOUNCE and 192
HIT_GROUND in exact order, zero native sounds; compare raw six
position/velocity axes, fall distance, ground, age/pickup, body and
level RNG. 64 cold Anvil reopenings and a physical reread after each
flush; eight positive static-ground eligibility checks and 16
negative neighboring stone/empty-height checks. No holder growth.
Baseline loses both first-event posts with matching motion. Existing
16 actual receiver/control and 80 rest/stale-support plus all 768
slime contact physical regressions pass; no broader #1785 completeness
or performance claim.
