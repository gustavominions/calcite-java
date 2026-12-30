# stock ordinary ground animal path creation

Pinned upstream 0a957126, #1785. Native GroundPathNavigation.createPath
normalizes the goal surface, checks its grounded update gate, uses the
ordinary stock follow/required length (16) and 256 visited-node bound,
then invokes the walking evaluator. A path reaches one block of the
target, or retains its nearest partial result. The existing Java
moveTo(entity) goal owner already honors the surface/current-holder and
request/reuse gates; its simplified synchronous search had a 32-block,
512-visit limit and inferred neighbors via canStand.

For ordinary active stock farm animals with no unproved body attributes,
the actual owned entity-target request now calls the native walking
evaluator and weighted path finder over the current held neutral block
states (air, stone, ordinary grass and dirt). The path start is the
native grounded floor(y + 0.5), or the first viable corner of its actual
body. The native cell classes, floor levels, corner tests, stepped
ascent, fall range, cardinal/diagonal order and heap semantics are
preserved. A missing holder or unsupported block state refuses this
private exact route; all other existing paths keep their previous
owner. No demand, new entity admission, movement permission, plugin
path override or hidden target is introduced.

The executable java/tools/reference/stock_ground_animal_path_fixture.calx
uses the real native Navigation.create_path and WalkNodeEvaluator, not a
synthetic graph. 120 native path rows span twelve scenes, two signed
positions, four stock farm body dimensions plus a taller walking-control
dimension, stone/grass/dirt surfaces, a step, high and wide walls,
walkable and too-deep pits, low clearance, enclosure, out-of-range
target, corner start and a goal projected onto a raised surface.
Their SHA-256 is
85309bf9e3b588ad8fccce2a65c151bc52782dd270e6dc1668ca7c949ab00979.

StockGroundAnimalPathOwnerTest compares fresh and cold read-only
physical Anvil terrain: 240 searches and 1,624 ordered node records,
including exact kind, raw float malus, closed flag, walked, weighted
cost, resolved target/reached/remaining distance. The source ground
search draws no body RNG. Each search leaves held terrain bytes and
ticket demand unchanged once startup light handoffs settle. Unknown
cobweb geometry and a missing target holder refuse without obtaining
a new ticket. On the wide three-block wall, the prior simplified
search ends at (14,64,7) while the native partial path correctly ends
at (13,64,9). A real wheat-holding player now makes the existing stock
cow's actual temptation goal consume that native ordered detour; its
Anvil body is flushed and cold-reopened, with no invented saved path.

This is real native path creation in the existing stock selector
owner. Continuous path following, exact MoveControl/locomotion,
dynamic path recomputation/stuck timers, non-neutral terrain, flying,
swimming, custom path callbacks and whole-server playability are not
claimed.
