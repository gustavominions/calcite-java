# owner-local stock CPU corner faces

Native `worldgen/sampler.calx` D301 retains west/east/north/south planes
from the actual `sampled_sides` interpolation grid, in a worker's
`CornerFaces`, with exact signed chunk keys. `Terrain.make` carries them
across unblended jobs and resets the remaining per-chunk sampler context.
The local native table geometry at five X/Z corners and 49 vertical
planes is an 8×8 direct-map window. A slot's key, shape and valid Y
range must agree before a neighbor can copy its face.

Java's authenticated stock five-grid CPU kernel now has the corresponding
comparison owner. It never retains interior corners, fills, climate
answers or a chunk object. Its strictly local 5-sampler tables have
64 places each, four faces × five columns × 49 floats per place, at most
313,600 floats (1,254,400 payload bytes) across all tables. Because Java
subdivides a 384-high fill into 192-block segments and defers unselected
density branches, each face column tracks *which exact Y planes* were
computed. A smaller cut cannot make absent words valid. New keys clear
the prior slot's validity. Borrowed words are exact f32 values of the
same graph, and the original interpolation and subsequent material/flow
math do not change.

Only the SHA-guarded ordinary unblended Overworld, Amplified and Large
Biomes five-grid graph can bind this owner. An explicit
`FreshStockDecoration.withOwnedCornerFaces` cohort supplies its own
tables; its public factory still uses the original path. Neither buffer
reuse nor precomputed output caches are enabled by this lane.
A different graph cannot attach to an already-bound owner. Public raw
and singleton density requests, blended or beardified fills, given
corners, other presets, and packed-coordinate diagnostics remain
unchanged. No shared/thread-local table, GPU execution, or cross-worker
face authority.

## independent native execution

Place `java/tools/native_stock_corner_faces.calx` at
`src/native_stock_corner_faces.calx` in a local native checkout, and build
with pinned Calx `d41d6e119a66` in release mode. Its stdout is the actual
native `write_filled` bodies with little-endian length prefixes. It
reuses a real `Context`, `CornerFaces`, and `SurfaceLevels`, and compares
each retained fill to a separately constructed native fresh fill via
`same_fill`. It uses the verified stock server bundle in
`oracle/jars/server-26.4.1.jar`.

`NativeCornerFacesOwnerTest [native-transcript]` independently checks
all of these native bodies and the unchanged detached Java CPU fill:
72 complete chunks, 6,930,432 serialized states, 769,948 body bytes,
770,236 bytes with headers, SHA-256
`aa692a46229b35768044aab5051aad91fe05c55a10ae1445fc15effd6969ccb2`.
The same six graph owners (three presets × two interleaved seeds) also
compare all 6,930,432 raw density f32 words; no sign/float-bit change.
35,473 face words were actually borrowed during these ordinary fills,
including repeats at direct-map collisions, signed coordinates, changed
vertical clips and world-edge columns. Independent contexts refuse
foreign graph ownership. The test requires a nonzero actual face loan
and checks the tested owner has not exceeded its 313,600-word bound.
The ordinary beard/given/raw paths cannot add face loans.

`NativeCornerFacesCohortTest` with verified `CALCITE_TEST_PLAY_ASSETS`
runs the whole ordinary seed-0 dependency closure: 225 terrain jobs,
94 decoration passes and nine actual returned columns. The center is
an independently recorded native 47,684-byte unwatched FULL with
the stock no-initial-farm proof. The other eight columns retain the
same original initialize-light forms. Compare with `--original` for
the unchanged public entry. This experiment measures the actual
cohort, not detached density calls or server ticks.

## whole-cohort trial

Linux AMD EPYC 9V74, OpenJDK 21.0.13.1, one pinned logical CPU,
`-XX:ActiveProcessorCount=1 -Xmx1100m`. Six independent cold JVMs
alternated A/B/B/A/A/B on Java base `b18351c`. The only lane difference
was the face owner; the previously retained-density-buffer experiment
was not active. Each test measured the cohort from construction through
collection, not reference serialization. All six returned nine exact
bodies with aggregate digest
`bd5b62bf9b26307872101f4c0f313422af2d1da8bd3cfd2ed0d61dcbdd006208`.
Every B borrowed 96,446 face words (copies can include a shared corner
from two neighbors) and the retained payload was 313,600 floats.

| fork | lane | wall ms | calling-thread CPU ms | calling-thread allocated bytes |
|---:|:---:|---:|---:|---:|
| 1 | A | 49005.111 | 11790.763 | 1126220280 |
| 2 | B | 20527.719 | 9238.376 | 1106125416 |
| 3 | B | 24588.637 | 10339.017 | 1107754832 |
| 4 | A | 23030.721 | 10331.787 | 1108408760 |
| 5 | A | 21288.754 | 10148.050 | 1107353952 |
| 6 | B | 17907.692 | 8601.607 | 1108945696 |

Median wall fell from 23,030.721 to 20,527.719 ms (−10.87%); caller CPU
from 10,331.787 to 9,238.376 ms (−10.58%). Two of three pairs favored the
candidate on both axes; the middle pair regressed 6.76% on wall and
0.07% on CPU. Wall times had substantial co-scheduled load. Median
caller allocation was 1,108,408,760 versus 1,107,754,832 bytes (−0.06%).
This is a promising scoped result, not a repeatable global throughput gain.
The native face ownership port is kept in the explicit ordinary-cohort
comparison lane; the public default is unchanged.
