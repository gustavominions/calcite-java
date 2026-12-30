# Ordinary stock shears block-use owner

Pinned Calx `0a957126`: `server/network.calx::{shears_on,carve_pumpkin,spilled_item,hand_over}` (CAL-434, CAL-465), `world/block_use.calx::PumpkinBlock`, and `world/golem_building.calx::{try_spawn_golem_with_notice,find,matches}`. The actual existing ordinary vanilla-only stock ingress now reaches the four authored GrowingPlantHeadBlock families, including both cave-vine berry variants, and a proved ordinary pumpkin carve. Main/offhand and existing reach, visible, spawn protection, spectator/adventure, sneaking, held tool and nonbreaking durability conditions remain intact; no supplied/custom component, arbitrary loot or new entity source is accepted.

Native plant head age<25 becomes exactly its age25 state, preserving
berries and stock fluid state. Existing reachable support and true head
geometry are checked. Sound `block.growing_plant.crop` excludes the current
player, then flags3 state publication and source-bearing BLOCK_CHANGE,
then ordinary wear/stat. A berry-bearing cave vine remains on the existing
berry block-interaction path when that wins; the crop path is only the
actual selected item use. General growth/neighbor and water scheduler
parity is not newly claimed.

Pumpkin carving is a block-with-item action (not a sneaking/air generic
item action). A horizontal click faces that direction; vertical clicks
face opposite native `Direction.fromYRot`, including signed/half-turn
boundaries. Before physical change, the exact held 7x7x7 native pattern
search extent is known, and a compiled set of the native snow/iron/copper
golem predicates with all rotated orientations proves there is **no**
matching build after this one virtual carved state. Any matching build
or unknown held cell refuses; no golem is created, no other pumpkin or
structure is changed. Predicate deduplication does not alter that negative
proof. This is explicitly not an implementation of native golem creation.

The authentic fixed `carve/pumpkin` root named sequence is borrowed and
returns four pumpkin seeds; two native level doubles give the exact
asymmetric horizontal spill motion. Native `Dropped.Spilled` constructs
`ItemEntity.new` (UUID/bob/yaw and two private motion doubles), then
replaces motion and retains zero pickup delay. It does not consult
blockDrops: creative and survival both make the seed item with the same
actual constructor owner. The definitive terrain receipt spills and plays
the registered all-player `block.pumpkin.carve` before flags11 outward
state, then source-bearing SHEAR, item-used stat and ordinary wear. Source
item sidecar, regular item tracker and current terrain/player checkpoints
remain the existing owners; no additional cross-file crash atomicity,
immediate requester pairing, custom source or full trigger-sequence parity
is claimed. Active bee release/hive or brushable archaeology, terminal
shears breaks and golem construction remain independent gaps.

`StockShearsBlockOwnerTest` compares 135 native growing-head/body decisions
(125 positive), 144 actual native rotated `try_spawn_golem_with_notice`
source fixtures (84 no-build, 60 possible builds refused), 12 native
clicked-face/yaw decisions. Actual stock factory/ingress handles 15 plant
head and 12 pumpkin packets, exact 27 native registered sound bodies,
12 authentic spilled item bodies and both native level/private RNG streams
(six actual blockDrops=false), two distinct held source-bearing saved
BLOCK_CHANGE and SHEAR receivers, cold 27 changed block states, shears
wear/stat and named sequence. Six ingress refusal controls include actual
positive copper golem geometry without construction and mature head. The
native fixture's GuardLevel records hypothetical source builds solely to
prove refusal, not a real native Network or gameplay golem. No official
client/full-server claim.
