# Experimental rank-prefix chunk batching

This detached benchmark is **not linked to the server**. It does not read or
publish an Anvil save, admit tickets, or run multiplayer. It is limited to
fresh, structure-disabled chunks using stock End settings and the built-in
End biome source; the fixed-plains check is a smaller correctness fixture.
It does not generalize to multi-noise biome ties, saved/blended neighbors, or
structure placement and its shared start metadata.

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
