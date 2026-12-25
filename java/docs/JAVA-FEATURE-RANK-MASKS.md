# precompile feature membership by absolute rank

Stock feature scheduling already compiles a deterministic topological
order. Preserve every step/index/key in that order, and precompute an
immutable membership mask for each biome. A repeated holder at a
different step has a different bit. A singleton selection can return
its immutable precomputed list; mixed biomes OR masks and enumerate
ascending set bits. The original DFS and cycle rejection are unchanged.
Input biome groups used by the production constructors are immutable;
unknown biome names produce no additional ranks.

A real Overworld test of 282 retained windows with eight repeated
selections per sample, independent JVMs (three each), 32 warmups and 31
measurements per process, JDK 21 pinned CPU 3: median p50 9.3601 to
0.7918 ms; CPU 9.2303 to 0.7923 ms, allocation 17,155,776 to 1,068,736
bytes (-93.77%). The separate varied workload checks 20,292 exact
entries, including ranks crossing 64-bit words, unknown biome names,
and the same holder at different steps. The immutable graph reuse and
concurrent read tests passed.

On the current production components with the experimental progressive
25-center Overworld batch already active, independent A/B/B/A gave
median wall 13.117 to 11.832 s, CPU 12.225 to 11.795 s; the ranges
are close and these two-fork results do not establish a whole-pipeline
speedup. Main-thread allocation per center 41.51 to 41.42 MB. All 25
canonical per-center records (5,474,142 bytes) matched; separate isolated
classloaders in one JVM also compared 4,410,790 raw bytes, equal.
No TPS or live ticket guarantee.

The final-use terrain residency patch separately keeps no mutable batch
terrain body after its final consumer; see
[JAVA-RANK-BATCH-RESIDENCY.md](JAVA-RANK-BATCH-RESIDENCY.md).
The integrated variants also passed the same-JVM raw 25-center anchor
comparison with the stock path, including packets, NBT, sidecars and
ordered tick queues. Do not add the component ratios to the 2.21x
original batch result.
