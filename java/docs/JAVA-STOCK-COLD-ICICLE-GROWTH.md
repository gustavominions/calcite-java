# Ordinary cold icicle growth

Pinned native source `0a957126` and compiler
`d41d6e119a66983359184bdde464281da7c4debb`:
`world/speleothem.calx`'s `icicle_random`, `grow_icicle`, `find_tip`,
`tip_grows` and `grow_to`, and `worldgen/shapes.calx`'s actual
`speleothem_updated`. The growth gate is strictly below
`0.011377778f32`. A valid dry downward tip beneath packed ice can
grow into air; the native `next_int_below(1)` still consumes a draw,
including the opposite-tip no-merge case. The tip scan is bounded at
four, so an admitted five-block column consumes only the gate and
stops. Stone-rooted and cold continuation ticks also consume their one
native gate without growth.

Java binds the existing ordinary stock random-tick owner only in the
verified vanilla Overworld (no custom pack/world or recorded replay
extension). The cold local source checks the actual held dry canonical
chain, no pending block tick, stable publication, air shell, supported
packed-ice ceiling, and positive block-light and magma exclusion.
The official stock `minecraft:melts_icicle_above` tag contains only
magma_block; no custom tag binding is claimed. Unknown, hot/melting,
falling, waterlogged, mixed speleothem or dynamic geometry paths remain
outside this owner.

A positive growth retains all authored old properties including
attached/root state, creates the native default unattached dry tip
and projects the exact native thickness change from tip upward. The
complete single-column edit is checked and persisted together. Its
actual publications are new tip with native flags 3, then the changed
old thickness states toward the root with flags 2. No player, network,
inventory, loot or falling-body authority is introduced.

Native fixture: `java/tools/reference/reproduce_stock_cold_icicle.py`
checks both pinned source SHA-256s and materializes the original
growth and shape function bodies in a small local held-world adapter.
The adapter uses actual Calx Facts, authored stock tags and LegacyRandom;
unsupported hot/falling/wet/scheduled branches deliberately fail.
This is a native **local source** witness, not a full native Level or
native broadcast claim.

The 30 native rows in
`java/src/test/resources/calcite/runtime/stock-cold-icicle-native.tsv`
(SHA-256 `9ec44f6cfa48f3c5d27e6a7da9474e42fd4147bcbec88e34e7c93955a3122386`)
match the real Java ordinary random tick, exact raw RNG seed, all
cold shape states and ordered publications. Five positive growths
produced 13 creation/thickness receipts; twenty-five known no-change
cases include the failed gate, stone/root refusal, opposite tip,
non-start and max length. All 210 held column-state cells and their
ceilings reopen from physical Anvil. Two separate hot/falling and wet
controls leave their actual state and random stream untouched, without
spawning drops or residents. The previously ported dry pointed
dripstone transfer owner remains separate.
