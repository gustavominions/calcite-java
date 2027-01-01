# Raw terrain primitive run output

The actual native `rig.terrain.write_filled` in revision
`0a957126` enumerates contiguous states in its Y/Z/X raw row order
and sends a primitive list of (state,length) pairs, followed by
OCEAN_FLOOR_WG, WORLD_SURFACE_WG, and ordered per-section fluid
mark lists. The earlier Java performance branch
`87ae848d0017d90c000c54e49215c930f1593f9b` also used a direct
primitive `Chunk.runPairs` scan. Current raw `TerrainOracle` instead
checks X/Y/Z coordinates for every cell and constructs a separate
small int array for each run. The two pinned amplified/overworld
benchmark frames traverse 589,824 full fill cells, apart from the
base columns. They emit 56,976 protocol payload bytes.

The explicit candidate restores that same primitive contiguous run
scan for the already generated stock source. There are separate
direct dense and unsigned-char narrow scans; a narrow omitted
suffix is exactly canonical state zero, merged with the last run
where possible, never inferred from general air classification.
No source array is transferred or exposed. The candidate writes the
exact same big-endian filled record into one bounded byte buffer,
then appends it to the ordinary adapter output, eliminating repeated
per-int writes while preserving the original framing, map ordering,
post-processing lists and signed words.

The explicit `-Dcalcite.referenceRawTerrainRunPairs=true` selector
applies only to the raw `terrain` fill operation; the scalar wrapper for
other existing terrain/surface/structure/feature callers remains
unchanged. Wide, foreign-table or nonstandard source lengths retain
the scalar writer. No generator arithmetic, caching, admission,
holder, provider, storage or persistence changes. The measured direct stock writer is now the default only for raw
terrain. Use `-Dcalcite.referenceRawTerrainRunPairs=false` for the
original scalar reference. Other output owners are unchanged.

## Exact native output

Native source revision `0a957126`, compiler `ff3db0fa`.
`src/rig/terrain.calx` SHA-256
`d38fb0da1cf5b4482b12fe2d5dfe108bb1e7dd7cd39dae836179920b51b02fe0`.

The actual native `air_filled` / `set_state` /
`rig.terrain.write_filled` fixture emits eight synthetic raw rows:
all canonical air, uniform stone, trimmed canonical-air suffix
adjacent to true nonzero cave air, repeated long runs of void air
and stone, alternating states, runs spanning section boundaries,
a tall sparse body, and a wide-ID fallback. Heights and fluid
marks vary in signed dimensions. Java dense, narrow and scalar
writers agree on every byte; the wide candidate explicitly refuses
the direct layout and uses the original writer. Actual native
and all compared Java bytes match, 113,964 bytes SHA-256
`d29f547e69e328309f30d1cf7e9956e63cf605f3af948c0e9195b1141bd42628`.
Actual native log SHA-256
`e71611b97054907304dbdf00096857200e11dba53dc5deecd8d0acb8e7563a83`
is retained in `evidence/native-raw-terrain-runs.txt`.

Reproduce in a private copy of the pinned native source tree:

```sh
cp /path/to/java/tools/reference/native_raw_terrain_runs_fixture.calx \
  src/test/native_raw_terrain_runs_fixture.calx
/path/to/calx build --release --jobs 2 \
  src/test/native_raw_terrain_runs_fixture.calx -o raw-runs-proof
./raw-runs-proof /tmp/native-raw-runs.bin
```

Run `calcite.world.NativeRawTerrainRunPairsTest --native /tmp/native-raw-runs.bin`
with compiled Java main/test classpath. Without arguments the test
compares all scalar and candidate outputs against the sealed actual
native witness hash.

In addition to the direct writer fixture, the pinned native rig
binary SHA-256
`563b285fe6f16610276dcaa3ee4611f5108a5b4f60f8444bb73c74d87da1a51d`
ran 13 actual sealed terrain cases against Java's scalar and explicit
direct raw selectors. Amplified/origin, Overworld/origin, large biomes,
caves, islands, Nether, End, repeated fills, tall and short dimensions,
aquifer cases and far coordinates are included. Every one of the
39 actual frames has identical result metadata and raw bytes;
each checked the sealed native golden hash. Unique case payloads:
266,044 bytes SHA-256
`a87cdd21d274e35dc41accdc25f195ec8d9709f851ea8ddfc3aa16ab02b99897`.
Actual proof stdout is retained in
`evidence/native-raw-terrain-runs-protocol.txt`. This is a read-only
oracle output change, not live generated FULL or Anvil admission.

## Isolated measurement gate

Two explicit harnesses isolate the complete raw adapter and the
encoding component. The complete raw round-trip verifier
uses the original two pinned raw terrain frames, input length
747 bytes, SHA-256
`cb4ce3c101468928fb50fb31ab488b2bc897f0b044f99f26e9d863bfdb758321`
and native output 56,976 payload bytes. By default it only verifies
the thirteen actual sealed cases.

```sh
taskset -c 8 python java/tools/reference/verify-native-raw-terrain-runs.py \
  --upstream /path/to/pinned-native \
  --native /path/to/pinned-native-rig \
  --classpath /path/to/classes --classpath java/src/main/resources \
  --surface-assets /path/to/surface.json.gz \
  --carver-assets /path/to/carvers.json.gz
```

