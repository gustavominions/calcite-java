# Ordinary copper door random weathering

Pinned native source `0a957126`, Calx compiler
`d41d6e119a66983359184bdde464281da7c4debb`.
The `COPPER_DOOR` branch of `world/random_ticks.calx` invokes the
ordinary `weather` method **only on the lower half**. An intact upper
half is a same-age copper neighbor in the exact radius-four Manhattan
iteration. The two f32 comparisons are strictly less-than, and a
younger neighbor aborts before the second draw. Copper properties are
projected by the pinned registry through each age. The terminal and
upper halves draw nothing.

The Java live random tick now admits the actual local intact,
supported, unpowered stock door pair. A successful lower weathering
sets both halves together in the standing held column's durable edit,
preserving facing, hinge, open and power. The lower flags-3 receipt and
shape-following upper flags-2 receipt are emitted in that order. The
existing native shape support and neutral power checks guard this
owner; mismatched halves, unsupported/missing terrain, powered or
actively powered geometry, waxed/terminal stages and block-entity
chest/statue mutations are not newly claimed. No tool interaction,
inventory, player, network or permissions are involved.

Native witness: `java/tools/reference/reproduce_stock_copper_door_weather.py`
checks the pinned source SHA-256s, then inserts the original native
`weather`, copper-door dispatch, and `SHAPE_DOOR` source bodies into
a local held-world adapter. It uses Calx's actual LegacyRandom,
Facts and copper age/state functions. This deliberately does not
compile the full native Level, whose unrelated SQLite API does not
match the pinned compiler. It is a native **local branch** witness,
not a native Level broadcast claim.

The 96 exact source rows in
`java/src/test/resources/calcite/runtime/stock-copper-door-weather-native.tsv`
(SHA-256 `e9ec52368013da7827c7f9dfd432d2e0366ed63b0fe96c9b22a0b587682bca3b`)
cover four orientations and open/hinge combinations, all four stages,
the early gate, second gate, same/older/younger neighbors, no-change
and upper/terminal zero-draw paths. The Java physical Anvil test
drives the real `LiveSimulationHooks.randomTick` entry: 24 positive
durable door pairs and 72 no-change rows, exact raw native RNG state
after both halves, actual lower then upper publications with flags
3/2, all 192 door-half states cold reopened, support/neighbors
retained and no loot.

Other copper families' single-state paths and existing copper-tool
pair behavior are unchanged.
