# held selected crop source owner

Pinned native Calx 0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0.
The already-ported `grow_crop`, `grow_stem`, `grow_pitcher`,
`growth_speed` family was previously invoked through a generic
`world.state(...).orElse(0)` scalar adapter. That preserved the
local algorithm but did not publish the actual shared native
four-slot FULL read receipt of the selected stock source.

The existing stock-world binding now selects a single coherent
held crop/stem/lower-pitcher owner. It evaluates the existing
native crop kernel using the exact held 3x3 fertility/axis/corner
read ordering and native F32 growth bound, recording the
`Level.spawn_state` -> `collision_state` FULL(true) sequence.
Native raw brightness uses sky then block light without adding
a FULL request. The candidate carries the real level legacy RNG
state, including any retained Gaussian value, and commits the
bounded draws only after the currently held FULL generations are
accepted and the existing edit preflight succeeds. Fruit then stem
and lower pitcher then upper continue through the existing ordinary
world writer, including its existing flags and nested publication.
No new permission, plugin callback, holder loading, player input,
or world persistence path is introduced. The receipt covers growth
source reads before the first setter, not a generalized native
neighbor-update/read or plugin guard implementation.

No-read branch, unsupported source, incomplete neighborhood,
non-stock random or other adapter leaves the prior scalar path
untouched. Missing held terrain cannot become a new source read
or do a speculative draw/write. Existing actual selected weather
owner remains sequential: no new random-tick eligibility, detached
worker, or external authority.

The tiny native `stock_crop_held_owner.calx` fixture is a source
projection. It uses actual native `ChunkReads` and `LegacyRandom`,
native BlockRandom position formula and precipitation order, and
the exact crop growth/crowding/chance prefix. Its independent seeds
select the actual x=15,z=15 four-column seam. It does not execute a
complete native Level, terrain writer, or worker. The earlier
`stock-crop-growth-native.tsv.gz` corpus executes the extracted
native crop/stem/pitcher growth and setter source with the pinned
official registry. Both sources remain separate.

`StockCropHeldOwnerTest` verifies 32 actual normal weather-selected
turns against the native projection, all eight families, 16
positive changes and 22 ordered physical publications including
four real cross-column fruit pairs and two pitcher pairs; 100
native ordered rank33 UNKNOWN receipt rows and actual expiration;
608 physical cold Anvil seam cells. Only the center column ticks;
four already-positive FULL columns are read. A separate real
missing south-east holder rejects the candidate without RNG/cache
change or terrain acquisition. The native projection SHA-256 is
`bd5c63ab9c56d542b75aa958edc8f42e606f9b63bb6261ec137a1409138510ea`.

Previous regression suites pass: 12,288 exact growth-speed/bound
results and 157,536 raw native read positions, 1,728 native selected
growth decisions including 68 two-cell outcomes, the 62 local
physical selected turns and the 18 undarkened light cases. This is
scoped selected held-source parity, not whole random weather,
region scheduling or performance parity.
