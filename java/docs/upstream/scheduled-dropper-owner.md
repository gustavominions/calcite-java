# Scheduled ordinary dropper insertion

Calx `0a957126`: `world/block_updates.calx` scheduled dispenser class,
`world/dispenser.calx` (`dispense_from`, reservoir slot choice,
`insert_into_container`, silent `StoppingFailure`, `store_slots`), and
`world/hopper.calx` (`crafter_puts`, `move_stack`). The existing ordinary
stock scheduled block owner now handles a nonempty dropper only after its
tick has already been admitted (including durable pending ticks and an
item arriving after the existing empty rising edge). No new rising-edge
admission is introduced.

The actual source and one ordinary dry single chest or closed barrel must
be canonical resolved scalar stock rows, unique, idle, on a current
same-column FULL block-ready body. All horizontal comparator observation
cells for both must be held in that same column and no output comparator
may observe an intermediate write. Stock ordinary recipe/row binding,
untaped whole-level owner and its `StockLevelRandom` are required. The
existing native ascending nonempty-slot reservoir draws retain the bound
one draw, and the destination's first acceptable slot receives exactly
one item. Full present destinations stop silently, retaining all items.
The canonical projection is checked again before the actual two-row
physical save. Only after that receipt does the level owner accept the
detached trial's random state; a failed save leaves the live random and
physical rows unchanged. Ordinary analog notifications remain after the
committed destination and source, with comparator-visible cases excluded.

Missing target, paired/open/unsupported/comparator-visible containers,
unpackable loot, unknown stacks, custom/taped/managed owners, nonempty
rising edges, dispenser behavior, ejection and projectile paths remain
outside this owner.

## Evidence

`java/tools/native-witnesses/scheduled_dropper_witness.calx` uses the
pinned native actual `Level.run_block_ticks` and real stock registry and
loot owner. The 48 actual scheduled turns cover signed coordinates, chest
and barrel, all six facings, single and multi-slot choices, merge capacity
and non-stack-64 items. There are 36 successful insertions and 12 full
silent stops, with no native drop, sound or animation. Fixture SHA256:
`779cfc61d1272aa7b978efdbb615935304bd0bef23f016c4c5081235cfc73bcb`.

`StockScheduledDropperTest` installs 48 actual saved scheduled-tick NBT
rows and runs the real Java scheduled block phase against physical Anvil
storage. Native source/destination ordered slot rows and terminal level
RNG match all 48; 36 changed pairs commit together, 48 independent
physical readbacks match, and 12 fresh FULL cold admissions reopen the
actual result. Four controls (absent target, comparator-visible, nonempty
rising edge and injected physical write failure) retain the original rows
and consume no scope-external RNG. No whole dispenser or plugin claim.
