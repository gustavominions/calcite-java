# Stock hoe and shovel soil transformations

Pinned Calx `0a957126`, native `world/transformers.calx::transform_at` and
`server/network.calx::{transform_on,pop_from_face,make_drop}` (CAL-434).
The exact vanilla 26.4.1 authored hoe and shovel rules are used by the
existing `LiveBlockUseIngress`/`LiveBlockUpdates` ordinary owner. Hoe checks
`turns_into_farmland` and the three authored air blocks above, then coarse
dirt; its separate rooted dirt rule accepts all six clicked faces and does
not require air above. Shovel checks the six authored dirt-path types, air
above and refuses down. Main-hand blocking offhand/sneaking, offhand
selection, existing protected/visible/reach/adventure/cooldown gates,
nonbreaking ordinary damage-only stock tools, survival wear and creative
retention are unchanged. The generic block transformer component, supplied
or inline tables, terminal tool break continuation and arbitrary custom
packs are not admitted.

The same physical terrain editor commits flags11 before outward change;
its receipt runs the native fixed authored `till/rooted_dirt` loot and
clicked-face drop before wear and publication. The root named sequence is
actually borrowed even when the single positive loot leaf draws nothing;
exactly four level doubles are consumed in native x/y/z order even when
`block_drops=false`. A positive pop uses the already-held accessible entity
owner and shared independent constructor reservation, `ItemEntity.moving`
(no ordinary `new()` motion draws), pickup delay10 and native bob/yaw.
After publication the exact existing stock sound owner excludes the current
player and the existing verified source-bearing saved sensor receives
BLOCK_CHANGE at the final block. The existing ordinary item tracker and
sidecar flush remain the item publication/durability owner; this does not
claim a new cross-file crash-atomic terrain/player transaction, native
immediate requester item pairing, or full `ITEM_USED_ON_BLOCK` criterion
sequencing. General transform shape callbacks and terminal break remain
separate owners.

`StockSoilToolOwnerTest` compares the actual pinned native fixture's
`Transformers.read`/`transform_at` over 432 decisions (174 positive) and
6,048 material/hand checks. Native actual `roll_table`/`Seeds.take`/
`ItemEntity.moving` produce six clicked-face bodies, exact private and
level RNG states, authentic named sequence and native sound packets.
17 actual ordinary use-on-block packets are processed by the stock
production ingress, with 7 native misses and 5 additional untouched
permission/held-item controls. Six physical moving item compounds, the
native source-bearing listener, both player hand stats and wear, and the
actual terrain columns and named sequence survive cold Anvil/player save
reopen. Native oracle is a direct source-helper fixture, not a full
native Network or official-client assertion. The root/source boundaries
are unchanged.
