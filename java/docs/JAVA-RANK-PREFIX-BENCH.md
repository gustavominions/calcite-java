# Experimental rank-prefix chunk batching

This detached benchmark is **not linked to the server**. It does not read or
publish an Anvil save, admit tickets, or run multiplayer. It supports fresh, structure-disabled stock End and guarded stock multi-noise
Overworld. The fixed-plains case is a smaller correctness fixture. Neither
mode supports saved/blended neighbors or structures. Results apply to
independent requests from the same all-absent snapshot, not sequential calls
where a later center can observe an earlier center already on disk.

Each standalone center runs the backward closure of its nine output and
lighting columns. Writers to one column share the same 3×3 window, so the
required writers form a rank prefix. The batch executes the union once,
snapshotting each halo column **after its last included writer**, not after
every pass in the union. It separately lights all requested centers with
their own scheduled-tick time.

For 25 centers `(64..68, -1..3)`, seed 42, and full `0..255` End height:

| Stage | Standalone jobs | Batched jobs |
| --- | ---: | ---: |
| Terrain visits (includes memo hits) | 5,625 | 324 |
| Decoration passes | 2,350 | 157 |
| Per-column handoffs | 225 | 75 |

The current standalone baseline already had 5,301 terrain memo hits: both
variants generated 324 distinct terrain columns. In order `batch, baseline,
baseline, batch`, independent cold JVMs measured 7.086, 58.324, 38.844 and
6.834 seconds. Fork medians were **6.960 s vs 48.584 s (6.98×)**. The baseline
forks varied substantially. These are detached Java results, not native or
Vanilla comparisons and not a server-wide speedup. Base `8ac69cf`, JDK
21.0.13.1, 768 MiB fixed heap, logical CPU 6, AMD EPYC 9V45.

The four forks produced the same digest of packet/save output, canonicalizing
only NBT compound order:
`363c1daacbc35f32a61e9ee3b0a46f5ba848d1e965e98b308e07db41ad411457`.
The combined correctness run also compares exact packet bytes within the same
JVM, per-center ticks, entities and POIs. No lighting or NBT rules are skipped.

## Reproduce

From `java/`, set `CLASSES` to the compiled main Java classes directory and
set `CALCITE_TEST_SURFACE_ASSETS`, `CALCITE_TEST_CARVER_ASSETS`,
`CALCITE_TEST_FEATURE_FACTS` and `CALCITE_TEST_VANILLA_BUNDLE` to the same
verified exports used by the
[chunk pipeline benchmark](JAVA-CHUNK-PIPELINE-BENCH.md). On Linux choose an
available, otherwise idle logical `CPU`:

```bash
WORK=$(mktemp -d)
javac --release 21 -cp "$CLASSES" -d "$WORK" \
  tools/benchmarks/OverworldBatchHistories.java \
  tools/benchmarks/OverworldBatchHistoryCheck.java \
  tools/benchmarks/FreshUnstructuredBatch.java \
  tools/benchmarks/RankPrefixBatchBench.java
run() {
  taskset -c "$CPU" java -XX:-UsePerfData -Xms768m -Xmx768m \
    -cp "$WORK:$CLASSES" calcite.world.RankPrefixBatchBench "$1"
}
run check      # small fixed-plains equality test
run benchmark  # full End equality test, including ticks and sidecars
for mode in batch baseline baseline batch; do run "$mode"; done
```

Each timed invocation prints its witness. Do not compare timings unless all
witnesses agree. The benchmark mode times generation through lighting and
construction of the packet/save objects; it does not include network framing,
region writes or reloads.


## Fresh stock Overworld

Accepting a shared column by position alone changes multi-noise biome ties.
The batch advances the union in canonical order but visits each lane only for
its own standalone jobs. For terrain, identical incoming carver **and** surface
leaves reuse the exact transition, including its two outgoing leaves. For a
different input state we generate that variant and compare every block ID,
both generation height arrays and the ordered fluid marks. No digest is used
for equality. A conflicting center is generated independently, not approximated.

