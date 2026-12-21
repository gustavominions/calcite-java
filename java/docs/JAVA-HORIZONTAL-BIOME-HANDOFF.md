# Horizontal stock biome handoff

If each of the nine quart columns has exactly one biome throughout its
height, only the horizontal boundary can change the initial biome when
converting to per-block sections. Prepare those X/Z cells once, calculate
seed jitter only for the corner coordinates they actually use, and keep
writes in the existing Y/Z/X order. A cell left at the initial ID needs
no write. This preserves first-seen palette order, even if the first
sampled biome differs from the initial center biome.

The condition is checked against the supplied quart palettes, not
inferred from the dimension. A nonuniform section (including a nonzero
bit-width representation), a change in biome with height, or more than
24 sections uses the original path. The mixed plan keeps only the two
adjacent quart-Y jitter slices required by the current output row
(1,728 bytes of doubles, plus array header). The absolute base Y tag rejects
stale reuse even when a caller revisits a section out of order. If the
whole neighborhood has one biome there is no plan or biome zoom object;
the uniform palette starts with its final ID. Invalid input is rejected
before any horizontal scratch is allocated. No change to terrain, the
ticket lifecycle, neighborhood lookup, save publication, or lighting.

## Initial horizontal-plan measurement

The first, full-height-plan revision used eight terrain columns and quart neighborhoods from the
real stock End generator (seed 42, 0–255 bounds). Four neighborhoods
contain mixed biomes. Generation of those inputs and validation hashes
are outside the timed phase. On JDK 21, one pinned logical CPU, 384 MiB
fixed heap, four alternating JVM forks per side:

| Handoff | Before | After |
| --- | ---: | ---: |
| Median per column | 944.2 µs | 744.5 µs |
| p95 per column | 1,955.9 µs | 1,364.2 µs |

All per-fork medians were lower. Packet sections, all six heightmaps and
stored quart palettes had the same SHA-256 witness in every fork:
`2dc80a6cdd22da97fd52a8bf95a9c2e6033aad3234986d47178b3dd9d51c499f`.
These are handoff timings, not whole-server or world generation
speedups. Separate fresh 25-center pipelines verified matching packet,
Anvil reopen and canonical save output with the rest of the generator
unchanged; full-pipeline timing was noisy.

From `java/`, use the same compiled main Java classes, JVM and CPU
for each side:

```sh
javac --release 21 -cp "$CLASSES" -d "$WORK" tools/benchmarks/EndBiomeHandoffBench.java
taskset -c "$CPU" java -Xms384m -Xmx384m -XX:-UsePerfData -cp "$WORK:$CLASSES" \
  calcite.world.EndBiomeHandoffBench 42
```


## Scratch allocation follow-up

Against the initial horizontal plan, real End neighborhoods (seed 42)
were split into uniform and mixed groups. Per-call allocation came from
the assembling Java thread's allocation counter, excluding fixture
construction, retaining results for verification, and checksum work.
Mixed medians are pooled across four alternating process pairs with the
same 384 MiB heap and logical CPU.

| Profile | Before | After | Scope |
| --- | ---: | ---: | --- |
| Uniform | 46,888 B | 42,224 B | No horizontal plan |
| Mixed | 238,214 B | 182,846 B | At most two jitter slices |
| Invalid quart palette | 1,312 B | 1,312 B | Original validation rejects before allocating a plan |

Mixed assembly CPU went **529.60 → 494.97 µs** per column, with a lower
per-fork median in all four pairs. Wall time was noisier. Vertical-change
and nonuniform-quart controls both use the original section fallback:
they still allocate their ordinary per-section scratch, but do not
allocate any horizontal scratch or offsets. No timing includes writing
a save or receiving a ticket. Every timed profile retained its original
witness, including the invalid-input rejection message.

```sh
javac --release 21 -cp "$CLASSES" -d "$WORK" tools/benchmarks/BiomePlanAllocationBench.java
taskset -c "$CPU" java -Xms384m -Xmx384m -XX:-UsePerfData -cp "$WORK:$CLASSES" \
  calcite.world.BiomePlanAllocationBench mixed 42
```

Other profiles are `uniform`, `height`, `storage` and `invalid`.
Rows contain wall microseconds, CPU microseconds, and allocated bytes
per call, followed by the output witness.
