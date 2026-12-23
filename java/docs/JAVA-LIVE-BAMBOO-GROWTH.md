# live bamboo growth

Native source: `src/world/random_ticks.calx` (CAL-380 and CAL-381),
`BambooSaplingBlock.randomTick`, `grow_bamboo` and `bamboo_grows`. Stock
neighbor behavior follows the shape/survival rules for bamboo in
`src/worldgen` and the scheduled stalk check in `src/world/block_updates.calx`.

The live stock owner uses the original draw bounds, stage-zero condition,
raw (undarkened) light, height cap, lower-leaf writes before the new stalk,
and exact stage 11/15 draw behavior. Shape updates turn a supported sapling
into default bamboo and thicken its connected stalk when the new top grows.
The stock support set is expanded from the pinned server jar, including
suspicious sand/gravel, bamboo, substrate and moss tags.

The physical Anvil test checks grow/no-grow receipts, RNG consumption,
leaves, thickness cascade and flags 3 (growth) / 2 (shape). This makes no
claim about custom tags, plugin guards, complete drop parity or tree growth.
