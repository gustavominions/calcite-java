# Detached first-center mutation reuse

The `anchor-reuse` benchmark policy retains the actual decoration
mutations produced while delivering the first requested center. It is
an opt-in detached experiment, not a change to live admission or the
existing delivery policy.

The old anchor policy delivers a complete standalone center and then
runs the rest of the batch. It can reuse the anchor's immutable
pre-decoration terrain memo, but re-executes those decoration passes.
This experiment avoids both duplicate decoration and expansion of
matching anchor terrain transitions.

## Why reuse does not reorder a genuine dependency

Write/read locality is the explicit nine-body FeatureRegion window.
Every lower-rank pass within Chebyshev distance two of a required pass
belongs to its downward closure; two distinct equal-rank passes have
disjoint windows. Thus every *remaining* union pass that overlaps an
anchor pass has strictly higher rank. Any earlier remaining passes are
disjoint from that writer. The anchor closure can execute first without
moving a mutable dependency ahead of its predecessor.

This geometric argument does not prove climate-history equivalence.
The following additional guards are necessary:

- Capture an immutable compact **pre-decoration** witness for every
  anchor terrain body, including both incoming/outgoing carver and
  surface resolver leaves, exact block IDs, both generation heights and
  ordered fluid marks. Same stock generator key and equal incoming pair
  replay the exact output leaves. Different entering histories generate
  a variant and compare every terrain field against the witness, not
  against the now-decorated mutable body. A mismatch refuses that lane.
- Record each anchor pass's ordered distinct quart observations,
  including extra biome-zoom lookups. Seed the transition memo with the
  original entering/outgoing leaf and retained palettes. Other lanes
  still traverse their original canonical order. For a reused pass,
  replay every recorded observation and require the exact palette IDs.
  A different lane is independently regenerated, never homogenized.
