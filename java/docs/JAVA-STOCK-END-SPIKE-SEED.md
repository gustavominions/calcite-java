# stock End spike layouts, owned by generation seed

Calx `worldgen.end.level_spikes` and `spike_tops` use the dimension
generator's own seed (CAL-3259's `seed_of`). The Java stock feature
already used its region's seed, but rebuilt and scanned all ten spikes
on every invocation, including the ordinary chunks with no spike.
The native layout is now a typed ordered value, with a signed chunk
index. Each compiled feature has at most one immutable derived stock
seed/layout entry, published together; an explicit feature uses its
own list in original order. No world, placement RNG, block, entity,
or chunk result is cached. Changing the seed cannot reuse another
seed's layout. Native `spike_tops` is now represented alongside the
ordinary stock layout, not a live crystal census or dragon-fight owner.

## Source and physical proof

`tools/reference/reproduce-stock-end-spike-seed.sh` independently
compiles the exact pinned native `level_spikes` and `spike_tops` source
fragments with their original random and Java math dependencies.
Compiler d41d6e119a66983359184bdde464281da7c4debb; 80 ordered rows from
8 seeds including both signed i64 extremes, fixture SHA-256
`c6d11f22ad23a7e7df88ccdf700c54c8e4dedfa5d314b2c1428dbadc158ea8e7`.
The same Java authored feature is exercised in seed order 5,12,5;
both signed chunk lookup and placement RNG tail remain exact, and the
off-spike chunk draws nothing.

`StockEndSpikeSeedTest` invokes the actual separate stock End
generators over chunk (2,0), completes their FULL cohorts, persists
the terrain and entity sidecars to physical Anvil files and cold reads:

| Seed | height | radius | FULL bytes | crystal sidecar bytes |
|---:|---:|---:|---:|---:|
| 5 | 85 | 3 | 21938 | 318 |
| 12 | 79 | 2 | 21278 | 318 |

Every cold image is byte-identical to its own written image. Old/new
Java builds (original 213a506's unchanged End feature, and this candidate)
produce identical raw FULL hashes and generated crystal hashes with
only nondeterministic fresh UUID removed, in separate classloaders of
the same JVM. This controls JDK immutable-map order randomization:
raw FULL order across separate JVM launches is not asserted identical.
The measured FULL hashes were `76e0b72acb5ca795a56222db4179da2277b67928717a2cdfd4a3a045e515db98`
and `9aaaf7cb4073506ee1fef34c0cfc9fde14b91eb97c3b956beffb414f46c4c865`.
Generated entity hashes without UUID were
`27abd2202ab90b9e7772e46013b5462f25c2b0c9ca3729c54b7547fa63794d4a` and
`999c385772431e9faff5ff681632439c85392db39489dfb9b5ce2e6d798eec17`.
Original three EndDecorationTest pinned reference hashes pass unchanged.

## Scoped performance

Six fresh JDK21 forks on CPU7, ABBAAB; 20,000 warm-up and 100,000 actual
authored `end_spike` feature calls in the same known off-spike chunk.
The pre-existing placed-feature entry point is measured, not a synthetic
map lookup. Region preparation excluded; every accepted empty placement
leaves the RNG unchanged.

| Fork | variant | wall ms | thread CPU ms | bytes allocated |
|---|---|---:|---:|---:|
| 1 | old | 95.046 | 39.231 | 45602312 |
| 2 | new | 4.693 | 2.764 | 2400152 |
| 3 | new | 26.113 | 8.636 | 4862808 |
| 4 | old | 86.743 | 32.038 | 46430664 |
| 5 | old | 138.979 | 56.420 | 44899856 |
| 6 | new | 15.834 | 8.152 | 3271864 |

Medians: 6.00x wall, 4.81x thread CPU, 92.83% less allocation for
the off-spike feature path. All three new forks beat all old forks.
This is not overall End generation, whole-server, or Java-vs-Calx TPS.
Use `StockEndSpikeSeedTest bench` against the two builds; compile
`tools/bench-end-spike-seed/PhysicalPair.java` separately and give it
both complete classpaths to reproduce the physical old/new comparison.
The fixture requires pinned feature, surface and carver asset exports.

No live End fight, crystal roster, managed PREGEN sidecar admission,
plugin world API, or full #1828 closure is added.
