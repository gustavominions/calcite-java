# Resolved ordinary precipitation source

Calx `0a957126`: `server/level.calx`, `Level.precipitate_resolved`,
`world/precipitation.calx`. The existing stock weather caller resolves
`MOTION_BLOCKING` and the block-local biome on the same current published
FULL body. An installed dry uniform template can supply the exact constant
height and biome; otherwise both are obtained from the actual live or saved
body. A materialized holder stays live even after exact block restoration.
Current FULL publication is revalidated before admitting the existing
FULL/BIOMES read receipt; the read plan retains its stamp checks.

Native warm-clear returns without the redundant block state query. A warm
wet call likewise skips the impossible freeze read, but goes through the
unchanged precipitation effect owner. Cold water, exposed-neighbor reads,
first snow layer, cauldron fill, saved feedback, and the rain callback keep
their original order and RNG. Unknown body/biome or missing admission takes
the existing scalar path. No new actor moves, higher snow, authority, block
admission, terrain loan, or independent holder request. Worker-region,
private-managed and taped paths remain unchanged.

## Exact native and physical evidence

`java/tools/native-witnesses/precipitation_resolved_witness.calx` builds and
runs the actual pinned native `Level.precipitate` and
`Level.precipitate_resolved`, with the original stock registry, biome
temperatures and native FlatWorld, saved and live chunks. It compares both
native methods' ordered FULL/BIOMES slots, pending reads, affected states
and terminal level RNG for 126 turns covering signed holders, plains,
snowy plains, desert, clear and rain, and positive cauldron draws. TSV SHA256:
`dfef24d137c698985d884d07d6d094dcfd93e489f5c547bd575d8770ed942565`.

`StockPrecipitationResolvedTest` replays all rows using nine physically
generated/saved Anvil columns (flat, previously saved and edited live).
The 126 source turns include 36 confirmed flat receipts, 42 warm-clear
early exits, 19 physical state-changing turns and eight fill callbacks
after the actual committed save. All exact initial/terminal state and RNG
rows, ordered read receipt slots, 126 independently cold-reopened cells,
unheld refusal, and real edit/restore sticky materialization pass. Existing
`StockPrecipitationOwnerTest`, `StockPrecipitationVibrationTest` and
`StockFlatHolderReceiptTest` pass on the current overlay as well.

Only the existing ordinary resolved surface/biome source is ported here;
no wider region/weather transaction or higher-snow movement parity and no
unmeasured elapsed-time claim.
