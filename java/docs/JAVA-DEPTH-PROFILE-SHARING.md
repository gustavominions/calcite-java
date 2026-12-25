# Share immutable horizontal biome profiles

The stock depth-group search already exploits an invariant: all leaves
within a group have the same depth interval. For a bounded target, its
nearest leaf and base cost in each group depend on the five horizontal
quantized climate values, not Y or the previous search's leaf. The
previous implementation recomputed these profiles in each detached
resolver's 64-entry local table.

The stock Overworld source may now share a completed profile across its
resolvers. The source only allocates the shared table when a **second**
resolver is constructed; the single-resolver/custom-registry paths keep
their private mutable table. A local hit still consults no shared table.
A direct-mapped 128x128 table uses the quart position to select a slot,
checks all five signed-long values, and atomically publishes completed
arrays. Slot collisions replace the entry. Concurrent misses can
duplicate the pure calculation, never see a partial result. Once a shared
profile is published it is not filled again. The resolver's incoming and
outgoing leaf identities, depth contribution, DFS ranking and equal-cost
last-leaf rule remain private and unchanged. These profiles are **not**
cached biome selections or world data.

The table holds at most 16,384 profiles for the lifetime of one source,
and each live resolver retains up to 64 local references, including an
evicted entry until its local slot is replaced. There is no static memo,
seed-specific result key or unbounded map. For the four stock groups and
ordinary compressed-reference layout, the source table's maximum
retained profile payload is about 3.5 MB including the reference array
(an estimate, not measured heap residency). The actual anchor diagnostic
occupied 6,733 entries, about 1.47 MB by the same estimate. Cold sparse
many-resolver workloads with no overlap can still miss; no general
scalability claim is made.

## Exactness

On the guarded implementation based on 9447585:
- 40,640 exact biome decisions **and last-leaf identities** across four
  concurrent independent owners using same/different seeds, Overworld
  and Amplified settings, overlapping coordinates, 128-quart slot
  collisions, negative and signed-int-edge coordinates;
- explicit single-resolver no-table, cross-resolver identity reuse and
  eviction/local-holder checks;
- two deterministic synthetic ties inside one depth group and across
  groups preserve distinct incoming last identities, and the latter
  reuses the same horizontal record at another depth;
- BiomeDepthGroupTest 6,144 exact decisions/histories and
  StockXzBiomeTargetTest 129,024 exact targets/decisions/leaf identities.

The synthetic tied tree is deliberately not described as an observed
nearest-score tie in the stock preset. Stock identities are tested on the
actual search tree against the scalar reference.

## Work eliminated

A separate instrumented 25-center diagnostic on the earlier ungated
prototype (6925c45 compact) measured 8,970,652 biome queries, 102,003
resolver-local profile misses, 95,360 shared hits and 6,643 fills.
93.49% of the expensive profile fills disappeared.

The current guarded 9447585 **anchor-reuse** diagnostic measured 929,601
queries, 19,527 local misses, 12,709 shared hits and 6,818 fills
(65.08% fewer fills). Anchor-reuse had already eliminated most duplicate
biome work. Instrumentation was excluded from all timing runs.

## Measured performance on 9447585

Microsoft OpenJDK 21.0.13.1+2-LTS, logical CPU 5,
-XX:ActiveProcessorCount=1 -XX:-UsePerfData. Full pipeline uses
-Xms850m -Xmx850m, unchanged verified 26.4.1 assets, seed and 25 centers.
Both modes used independently compiled reference/candidate builds and
cold A/B/B/A process order. Only ClimateBiomeSource changes.

| Mode | Fork | Wall s | Process CPU s | Main allocated B/center |
| --- | --- | ---: | ---: | ---: |
| compact | A1 | 28.559105 | 28.41 | 270,727,356 |
| compact | B1 | 25.756657 | 25.64 | 270,964,417 |
| compact | B2 | 27.820406 | 27.70 | 271,614,197 |
| compact | A2 | 27.296889 | 27.21 | 269,734,588 |
| anchor-reuse | A1 | 13.166786 | 13.09 | 42,032,113 |
| anchor-reuse | B1 | 14.531251 | 14.49 | 41,895,308 |
| anchor-reuse | B2 | 12.743409 | 12.68 | 41,923,177 |
| anchor-reuse | A2 | 14.353886 | 14.30 | 42,298,035 |

Ordinary compact medians: CPU 27.810→26.670 s (-4.10%); wall
27.928→26.789 s (-4.08%). Allocation increased 0.39%.
Ranges overlap; an earlier 6925c45 ungated run independently observed
6.43% lower compact CPU. These are generation/lighting/storage component
measurements, not live-server TPS. Anchor-reuse medians are essentially
neutral (13.695→13.585 CPU-s), with overlapping ranges. **No reliable
anchor-reuse speedup is claimed.**

The focused adjacent-resolution benchmark consumes the same 25 ordered
terrain plans and actual quart palette queries, including the palette
witness cost, excluding terrain generation/light/storage. Median CPU
1,243.86→912.74 ms (26.62% less, 1.36x), with identical digest
`9605a2f76841b213`; allocation +4.04%. The single-resolver 100,000
random-query control retains the original allocation (166,228→166,272
bytes, 44-byte difference). Independent cold CPU forks varied, with a
slower candidate outlier. Alternating same-process 20,000-query controls
showed median paired CPU ratios (reference/candidate) 1.00694 A/A,
0.99373 A/B, 1.00017 reversed B/A; allocation differences <=0.02%.
No repeatable cold-path slowdown was demonstrated.

All 25/25 canonical records match in each full fork, including sections,
heightmaps, ticks, entities, POIs, persisted/reloaded data and light.
All raw packet, frame, entity/POI sidecars and reload packet bytes match
across forks; order of raw terrain-compound keys can vary between JVMs.
Both adjacent current compact A/B pairs matched **all six raw output
records byte-for-byte** in all 25 centers. Anchor A1/B1 also matched all
six raw records; anchor's second pair differs only in compound order.
Canonical witness in every run:
`b41fcb8c7e5b5fd184420508bbccf6cc58379c6c8570943097857a60c9b724a5`.

## Reproduction

Compile DepthProfileReuseBench against each complete build; run it with
`adjacent` or `sparse` after pinning identical CPUs and JVM options.
Run DepthProfileColdPairPortable with two isolated classpaths containing
the benchmark plus each corresponding production classes/resources;
A/A is the reference classpath twice. Full component runs use
`calcite.world.OverworldRankPrefixBatchBench compact NEW_DIR ASSETS 5`
and then `anchor-reuse` separately. Full and scoped data are in the
adjacent JSON receipt.