Retained decoration biomes are a third, independent climate search. Each
center has its own first-read cache. The batch replays quart lookups in
original pass order, including extra zoom accesses outside the nine
scheduled columns. An exact transition stores the entering leaf, selected
palettes, and the outgoing leaf. Different palettes for the same request
detach that center for independent regeneration. Every requested output is a
writer in its own closure. Its own prior pass already read the nine handoff
quart columns; capturing a rank prefix must **not** advance any resolver.

In the full-height seed 42 case (x=-3..1, z=-1..3, -64..319), the independent
closures contain 5,625 terrain visits, 2,350 decoration passes and 225
handoffs. The shared plan contains 378 terrain positions (400 distinct
entering terrain histories), 190 passes, 87 handoffs and 389 distinct quart
transitions. All 25 packets, terrain NBT documents, and serialized entity and POI sidecars
matched byte-for-byte in the same JVM; scheduled tick queues and sidecar
objects matched as well. No lane had to fall back for this seed. A constructed two-leaf tie
exercises the refusal in both lane orders independently of this workload.
Do not equate terrain visits with actual computations: the baseline already
uses an exact history-keyed stock terrain memo.

Additional commands, after compiling the four tools above:

```bash
taskset -c "$CPU" java -cp "$WORK:$CLASSES" calcite.world.OverworldBatchHistoryCheck
run_ow() {
  taskset -c "$CPU" java -XX:-UsePerfData -Xms768m -Xmx1200m \
    -cp "$WORK:$CLASSES" calcite.world.RankPrefixBatchBench "$1" overworld "${2:-5}" 42 -3 -1
}
run_ow check 2   # 4 centers, reduced-height biome/packet/sidecar equality
run_ow benchmark # 25 stock Overworld centers at full height with in-process equality
```

Runtime depends on the seed, cluster size, incompatible neighboring histories
and fallback cost. No cross-region admission, save snapshot validation,
in-flight cancellation, Anvil write/reopen, client observation or global TPS
speedup is implied.


### Readiness experiment

`generate(..., ready)` calls the receiver when (1) every dependency pass of
that particular center is complete, including all its resolver transitions,
and (2) the nine final-prefix snapshots are available. Later union passes
cannot invalidate that result. A refused lane is regenerated independently.
This API does not promise to deliver callbacks in request order. Consumers
should key output and compare witnesses by position. No completed result is
automatically sent to a client.

`generateAnchorFirst(..., ready)` instead serves the first requested center
through its standalone stock cohort. Only the immutable, exact pre-decoration
terrain transitions are fed to the remaining rank batch. Anchor decoration
is not reused; this intentionally trades some aggregate throughput for
first-center availability. The baseline and anchor use the same untrimmed
bounded terrain memo as the current fresh, structure-free stock Overworld
path. The anchor and all remaining lanes use the *same* biome source object:
its leaf identity is part of the memo key.

Compare first-available center, last center, and actual packet/sidecar bytes
separately. Use e.g. `benchmark overworld 5 42 -3 -1 progressive` or
`benchmark overworld 5 42 -3 -1 anchor` with the detached harness. The
combined in-process correctness timing is not an A/B benchmark (stock runs
after the candidate).

On base `cd06c130`, OpenJDK 21.0.13.1, the anchor experiment also passed
the 25-center **raw** same-JVM comparison at seed 42. Additional independent
full-height checks passed on 4/4 centers at seed 721, x=60..61/z=-17..-16,
and 4/4 at seed 1337, x=7..8/z=12..13 (packet bytes, terrain NBT with
compound order normalized, and logical tick/entity/POI equality). These
two checks used the original collect-at-end mode; neither had fallbacks.
They are evidence for the listed seeds and output types, not a claim of
100% parity for world generation.

The original collect-at-end, progressive, and anchor-first are different
delivery policies. Do not report a total-throughput or first-center result
from one as a result for another; timings for one arbitrary request do not
establish a percentile for a live service.
