# stock density scratch belongs to the fresh cohort

In `src/worldgen/terrain.calx`, `fill_noise` borrows `SurfaceLevels.fn_density`
and `fn_part` and returns the storage when finished. The important property
is its lifetime: a worker can reuse *capacity*, not the result of a previous
column.

The Java comparison lane uses one ordinary structure-free
`FreshStockDecoration` cohort. Its carver/surface generator owns two grow-only segments, each
at most 16 × 192 × 16 floats, and one sampling context for its graph.
Every fill clears the previous sky proof and advances the context epoch.
The existing evaluator writes all active words. Only the requested prefix
is consumed; neither the context nor the buffers leave with a chunk.

The public cohort factory stays on its original route. Detached fills,
public raw sampling, structures, blending, given corners,
saved inputs and shared cohorts do not opt in. There is no global cache,
thread-local cache, change to interpolation order, or terrain value reuse.

## correctness

* `calcite.world.NativeOwnedDensityScratchTest`: interleave 14 owners across
  seven presets and two seeds; poison the storage before every fill.
  The pinned Calx frames cover 84 whole chunks (7,741,440 block states,
  690,944 serialized bytes) and 36 raw density boxes (891,648 bit-exact
  floats), including singleton axes. Check the unused tail, capacity bounds
  and refusal to bind a second graph. The pinned fixture sources are documented
  in [stock sky top](JAVA-STOCK-SKY-TOP.md) and
  [five-grid density](JAVA-STOCK-FIVE-GRID-DENSITY.md).
* `calcite.world.NativeOwnedDensityCohortTest` with `CALCITE_TEST_PLAY_ASSETS`:
  generate seed 0, center (3,1) through the complete cohort. Use
  `--original` for its unchanged public entry, or no arguments for the
  otherwise-identical owned-scratch candidate.
  Advance all 225 terrain jobs and 94 decoration passes.
  Verify the no-initial-farm condition and all 47,684 center bytes against
  the independently recorded native unwatched FULL (SHA-256
  `63e86c81d69ec45a9f56f20196203e5ccf939e4d932ae839ae2deff556322fa6`).
  The remaining eight columns retain their pre-light form. The aggregate
  hash over the nine serialized columns is an A/B consistency check, not
  eight additional independent native fixtures.

The second test reports elapsed time for construction, advancement and
collection of this entire cohort. Serialization of the witness and hashing
are outside the timed section. CPU time and allocation counters are for
the calling thread, not process-wide. This is not a server tick benchmark.

## measured decision

Linux benchmark on AMD EPYC 9V74, OpenJDK
21.0.13.1, one fixed logical CPU, Serial GC, `-XX:ActiveProcessorCount=1
-Xmx1100m`. Each sample was a **fresh JVM** and measured its first cohort
after opening stock assets. A used `213a506d0`; B changed only density
scratch ownership in this cohort. All six executions had the same nine-column
digest (`bd5b62bf9b26307872101f4c0f313422af2d1da8bd3cfd2ed0d61dcbdd006208`).

| fork | lane | wall ms | caller cpu ms | caller allocated bytes |
|---:|:---:|---:|---:|---:|
| 1 | A | 19748.007 | 9351.279 | 1129142984 |
| 2 | B | 23733.083 | 11134.662 | 1083001408 |
| 3 | B | 18981.856 | 9117.820 | 1079531880 |
| 4 | A | 19120.402 | 9251.939 | 1130109352 |
| 5 | A | 19305.950 | 9298.354 | 1134603944 |
| 6 | B | 18146.158 | 8475.946 | 1081314584 |

Allocated bytes fell in all three pairs (median −48,794,768 bytes, −4.32%).
Median elapsed fell 1.68%, but the first pair regressed 20.18%; the other
two pairs favored B. Timing spread is larger than the median delta. The
comparison lane is retained as a port of the native ownership contract;
**the public default is unchanged**. No reliable end-to-end speedup, hot
server result or improvement over Calx is claimed.
