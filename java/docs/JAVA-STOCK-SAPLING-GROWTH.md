# stock sapling random growth

The ordinary vanilla realm now binds sapling random ticks, previously
missing from `LiveRandomBlockTicks`. Native `RandomTicks.block_tick` keeps
two distinct paths: nine ordinary saplings read raw brightness above,
with sky darkening, before the one-in-seven draw; standing mangrove
propagules take that draw without a light test. Hanging propagules retain
their existing deterministic age growth. The new stage transition changes
only the same pinned stock block's `stage=0` to `stage=1` (all age and
waterlogged properties retained). Native `advance_tree` uses flags 260:
a real durable state change and shape handling, no client block-state
broadcast. That flag is admitted only through the exact sapling transition,
not by widening generic block placement flags.

Stage-one dark/pale oak also has an exact isolated no-tree path. When
the known held quadrants contain no matching 2x2 and the full nearby
read area exists, the one-in-seven attempt takes the native one-entry
mega-list draw. Neither grower has a single-tree feature; it cannot place
a tree in this case. Unheld reads and potentially placeable mature tree
features still have no new owner here. Positive mature tree placement
requires the native live configured-feature region path (including
818-flag removal, rollback, ordered shape and entities/ticks), distinct
from detached worldgen. No feature/demand, custom-realm, player/remote,
plugin or growth-permission policy is changed.

`reproduce-stock-sapling-growth.py` runs the source-pinned Calx
SAPLING/PROPAGULE dispatcher, native `advance_tree`, `grow_tree`,
weighted picker, two-by-two and flower checks against a fail-fast isolated
stage fixture, with the actual pinned legacy RNG. The compiled native
fixture's 1,792 rows are committed as a TSV
(SHA-256 7e144fe3525a2937f5ba31bd7a3aec678a9b9f15156a405244f2f6cc814786d9).
It covers both light sources, darkening, hanging/standing, miss/success,
the no-single-tree cases and exact level random state after each cut.
`StockSaplingGrowthOwnerTest` runs all native rows through the live
Java random tick/physical save and shape-notice owner, with 366 checked
writes (110 new stage-260), 256 mature no-tree cases and the complete
standing mangrove age/water stage projection. Four additional
`TicketedStockSimulation` turns run the independent actual random
position selector and produce the matching stage and level cursor.
Physical Anvil reads verify the written palette, including cold reopen.
The fixture does not execute full native Level/feature generation and
does not establish whole server parity.