- At each anchor writer, capture every required *global* rank prefix
  ending there (not only the first output's halo). The captured column's
  own pass belongs to the anchor closure: it overlaps the writer and
  cannot have higher rank. Hence its retained quarts are available.
  Capturing at the original writer is essential; handing off its current
  body later would include extra writes from the anchor's later passes.
- The first center uses its nine exact captured prefixes and own game
  time. The rest still traverse the union's canonical terrain and pass
  streams. Anchor bodies are never overwritten by comparison variants;
  bodies with no remaining actual reader are released. During the
  canonical walk, anchor passes replay climate history only, never
  feature writes or prefix captures. All surviving centers finish only
  after their own canonical dependencies and nine snapshots. Refused
  lanes use the ordinary independent generator.

The stock experiment uses one worker-scoped source, settings, shape and
seed. There is no saved/blended terrain, shared structure starts,
modded admission, or concurrent publication. The anchor witness's
compact state suffix is trimmed only for exact zero IDs. It is not an
approximate checksum; comparisons verify all IDs/heights/marks.

## Evidence

At base 538873a (tree 05f0e259), seed 42, full Overworld height
-64..319, centers x=-3..1,z=-1..3, the 25 returned packets, terrain NBT
documents, serialized entity and POI sidecars and scheduled tick queues
match the independent standalone outputs byte-for-byte in one JVM.

The batch's 378 unique terrain positions require 400 entering-history
variants. The anchor generates 225 columns and has 225 exact entering
leaf-pair hits in the remaining traversal, which do not re-expand or
generate terrain. Distinct histories still compute and compare exactly.
Actual feature passes are 94 anchor + 96 other = 190 (rather than 94 +
190 in the old anchor policy). No lane refused in this stock fixture.
Peak owned mutable bodies is 276 rather than 378; this excludes
immutable witnesses, memos, results and JVM overhead.

The custom reduced-height `AnchorOwnedReuseCheck` constructs a two-leaf
temperature tie with differing previous leaves. Normal and reversed
first-center order actually refused 10/25 and 15/25 lanes, respectively.
All 50 fallback and survivor results matched independent raw outputs.
The fixture also checks the immutable terrain witness against mutations
of state IDs, both heights and fluid marks, and checks the anchor closure
overlap property. No stock terrain mismatch was observed; these tests
do not establish arbitrary custom-source support.

## Isolated A/B/B/A comparison

OpenJDK 21.0.13.1, CPU 6, 1024 MiB fixed heap, ext4. Same binary and
production classpath from 538873a, old independent anchor policy A vs
anchor-mutation reuse B. Independent cold processes measure generation,
lighting, packet framing, Anvil terrain/entity/POI writes and reopens.
The medians from two forks per condition:

| Metric | Anchor A | Mutation reuse B |
| --- | ---: | ---: |
| Final completion | 14.828 s | 13.202 s |
| Process CPU | 14.750 s | 13.185 s |
| First requested center | 8.531 s | 7.855 s |
| Request completion p95 | 14.798 s | 13.168 s |
| Request completion p99 | 14.828 s | 13.202 s |
| Main-thread allocation per center | 54.680 MB | 41.686 MB |
| GC time | 595 ms | 292 ms |
| GC count | 5 | 4 |
| Peak owned mutable bodies | 378 | 276 |

The four completion times were 14.664, 13.235, 13.168, 14.991 s.
The additional improvement over the previous anchor policy is 10.97%
in elapsed completion, 7.92% in the first-center median and 23.76% in
per-center main allocation. The 25 canonical records matched exactly
across every fork; raw packets, frames, entity/POI sidecars, and reload
packets also matched. Raw terrain NBT compound key order varied between
forks only. The existing witness remains
`b41fcb8c7e5b5fd184420508bbccf6cc58379c6c8570943097857a60c9b724a5`.

Reproduce the detached tests with the compiled benchmark classes and
verified official asset exports:

- `RankPrefixBatchBench benchmark overworld 5 42 -3 -1 anchor-reuse`
- `AnchorOwnedReuseCheck`
- Compare `OverworldRankPrefixBatchBench anchor OUTPUT_NEW_DIR ASSET_DIR`
  and `OverworldRankPrefixBatchBench anchor-reuse OUTPUT_NEW_DIR ASSET_DIR`
  in fresh independent processes.
- The standard `run_overworld_rank_prefix.py --candidate anchor-reuse`
  runner compares the reuse policy with the ordinary stock baseline and
  saves every exact witness and receipt.

The first-center and p95/p99 statistics refer to the specified 25
positions in a detached workload, not a service-level latency promise.
The measured benefit requires overlap and compatible histories.
Fallback and anchor witnesses may add overhead in other regimes.
No overall server TPS or real-client behavior is inferred.

## Same-build comparison against ordinary stock generation

On the same 538873a production classpath, seed, coordinates, assets,
JDK, CPU, heap and storage profile, a separate A/B/B/A compares the
ordinary independent stock cohort path (untrimmed
`StockTerrainMemo.bounded(false)`) against anchor mutation reuse. The
four elapsed times were 27.744, 13.624, 12.401 and 27.414 seconds:

| Metric | Ordinary stock | Anchor mutation reuse |
| --- | ---: | ---: |
| Complete 25-center pipeline | 27.579 s | 13.012 s |
| Generation and lighting | 26.855 s | 12.315 s |
| Process CPU | 27.500 s | 13.000 s |
| First requested center | 7.970 s | 8.472 s |
| Request completion p95 | 27.214 s | 12.983 s |
| Request completion p99 | 27.579 s | 13.012 s |
| Main-thread allocation per center | 266.688 MB | 41.983 MB |
| GC time | 2,201 ms | 229 ms |
| GC count | 26 | 4 |

The **2.119x** elapsed-throughput gain is measured on this detached
25-center pipeline (52.82% lower completion time). Main-thread
allocation decreased 84.26%; the specified group's p95/p99 were also
lower. The first requested center was still 6.30% slower in these
two-fork medians (individual first times 8.722, 8.819, 8.126, 7.218 s);
there is no claim of first-center latency parity. This comparison uses
the already-efficient baseline memo, with 400 misses and 5,225 hits,
not 5,625 independently generated terrain bodies.

Every one of the 25 complete length-delimited canonical records
matched byte-for-byte across all four processes. Raw packet, compressed
frame, entity/POI sidecar and reloaded packet bytes matched as well.
Only raw terrain-document compound ordering differed in one fork
(25 documents); the prior same-JVM comparison matched raw terrain
documents too. Exact metrics, identities, asset/source/class hashes and
field-level mismatch counts for both A/B experiments are recorded in
`tools/benchmarks/evidence/anchor-mutation-reuse-538873a.json`.

The new policy remains detached and opt-in. The same-snapshot witness
does not authorize combining independent live admission operations, and
this result cannot be reported as server-wide TPS or a universal
speedup across worlds.
