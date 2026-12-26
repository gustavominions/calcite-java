# stock chicken's sequenced egg and ambient sound

Source: Calx `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`, `world.mob`:
`base_tick_end`, `chicken_step`, `egg`, `laid_after`;
`world.living::play`, `world.item_entity::{made,new}`,
`server.network::{shown_laid,play_item_sound}`.
The positive unmodified 26.4.1 gift table
`data/minecraft/loot_table/gameplay/chicken_lay.json` has SHA-256
`cca968bac025ed5b264a2a4bfd597f76e4ad9c353c83b4bdeeb9605dcddbea61`
 Each of the three stock variant conditions
selects exactly one item, with one roll. Custom/changed gift tables are
not covered.

The previous explicitly seeded and continuously witnessed, dry, isolated,
healthy, adult NoAI body lane abandoned its baseTick ambient RNG permanently
at the first egg due tick. That skipped the native ambient draw before the
egg pitch and next lay timer. Enable that same lane's admitted stock variant
when the positive timer reaches one, and use its already bound shared level
positional sound sink for the later pitch. The existing per-resident
tracker sound remains the fallback for all unproved/legacy turns.
Silent hens consume the pitch draws but publish no sound. The successful
stock item drop remains the real item owner, with the native constructor
motion and a separate body RNG; no extra body draw is made for the item.
A failed owner admission is not an empty gift-table result.

The reproducible isolated Calx reference extracts the actual ambient and
lay methods and uses the native LegacyRandom with the existing constructor
and fixed-seed orders, plus the exact ItemEntity constructor draw formula
for the new egg. The level fixture supplies the deterministic stock gift
table's item. This is a bounded native-source trace, not a full native
server/loot-engine run.

`ResidentEggAmbientTest`: 1,440 raw body RNG ticks, 12 exact positional
sound packets (two turns contain ambient then egg), six separate native
egg constructor traces and real Anvil reopens, three stock variants,
two voice variants, silent bodies and two default controls.
The old owner fails the first due-tick native RNG comparison, not merely a
new diagnostic. No existing ambient golden is changed.

This does not claim the native level gift random-sequence creation/advance,
empty/custom/plugin loot, or the subsequent `ENTITY_PLACE` game event
is ported. A body which encounters an unproved turn does not resume the
seeded ambient clock. Production's existing seed-provenance and sound-sink
binding gates are unchanged.
