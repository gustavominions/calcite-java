# material tile sign proof

Source: native Calx 19e1ad, `src/worldgen/terrain.calx` 1461–1538 (cell
classification and proof margin), `sampler_ops.calx` 586–598 and 1007–1144
(widened intervals and retained-corner hull). The sealed reference is Calx
3184491e. Java baseline is published perf-hot-paths
a2147f9d92afdf0b8863a91a53e48ba929136b75.

Restrict this material route to the exact decoded stock terrain graph SHA-256
96acdd410dfa94246e799bd152e4f94fcda8f79e6ac6433e5d4ee04196e62935, ordinary
Overworld/Amplified, aligned 4x8x4 cells, modern noise, no blending/adjustment,
bounded world coordinates. The Overworld main retained-corner root is 557,
Amplified 276; the common trigger is 281 with [-1000000,0), inside value 64.
Do not change raw density sampling or return fabricated density values.

The eight retained corner floats define a hull. Reject nonfinite corners and
magnitudes above 1e30. Widen by max absolute endpoint times 1e-5 plus 1e-6
on both sides, conservatively covering the native endpoint widening and
rounding in the actual dyadic weighted X/Z and stepped Y lerps. All
intermediate values are at most a small multiple of the bounded corner
magnitude, so the accumulated float roundoff (less than 32 unit-roundoffs
times max magnitude, plus subnormal error) fits within this widening.
Squeeze is monotone on the clamped interval; widen its bounds again and use
the native final margin 1e-4. A positive bound plus wholly-inside trigger
proves SOLID. A negative upper main bound implies the final MIN cannot pass
the positive-density test; call that SKY only above the actual aquifer skip
plane and at/above sea, where all nonpositive values return unmarked air.
All other tiles are UNKNOWN and run the original ordered float expressions.
Known tiles have no stored scalar values; only UNKNOWN tiles allocate their
128 exact samples. The final material pass retains the original X/Z/descending
Y block, heightmap and fluid-mark order. No uniform-aquifer proof is attempted.

## correctness

The typed material test checks 786,432 actual pinned voxels across both graphs,
four seeds, negative and near-border coordinates, and both 192-layer segments:
264,704 UNKNOWN (exact float bits), 96,896 SOLID, 424,832 SKY.
That is 2,068 uncertain and 4,076 proved tiles of 6,144. Synthetic margin,
trigger endpoints, nonfinite, huge and signed-zero checks cover another
40,960 voxels. Blended, large-biome and explicit legacy routes decline proof.

Eleven actual complete chunks compare exactly against their a2147f9d block,
both heightmap and ordered fluid-mark goldens (1,032,192 blocks; two naturally
marked chunks contain 60 and 17 updates). The cases include blended and
beardifier-adjusted fallbacks, near-border, level clipping and large-biomes.
The existing aquifer test verifies 1,866,888 block/mark queries and exact blended
callback trace.

The two sealed terrain origin cases match their goldens and exact blobs in
all four separate processes:

| case | bytes | canonical digest | blob SHA-256 |
|---|---:|---|---|
| amplified-origin | 26,972 | 5fc33d445d72682bb9b8892a3b7a94dcaa97594ac2cb189cfd31c13e872dbb18 | 14eae5ddbed6af06a3334b37e7b6baf39c60e51fbd89a68169a4f56ead8da44f |
| overworld-origin | 30,004 | ebe8c7b9d63dc889f6c8002c676d9f769b368aae877833088c0e7c57465278b3 | 19ceb39feda453a13d324d1d58859403940d3c46fa916cdcbcb7b8fe443c8c95 |

## measured cost

Microsoft OpenJDK 21.0.13.1+2-LTS, CPU 5, Xms512m/Xmx512m,
-XX:-UsePerfData; no profiler in measured runs. ABBA, fresh processes,
20 warmup sweeps, 60 measured sweeps each. Process CPU via Linux /proc/stat,
one sweep means both sealed cases.

| variant | CPU ms/sweep | wall ms/sweep |
|---|---:|---:|
| base 1 | 92.333 | 213.005 |
| candidate 1 | 62.833 | 108.285 |
| candidate 2 | 58.833 | 59.463 |
| base 2 | 66.167 | 66.802 |
| median base | 79.250 | 139.904 |
| median candidate | 60.833 | 83.874 |

Median process CPU 23.24% lower (1.30x); the two wall ranges overlap
substantially and the first process was noisy. This is an isolated
sealed terrain observation, not a server TPS or full feature speed claim.

Compile exact baseline and candidate into separate classpaths, then:

```sh
python3 java/tools/benchmarks/material_tile_proof/run.py \
  --base "$BASE_CLASSES" --candidate "$CANDIDATE_CLASSES" \
  --native-checkout "$NATIVE_REFERENCE" --revision 3184491e \
  --surface-assets "$SURFACE_ASSETS" --carver-assets "$CARVER_ASSETS" \
  --java "$JAVA_HOME/bin/java" --cpu 5 --output /tmp/material-proof-ab.json
```

## integrated result

After the stock column and FindTop changes, the same pair used 3 alternating
forks per variant, 30 warm and 60 measured sweeps: CPU median 49.167 →
45.500 ms (-7.46%); adapter wall median 49.661 → 46.020 ms (-7.33%).
The data in integrated-ab.json also records an experimental pre-noise
sky-prefix proof: exact but median 50.000 ms CPU and 50.433 ms wall.
That experimental branch is not included, because it did not outperform
the retained corner proof. No additive speedup from earlier isolated runs
is assumed.
