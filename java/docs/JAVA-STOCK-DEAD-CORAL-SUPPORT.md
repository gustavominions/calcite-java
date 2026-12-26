# Stock dead coral support shape

Pinned Calx `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`:
`src/worldgen/shapes.calx` SHAPE_BASE_CORAL_PLANT and
SHAPE_BASE_CORAL_WALL_FAN; `src/worldgen/survive.calx`
SURVIVE_BASE_CORAL_PLANT and SURVIVE_WALL_ATTACHED_STURDY.

A dead coral plant/fan checks the full sturdy upper face of its below
support only on a DOWN shape notification. A wall fan checks the full
sturdy face in its facing direction only when the opposite direction is
notified. Native schedules contained water before the survival decision.
The actual stock Java shape path now does the same, retains unknown
supports conservatively, and uses existing natural removal and water
restoration. It does not modify living coral, death timers, placement,
or unsupported dynamic geometry.

The independently compiled source-extraction fixture
`tools/reference/reproduce-stock-dead-coral.sh` compares the exact native
branches with explicit mock static sturdy inputs: 360 rows SHA-256
`f6327f0c8c2977882b6f03f6db11a8b52f4d51b0dc27bc90170ec864b2321083`.
Generated class arrays identify 15 owners, comprising 60 stock states
(owner rows SHA-256
`1736fe5e7b9bab32644e8c10e8642a4ff337fb0e7b4f98845b247ee32026d68d`).
The fixture is not a claim of full native-server execution.

`StockDeadCoralSupportOwnerTest` exercises the real saved stock world
factory, held ticking chunks, shape edits, level break events, fluid
schedules, natural loot suppression, and cold physical Anvil reopen.
