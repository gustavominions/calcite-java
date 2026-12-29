# stock ore section occupancy and pure column application

The detached Java ore owner follows the narrow stock paths in
native `worldgen/features.calx::ore_vein` at Calx `0a957126).
Only pure block/state/tag/always-true rules are admitted. After the
same radius draws, a pure rule set unable to match any of the three
stock air states can reject its empty vertical section band, or
tighten the candidate bounds to held sections with non-air states.
Geometry, floating-point calculation, sphere ordering and per-cell
decision order are otherwise unchanged.

For pure no-discard rules, each admitted fresh stock column is
resolved once. Its direct section-major application remembers the
previous exact input state's first matching target, including the
section-count delta, and commits the section occupancy count once
after processing the owned rows. Existing random/height/combined
rules, discard decisions, missing columns and shared, saved,
imposter, below-zero or custom-state ownership paths retain the
existing per-cell fallback. No additional write authority, saved
terrain access, or result cache is added.

`java/tools/native_stock_ore_columns.calx` executes the actual
native stock andesite, tuff, blackstone, and buried diamond configured
feature definitions, plus air-target and random-rule controls, against
dense, empty-band and all-air inputs with the prior fixed generation
heightmap and both legacy and xoroshiro RNG. The matching
`StockOreColumnsTest` invokes the actual detached Java ore owner.
Original Java, changed Java, and the pinned native transcript agree
on all 210 placements (87 successful), 9,312 raw block edits, every
section occupancy count (432 values), and subsequent RNG words:
all 152,424 bytes match, SHA-256
`6d990b3c0f5a7fe0bfaef71c0ee6d6f875897a5e5000304125e9f8931cb40575`.
Direct shared-read-only, imposter and above-zero writes also remain
fenced; the existing `OreVeinKernelTest` still passes.

The optional `--bench KIND COUNT` mode times 2,048 actual stock
andesite feature placements on the same deterministic held regions.
Fresh region construction and checksums are outside measured batches.
JDK21, CPU5 affinity, Xms256m/Xmx400m, three warmup and five measured
batches per fork, no profiler. Dense and empty profiles use three
fresh JVMs per version interleaved A/B/B/A/A/B; the partially solid
band control uses A/B/B/A.

| profile | original median | changed median | scoped speedup |
|---|---:|---:|---:|
| dense mixed stone | 75.7212 ms | 65.9376 ms | 1.15× |
| entirely empty candidate band | 66.4122 ms | 8.1770 ms | 8.12× |
| partially occupied band | 62.9914 ms | 38.8313 ms | 1.62× |

Original / changed fork medians, milliseconds:
dense [75.7212,89.1445,68.8439] / [37.0422,65.9376,69.8126];
empty band [66.4122,74.8368,57.7395] / [8.1770,6.6090,13.8423];
partial band [60.5711,65.4116] / [48.5214,29.1412].
All corresponding RNG/block/count checksums match (−46,448,339,560;
−223,353,160,940; −206,475,546,655). The dense gain is modest and
shared load causes dispersion. An earlier inlined prototype regressed
the dense case and was discarded; this version keeps the direct column
application and occupancy lookup separate from the sphere geometry.
These are scoped Java ore-caller results, not native-vs-Java timing,
whole terrain throughput, or live server tick latency.
