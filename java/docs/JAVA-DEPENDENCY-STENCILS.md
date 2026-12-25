# Radius-one dependency stencils

The stock cohort coloring repeats every three chunks in X and Z. Every
edge in its backward closure descends one or more of the nine ranks,
and a writer can reach at most two chunks per edge. There are thus nine
immutable relative plans. The class generates them once with the
original algorithm. A request translates the required passes and sorted
terrain union; it does not compute another dependency closure or sort
the same stencil. The maximum examined reach is 1 + 2*8 + 2 = 19;
the 32-coordinate guard keeps even rejected-neighbor arithmetic within
the signed-int range. Other radii and integer-edge cases use the
original checked algorithm. The stored plans contain no terrain,
world, RNG, plugin or per-request state.

Fresh noise and flat generation still consume the same ordered jobs
and perform the original boundary validation. The local-only flat
shortcut retains its narrower terrain union after full validation.
Saved-world region reads, inclusion rules, blending and write order
are not changed.

## Verification and isolated planning A/B

`FeatureDependencyStencilTest` passed 1,173 differential comparisons
(including exceptions), all nine residue classes, negative coordinates,
world borders, integer overflow boundaries, radius 0 through 8 and
invalid radii. The actual flat local-cohort and explicit feature-cohort
tests passed using the pinned assets.

`FeatureDependencyStencilBench` times ONLY planning the same 25
Overworld centers as the full component benchmark: 2,350 decoration and
5,625 terrain jobs per set. The reference rebuilds the closure, immutable
union and sorted list as before. Microsoft OpenJDK 21.0.13.1+2-LTS,
CPU 5, -XX:ActiveProcessorCount=1, -Xms256m -Xmx512m; median of 12
alternating paired samples, each with 96 complete sets, after eight
paired warmup samples:

| Measurement, per 25-center plan set | Reference | Stencils |
| --- | ---: | ---: |
| Thread CPU, ms | 1.921958 | 0.044256 |
| Wall, ms | 1.957566 | 0.049854 |
| Allocated bytes | 4,860,002 | 259,402 |

43.43x planning CPU throughput; 94.66% fewer allocated bytes.
An A/A control measured 1.996167 and 1.973852 ms CPU, equal allocations.
This is **not** a terrain-generation or TPS speedup. On a single
one-shot request the one-time stencil construction also has a cost.

## Complete component pipeline A/B

Both routes used the same ordinary stock Overworld generator, terrain
memo, verified asset set and 25-center sequence. No rank-batch
generation replacement was enabled. Four cold forks in A/B/B/A order
used the staged 526338 production classes plus the same feature-schedule
overlay, adding only the dependency-stencil classes to B, JDK above,
CPU 5, -XX:ActiveProcessorCount=1, -Xms850m -Xmx850m.

| Fork | Wall s | Process CPU s | Main-thread allocated B / center |
| --- | ---: | ---: | ---: |
| A1 | 30.698345 | 30.66 | 267,898,703 |
| B1 | 27.510422 | 27.39 | 266,883,926 |
| B2 | 26.861644 | 26.75 | 266,479,217 |
| A2 | 26.314494 | 26.16 | 266,971,739 |

No robust end-to-end gain claimed: the fastest full fork is reference
A2. Across all four forks the 25/25 decoded compound-canonical
packet, sections, heightmap, terrain NBT, tick, entity, POI and reload
witnesses match the same SHA-256:
`b41fcb8c7e5b5fd184420508bbccf6cc58379c6c8570943097857a60c9b724a5`.
Raw packet, frame, entity and POI sidecars and reload packet matched
across every fork. Terrain compound order differs between fork pairs
but A1/B1 and A2/B2 each matched ALL six raw output records byte for
byte (25/25 centers in each pair).

To reproduce isolated planning, compile the benchmark and the
differential test together against existing main classes and run
`calcite.world.FeatureDependencyStencilBench 8 12 96 ab`;
replace `ab` with `aa` for the control. For complete generation, run
`calcite.world.OverworldRankPrefixBatchBench baseline NEW_DIR ASSETS 5`
against separately compiled reference and stencil builds in A/B/B/A
order. Asset SHA-256s match the stock component fixture:
surface `3b1e7dd617ecdbdc98d708afaa17fe57fc1de03fef321c8f1018d3543027f65b`,
carvers `8f9bb1d5b39ffc1355b2072b5733c6209e0d1666cb61928a0b7a3eb6369b5c8e`,
features `7a35cb49b25da20239b9e54be7543bdf9cd90c3071ed205f8654cc082690bfe4`,
server bundle `ca9ff6a1b27e603d4abb3660eb00884019675471f8cfe99a4f4659d2c79ffa96`.
