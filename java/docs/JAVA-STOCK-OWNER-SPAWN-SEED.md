# Physical stock generator seed ownership (CAL-3259 / #1828)

Original Calcite `bdaf2b5b`, current source
`0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`,
`src/server/network.calx` (`seed_of`, initial animal generation)
selects the current dimension's generator seed before deriving each
chunk's decoration seed and separate worldgen-region random.
`src/world/natural.calx` (`spawn_for_generation`) checks the first
creature probability draw before entering a pack creation loop.

The current Java storage owner already captures the exact generator
settings of its exclusive save. Its stock empty-initial-mob proof is
conservative: a first draw >=0.1 does not permit a stock creature
pack; a draw below 0.1 is refused rather than pretending the full
native animal generation path exists. This also avoids re-running an
already-completed SPAWN stage.

`StockOwnerSpawnSeedTest` audits that real owner rather than adding
a disconnected random predicate. The native fixture is compiled
from the pinned original four RNG/string source blobs, with the
native decoration seed call and initial first draw. It compares 256
seed/position/decoration-seed/draw-bit/empty-proof rows for four
seeds. SHA-256:
`5b6bdb2d92603d93b3182acd475cdcb71eebaa09463e1c8d5c5cad2953027a1f`.
Reproduce with `tools/reference/reproduce-stock-owner-spawn-seed.sh`.

Two physically distinct exclusive stock normal-noise generator
owners are simultaneously open: seed 5 and seed 12, identical
saved LIGHT/SPAWN documents at five positions each. The two opposite
discriminating LIGHT positions are (-2,-3) (5 accepts, 12 refuses)
and (-4,-4) (12 accepts, 5 refuses). Both accept the native empty
draw at (0,0); the already-SPAWN controls still promote even where
that owner's initial draw was below 0.1. Ten actual read-only
storage border probes and interleaved FULL reads; eight byte-exact
physical promotions and two byte-identical refused source slots.
Both reject the other world's settings before admission. Cold
independent reopens verify the exact physical NBT and absence of
fabricated initial entity sidecars. No world generation job or new
entity is created.

No production code changes were needed for this audited stock
empty-proof route. This does not implement dynamic plugin worlds,
positive animal spawning, trial-spawner generation, slime owner,
End fight behavior, or native diagnostic seed redaction. #1828
remains partial and this is not a new plugin admission/ABI claim.