An optional `--report /tmp/run-results.json` triggers six fresh
JVMs in ABBAAB order, 150 warmup and 60 measured sweeps per fork
(configurable), exact native bytes for every sweep and measured
whole-adapter round-trip wall/process CPU. Only one isolated
window should run this mode.

The encode-only harness uses the exact six generated fill chunks
from these pinned two cases, with construction and density work
outside measurement. Each batch writes twelve identical six-fill
sweeps and compares every raw output against the scalar reference
after timing. The rows record variant, turn, wall ns, caller CPU
ns, process CPU ns, caller allocated bytes and output SHA-256.

```sh
java -ea -cp <main-and-test-classpath> calcite.world.NativeRawTerrainRunPairsTest \
  --bench scalar 10 20
java -ea -cp <main-and-test-classpath> calcite.world.NativeRawTerrainRunPairsTest \
  --bench direct 10 20
```

Accept only a consistent useful full raw adapter improvement and
exact original native output, not just faster encoding, allocation
or a synthetic result. This is an oracle data path, with no claim
of whole-server throughput or actual Java-vs-native game tick gain.

## Isolated results and default selection

Revision `423ea6f` plus this writer candidate, with the same production
math tree as `a6bbefc5`. Native rig, official assets and two input frames
are as above. On CPU 8, JDK 21.0.13.1 with `-Xms512m -Xmx512m`,
six fresh Java processes in scalar/direct/direct/scalar/scalar/direct
order, each 150 warm sweeps and 60 measured sweeps, no profiler.
The native payloads were compared in full (metadata and both frames)
after every warm, measured and post-measurement sweep. 2,532 frames,
no differences. The measured scalar lane was the old default; the
measured direct lane was explicitly enabled. After promotion the verifier
checks the implicit default as well as both explicit lanes.

| fork | selector | wall p50 ms | wall p95 ms | process CPU ms / sweep |
| --- | --- | ---: | ---: | ---: |
| 1 | scalar | 25.193 | 31.536 | 26.667 |
| 2 | direct | 23.842 | 40.202 | 26.000 |
| 3 | direct | 24.027 | 29.436 | 24.667 |
| 4 | scalar | 26.528 | 32.871 | 27.333 |
| 5 | scalar | 26.199 | 40.631 | 28.167 |
| 6 | direct | 23.497 | 29.352 | 24.333 |
| pooled / median fork CPU | scalar | 26.160 | 36.410 | 27.333 |
| pooled / median fork CPU | direct | 23.845 | 32.180 | 24.667 |

Pooled p50 improves 8.85%, p95 improves 11.62%, median fork mean
process CPU improves 9.76%. All three adjacent pairs favor the direct
writer for p50 wall (5.36%, 9.43%, 10.31% reductions) and mean process
CPU (2.50%, 9.76%, 13.61% reductions). One pair's p95 worsens, so this is
not a uniform tail-latency claim. The process CPU measurement is aggregate
over each timed fork's 60 sweeps from procfs, not per-frame CPU percentiles.
Actual timing rows are retained in
`evidence/native-raw-terrain-runs-ab.json` (SHA-256
`416e9033a16cdf82031370b08fc1d51a3b070647163ad3866090ab784ca1801e`).
Full proof/timing stdout is retained in `evidence/native-raw-terrain-runs-ab.txt`.

Separate encode-only attribution used the same six real fills, CPU 8 and
JDK/heap, fresh ABBAAB processes, each ten warmed and twenty timed
batches of twelve six-fill sweeps. All 120 batches produced the same
exact six-fill bytes and SHA-256
`171aafcbd5e1bfd695d70d39f5d22aee71583d8bacd8a0dde611a6f72e65ad49`.

| per 12 six-fill encodes | scalar p50 | direct p50 | scalar p95 | direct p95 |
| --- | ---: | ---: | ---: | ---: |
| wall ms | 28.463 | 3.910 | 35.326 | 9.680 |
| caller CPU ms | 28.337 | 3.436 | 34.073 | 5.503 |
| process CPU ms | 30.000 | 10.000 | 40.000 | 10.000 |
| caller allocation bytes | 2579424 | 1836864 | 2579424 | 1838400 |

This is 7.28x encode-only p50 wall and 8.25x caller CPU, with
28.79% fewer caller allocated bytes. Process CPU samples are coarse
10ms increments. These component measurements are attribution, not a
game-world or adapter speedup ratio. All raw rows are retained in
`evidence/native-raw-terrain-runs-encode-ab.tsv` (SHA-256
`aa67c0abd2057434474691565728582757563d558441dec91242be881b8d6774`).

The default is promoted because the complete raw adapter p50 and
process CPU improve in all three paired forks with exact native bytes.
It remains explicitly reversible; no other scalar output callers are
changed. The direct raw adapter remains substantially slower than
Calx overall; no whole-game latency or throughput claim is made.

Post-promotion spot proof: all thirteen sealed cases compared across
native, implicit default, scalar=false and direct=true (52 actual
frames), exactly matching all bytes and native golden hashes. The
eight-profile native writer witness also remained exact. Actual
spot stdout: `evidence/native-raw-terrain-runs-default.txt`
(SHA-256 `5007fde4df5de64c0d077f693e0438884993793ca71486bf3d20416c3cbedb24`).
