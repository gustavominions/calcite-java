# stock bell redstone ring slice

Source owners: `src/world/block_updates.calx` BellBlock neighbor branch (CAL-124, CAL-698),
`src/server/level.calx` block event, BellBlock trigger and hit queue (CAL-1072),
`src/world/entities.calx` hit_bell / forget_bell / tick_bell (CAL-394, CAL-1384).
Ordinary uniquely held canonical saved bells respond to actual neighboring power: rising queues
event (1, facing), registered block.bell.use at 2.0/1.0 and source-less BLOCK_CHANGE,
then flags3; falling only flags3. Every rising hit resets transient shake even if the event key
is coalesced. The existing ticking-column/position-effect publication path emits the bell's
block packet; no audience expansion. The real saved row iteration advances shake to 50 and
expires it, and removal/unload forgets it. Ring state is not persisted, so cold opens retain
the powered block and passive row but not the old ring.

The existing one ordinary isolated same-column saved sensor admission can receive the scoped
source-less BLOCK_CHANGE selector in the same physical terrain write as the powered block.
Java follows the existing durable-first callback boundary: if that write is refused, no
ring/sound/packet/state publication occurs; retry carries the original feedback exactly once.
No newly writable chunks, receivers or unknown rows are admitted. The checked listener
receives frequency 11 with six travel ticks / power 4 at the fixture's six-block distance
and normal 30 active / 10 cooldown timing.

StockBellRingOwnerTest exercises real Anvil CAS writes, existing saved-row tick loop, actual
neighbor notices, coalesced wire block events and registered sound packet decoding, rerings,
transient expiry, an opaque row refusal and two cold opens; it is a source-derived fixture,
not a native server executable comparison. The prior shape fixture supplies real independent
power to its powered variants so the native falling behavior cannot invalidate that test.

Out of scope: manual or projectile rings, hearing/nearby entity memory, villager reactions,
raider resonance/glow, other-vibration or multi-column receivers, complete cross-family
block-event ordering, official client acceptance. No claim of complete BellBlock or #1753.
