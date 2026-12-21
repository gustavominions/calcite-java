# Skip the stock End's guaranteed-air ceiling

This only shortens **materialization** on the pinned 26.4.1 End, inside the
stock horizontal bounds, without structure density adjustment or legacy blending. The graph loader verifies the SHA-256 of the decoded stock
table once, and the cap checks both this fingerprint and the recognized End
corner shape; a different graph continues with its original level. It leaves the level, raw density exports, generic paths, and
numerical samples unchanged. A requested slice starting at or above Y=96
retains all of its initialized air, empty fluid marks and default heights.

## Proof under the pinned graph and parameters

In `terrain-blending-26.4.1.json.gz`, the End first adds the island
height and `old(0.25,0.25,80,160,4)`. Both islands branches clamp height
to at most 80, subtract 8 and multiply by 1/128, so their maximum is at
most 0.5625.

Bound `old` from its actual sampler, not the approximate noise range:

1. Wrapped finite primitive coordinates plus the sub-256 offsets are in
   signed-int floor range for the stock block bounds. X/Z and unsmeared Y
   fractions, narrowed to float, lie in [0,1]. The smeared Y subtraction
   is nonnegative and can exceed the original Y fraction by at most the
   largest smear factor 684.412 times the original ~1e-7 bias, plus double
   rounding. Y gradient components at both corners therefore have
   magnitudes at most 1.0001.
2. Each gradient has precisely two coefficients of magnitude one and one
   zero; a dot product has magnitude below 2.001. For t in [0,1] the exact
   fade polynomial 6t^5−15t^4+10t^3 lies in [0,1]. In the actual binary32
   evaluation, elementary temporaries stay within magnitude 16; adding
   their rounding errors with the subsequent factors bounds fade error
   below 1e-5. Even using an error of 0.001, each rounded lerp has
   magnitude bound `1.002*M + 0.00001` when both inputs have magnitude
   ≤M: the exact affine combination extends by at most 0.001*2M outside
   the input interval, and elementary rounding adds <0.00001 at these
   magnitudes. Three levels give magnitude below 2.02.
3. Both 16-octave stacks start at `0.99998474f / 65535 = 1/65536`
   exactly and double amplitudes, so the weights sum to 65535/65536.
   Sixteen rounded products/additions keep the output below 2.03 in
   magnitude. The center stack produces only a finite blend factor
   clamped to [0,1]. The rounded convex blend of lower/upper stacks
   cannot reach even the conservative magnitude bound of 3.

The sum is therefore at most 3.5625. For the inner lerp from −23.4375,
its fraction is `(312−y)/256` clamped to [0,1], so integer Y≥92 has a
fraction at most 220/256. At the upper input the endpoint upper bound is
`−23.4375+(220/256)*(3.5625+23.4375) = −0.234375`. These endpoint
operations are binary-exact; the individually rounded operations are
monotone in this input and the fraction (in the worst case the sum is
above the lower endpoint, otherwise it stays near −23.4375). The outer Y
lerp is already at one, blending is absent, and the multiplier is
positive (0.64). Corner values thus have a negative margin >0.14 and
magnitude <16. Between planes, nonnegative horizontal weights and the
vertical affine step cannot consume that margin (binary32 rounding error
<0.0001 for these operations), and squeeze/add-zero preserve sign.

The materializer clips at 96, not 92, to retain section alignment and
the **actual Y=96 plane** as upper endpoint for Y=92–95. None of this
is applied to another density graph, external adjustment, blending, or
the packed-coordinate fallback.

## Validation and timing

`EndMaterialCeilingTest` compares the accelerated path with the uncapped
zero-adjustment path on multiple seeds, both horizontal boundaries
(and their fallbacks), and full/partial/empty level intersections.
It also verifies that a nonzero adjustment or blending still places
solid blocks above the ceiling. Heights and post-processing marks match.

On CPU 0 with JDK 21, four alternating JVMs per variant, six outer End
chunks and 14 timed iterations after 11 warmup, CPU time fell from
**298.624 to 257.947 µs/chunk** (−13.6%). All four paired forks improved,
with identical SHA-256 of blocks, heights and marks. This is isolated
terrain materialization, not TPS or a claim to surpass the native server.
Mixed adapter workloads with unchanged single columns did not show a
confirmed improvement.
The three cold 25-center `RankPrefixBatchBench baseline` forks retained the
same packet/save/tick digest; they also showed no convincing whole-pipeline
gain (paired seconds 6.213→6.147, 5.624→6.062, 5.294→5.305).

The runtime bound is disabled on a different decoded graph. To test that
fallback independently, put a temporary modified stock table ahead of the
pinned resource on the classpath, change the inner floor node from −23.4375
to 100, and run `EndMaterialCeilingTest changed-graph`. Y=104 remains solid
in an eligible stock-level slice in this altered graph; the cap is not used.


```sh
# From java/. Compare separately compiled baseline/candidate classes.
javac -cp target/jdk-build/classes -d target/end-bench tools/benchmarks/EndMaterialCeilingBench.java
taskset -c 0 java -XX:-UsePerfData -Xms192m -Xmx384m -XX:ActiveProcessorCount=1 \
  -cp target/end-bench:target/jdk-build/classes calcite.world.EndMaterialCeilingBench
```

Independent compare of the cap alone against `5b59c48`, CPU 1, 512 MiB,
six rotated forks, 60 warmups and 16 timed sweeps per fork: median of
all timed sweeps for the four fixed End terrain cases was 13.32 ms
before, 12.18 ms after, and 4.43 ms with the release Calcite adapter.
Individual fork medians varied, so this is not a stable global speedup
or a native win. Golden output checks passed before and after timing.

## Materialized columns

The same proof shortens material sampling for normal, oracle, and
worker-owned End columns. The output retains its full shape and its
air suffix. The scalar route preserves the original volume and corner
cache threshold; raw density and structure-height queries are unchanged.
`EndMaterialColumnCeilingTest` checks 17,280 positions and both heightmaps
against uncapped density, including five seeds, ten world-height intervals,
bounds and 5,760 expected air states at Y>=96. In a changed-graph control
the code allows solid blocks above that ceiling. 83 terrain and 1,001 noise
cases matched against the pinned references.

Same-JVM, two-fork CPU crossover (CPU 0, JDK 21, 160 warmup sweeps per
variant) measured 8.99/8.18 → 7.21/6.85 ms for the four fixed End cases.
In separate process-pipe ABBA (48 warmups, 24 timed, four JVMs each), the
48-column frame was 6.35 → 4.37 ms, versus 2.65 ms for native. The four-case
process-pipe median was 10.57 → 9.98 ms versus 4.30 ms native. Results
matched byte for byte. These are not server-wide timings.

## Height-only limit

The height-only End sampler now starts at the same proved ceiling,
keeping the actual Y=96 endpoint. The graph fingerprint and existing
coordinate and height gates still apply. Full material and raw density
entry points do not change. The height-ceiling test verifies 5,650
columns and 56,500 cutoff decisions against unclipped density.

CPU 7, JDK 21, six rotated forks (24 warmup and 16 timed sweeps):
the fixed End City frame was 7.93 → 5.59 ms, with a matching result.
The 25-candidate central-void frame was 2.31 → 1.52 ms. Release Calcite
took about 0.11 and 0.075 ms respectively; this helps rejection and
height sampling, not a claim of native or server-wide parity.
