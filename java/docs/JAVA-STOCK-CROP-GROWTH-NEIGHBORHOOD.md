# stock crop growth neighborhood

The native shared `CropBlock.getGrowthSpeed` in pinned
`src/world/random_ticks.calx` now has one local Java owner for wheat,
carrot, potato, beetroot, torchflower crop, pumpkin/melon stems and
pitcher crops. The exact native fertility calculation uses the stock
`grows_crops` tag (farmland only), moist/dry values 3/1, the native
x-then-z accumulation order, axis short-circuit reads and
north-west, north-east, south-east, south-west corner short-circuit
reads. Previously the stem/pitcher kernel read every corner in a
different order, even when the two axes were already present. The crop
kernel duplicated the same calculation.

The merged kernel retains f32 division/bound and the existing
brightness/age gates. The precomputed stock state-ID fertility, stage,
stem/fruit and pitcher maps eliminate command-state text parsing,
per-tick property decoding and boxed moisture lookups. The fruit soil
tag projection is unchanged. Existing world access, edit flags, crop
selection, light sources and saved terrain publication remain the same.
No new feature placement, water behavior, user interaction, or
authority is added.

`reproduce-stock-crop-growth.py` compiles the exact pinned native
`growth_speed`, `growth_bound`, `grow_crop`, `grow_stem`,
`grow_pitcher` and raw brightness source with the official registry in
a local synthetic plot. The source runs with ordinary successful local
setters; it is not a complete native server simulation. The sealed
`stock-crop-growth-native.tsv.gz` has raw SHA-256
`284dfe7c43c8ab63c6f44573ffaa20e6e498bbb6d2236976281fdfdf70391366`.

The Java native corpus verifies 12,288 exact f32 speed/bound results
(8 plant classes, six soil patterns, all 256 same-crop neighborhood
masks), 157,536 ordered native reads, and 1,728 exact native selected
state/RNG decisions: 330 changed decisions, 398 ordered writes, 38
positive fruit pairs and 30 positive pitcher pairs.

`StockCropPhysicalOwnerTest` executes 62 actual selected local
`LiveRandomBlockTicks` turns through held FULL Anvil columns with the
same native states, soil, crowding, light and RNG. It verifies 34
changed turns, 40 ordered physical writes, including two fruit pairs
and four pitcher pairs, and authentic cold reopen of all checked
cells. No server-wide performance claim is made.
