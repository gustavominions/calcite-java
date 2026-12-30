# stock material ore buffers

Native `material.calx::compile_rule`, `OreBuffers`, `ore_vein`,
`density_at` and `apply_spans` prepare the density in the initial
narrowed filled volume, skip nonpositive spans, and leave richness
and the gap until the actual positional draw reaches them.
`sampler.calx::ore_positive_y_range` can narrow the volume further.
The previous Java stock path read the entire recursive density DAG
for each solid block and repeatedly resampled the same three 4/8/4
interpolation grids, including the toggle in both mask and density.

The two pinned stock density roots only return f32 0.7 or -1. A private
per-column mask per ore stores this decision exactly. Their disjoint
integer Y windows are [-60,-8) and [0,50). The shared toggle is examined
before the two other pure grids; every corner is sampled at most once
per bounded source column. The original f32 X/Z/Y interpolation, range
limits and positional random draws are retained. The rule skips only
positive-mask misses, in the same descending span order. Richness, gap,
raw-ore draw and outside-narrowed material rule fallback stay unchanged.

This is the default named stock material owner with either authenticated
surface projection; custom rules, blended calls, non-stock or very short
cuts use the existing interpreter. This is not a general interval compiler,
and does not add arbitrary custom density, provider or world authority.

## exact native witness

The release native 0a957126 rig's actual `density` and `surface` probes:
26 stock two-root density volumes, 1,703,936 raw f32 decisions
(3,181 positive); 20 full surface frames, 1,720,320 states, 299 actual
ore/raw-ore states, 360,808 payload bytes. Raw f32 bits, complete surface
frame hashes, generation heights and post-processing marks all match.
Two positive modern iron/copper columns also pass real FULL lighting,
physical Anvil write, read-only cold reopen and native block-state check.

Run `calcite.world.NativeStockMaterialOresTest` with
`CALCITE_TEST_SURFACE_ASSETS` pointing to the verified projection.
`java/tools/reference/reproduce-native-stock-material-ores.py` verifies
the same mask bytes and payload hashes against the actual native rig.

## paired default Java owner benchmark

Three fresh JVMs, JDK 21, pinned CPU5, four warmups and five alternating
A/B pairs per fork; identical input and output digests in each pair.
Surface: six natural stock columns (Overworld 42: (0,0), (-3,5),
(14,-179), (190,199); Amplified -1: (999,-1200); Caves 42: (117,-74)).
Full: four Overworld 42 columns above through the actual
FreshWorldTerrain.generate owner, including quarts, surface and carvers.

| workload | wall median A -> B | thread CPU median A -> B | paired wall / CPU |
|---|---:|---:|---:|
| surface | 588.703 -> 259.620 ms | 378.288 -> 137.363 ms | 2.523x / 2.717x |
| full | 426.969 -> 201.715 ms | 281.776 -> 110.088 ms | 2.406x / 2.560x |

Surface wins 15/15 wall and CPU; full wins 14/15 wall and 15/15 CPU.
The full terrain digest, including all states, generation heights,
marks and quart palettes, is unchanged. These are same-Java
owner A/B comparisons, not a whole-server or Calx speed claim.
