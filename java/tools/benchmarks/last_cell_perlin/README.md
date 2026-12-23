# Owner-local last Perlin integer cell

The immutable NoiseLattice keeps no mutable sampling state. The sampling
owner creates one LastCell per ordinary lattice, containing only the
immediately previous wrapped integer x/y/z and eight packed gradient IDs.
On a hit the scalar wrap, floor, fractions, smear, smoothstep, dot products
and lerps still execute in the original order. There is no retained output
sample, global cache, approximate math, or layer accumulation change.

TerrainNoise.LastCells is bound to one immutable TerrainNoise instance.
Its owner may reset it at the beginning of a new volume with clear(), with
no allocation. Each ordinary normal-noise stack has one last-cell scratch
per layer. The volume-point method preserves the original X/Z/Y gradient
addition and scale multiplication order. Missing or mismatched owners,
simplex and smeared noise retain the original route. The graph owner must
never share these mutable scratch objects across sampling threads.

## Exact scalar witness

TerrainNoiseLastCellsTest checks 1,954,368 raw binary32 results using
normal stacks, direct Perlin, both random sources, actual cave scale pairs,
far coordinates, periodic wrap, shuffled/repeated positions, owner
resets, interleaved scratch owners, wrong-owner fallback, simplex,
smeared and FBM fallback. It observed 621,861 positive-zero and 103,067
negative-zero outputs, all bit-identical to the original scalar method.

## Direct experiment (not terrain or TPS)

64 distinct stock-sized 5 x 5 x 25 lattices, ordinary low/high frequency
mix. Low frequency selected by the actual Y stride below one lattice unit:
35 low layers had 16,774 immediate integer-cell hits in 21,875 points
(76.68%); 29 high layers had zero in 18,125. This direct experiment
selectively cached only low layers. The actual cave owner can choose its
own bounded scope based on measured production access order.

JDK21, CPU6, 250 warm-up and 600 measured sweeps (24 million actual Perlin
points per process), same raw hash a25b911e6e45b220 and 152 bytes measured
owner allocation per process in every sample.

| Workload | Samples each | Scalar CPU median | Low-only last-cell CPU median |
| --- | ---: | ---: | ---: |
| Point-major (distinct per-layer owners) | 5 | 768.852 ms | 647.149 ms |
| Lattice-major | 3 | 566.799 ms | 527.041 ms |

Both CPU sample ranges were disjoint. Reductions: 15.83% and 7.01%,
respectively. These are direct same-work Perlin results, not a claim of
integrated world generation speed.

The actual exact 1ff sealed terrain pair diagnostic, isolated separately,
observed 190,678 Perlin calls in StockCaveDensity with 162,702
consecutive same-lattice modulo-cell hits (85.33%). All Perlin calls:
538,194, 311,007 hits (57.79%). The cave measurements motivate a narrow
owner-local integration rather than making NoiseLattice mutable or
allocating scratch for all graph calls. Full integrated native reference
hashes and real pair A/B are required before accepting the production use.

## stock cave owner

Only the existing pinned modern unblended stock VOLUME corner owner
uses its own last-cell scratch; clear at entry to each new column scope.
The immutable lattices retain no cache or sampled output. Exact integer
cell recurrence was 162,581/190,678 in the two target cases (85.26%).
61,440 direct owner points, 9,994,240 raw dense values and all 83 sealed
terrain cases matched; independent API witness 1,954,368 raw f32 values
including 103,067 negative zeros.

Independent 1ff longwarm A/B CPU median 26.50→25.50 ms and latest a778
25.00→24.17 ms (-3.33%), wall25.074→24.279 ms. Ranges overlap, modest
repeated median gain only; no guarantee of TPS or direct 15.83% speedup.
