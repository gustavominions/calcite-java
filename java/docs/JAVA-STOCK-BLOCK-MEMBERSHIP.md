# stock block membership and attached structure processors

Native `Facts.blocks_of` and `Facts.in_tag` use an indexed state-to-block
mapping and a bound tag membership set, rather than repeatedly searching
registry ranges or expanding tag holders during feature placement.
The Java stock `FeatureFacts` now constructs the corresponding immutable
38k-state index and per-catalog masks from the authenticated block data.
A stock tag predicate shares its already bound mask; an explicit
holder set builds its own mask once. The original nested definitions
and ordered holder resolution remain available for selected-pack
binding and other consumers. Missing required tags still fail, absent
optional membership still returns false, and the selected custom
registry path is unchanged.

The detached survival predicates, stock structure processors, and the
speleothem cluster's pool-neighbor query consume these stock facts.
A processor's literal block comparison does not create a singleton
resolved holder collection for every block in every rule. This is
the native representation of the same decision, not a chunk/result
cache or a change to RNG, structure layout, or registry authority.

`java/tools/native_stock_block_membership.calx` emits the native
state-to-block index, all 12,033,120 membership decisions (37,840
stock states × 318 stock tags), 16 real stock village placements
(two zombie plains houses, four rotations, sparse/dense terrain),
and three stock dripstone cluster placements in a stone cave.
The Java test `StockBlockMembershipTest` runs the actual placement
owners, and also reads compiled tag predicates through the detached
region on sampled stock states. The original and new Java callers
both agree with native on 4,292 village edits, 730 cave edits and
RNG words. The new Java full transcript agrees with pinned Calx
`0a957126` on all 1,736,088 bytes, SHA-256
`d0dd971e99deac210e412d4787d342d49ce10c523ee103511d3bd3b1599ce01b`.
The baseline's actual caller suffix is 80,580 bytes with digest
`00dfa8bd7f5f4e29be6e0d081973bbe093f04f82dc17e5d70909d49ad92953cd`.
The prior palette/processor, stock layer, and feature heightmap native
transcripts also remain exact with these shared facts.

The optional `--bench KIND BATCHES` times 16 actual fresh
zombie-plains medium house placements per batch, same stock catalog,
heightmap/layer code, inputs, and RNG. Fresh center preparation,
catalog binding and template loading are excluded by the warm runs
and timed region. No profiler. Timing evidence is a scoped Java
caller result, not whole-world generation, live-server tick time, or
a timed comparison against Calx.

Final candidate, JDK21, CPU6 affinity, Xms320m/Xmx400m, equal six
warmup and six measured batches per fork, fresh JVMs interleaved
A/B/B/A for each terrain:

| terrain | original median (16 houses) | changed median | speedup |
|---|---:|---:|---:|
| sparse | 602.9693 ms | 322.1467 ms | 1.87× |
| dense | 457.6635 ms | 216.4224 ms | 2.11× |

Raw fork medians in milliseconds: sparse original [608.5526,597.3859],
changed [324.1714,320.1219]; dense original [392.7677,522.5593], changed
[227.1332,205.7115]. The same combined RNG and height checksums were
−12,567,016,093 (sparse) and −12,566,615,485 (dense).
An earlier longer three-fork-per-version pilot of the same hot
membership path also favored the candidate on both terrains.
