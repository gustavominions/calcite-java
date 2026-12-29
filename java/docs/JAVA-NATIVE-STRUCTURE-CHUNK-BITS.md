# stock structure start coverage

Calx's CAL-593 `ChunkBitset` tracks chunk completion with 16 words per
32×32 region, rather than a separate hash-table entry per chunk. The
existing Java offline `StructureStarts` owner now uses this exact
coordinate packing for computed empty start maps and completed reference
windows. Positive starts remain in their original map and spatial index;
a physical retained empty override belongs only to its private view.

The structure reference window is still exactly 17×17. Once an adjacent
window has completed, its overlap already has every start. Only the
uncovered row or column (17 positions rather than 289) needs the original
x-then-z lookup. Unknown windows still do a full scan, and completion
is marked only after all required starts succeed. No missing start is
inferred empty, and no saved/provider admission, ticket, ownership, or
structure creation rule changes.

The native fixture compiles the original `ChunkBitset` and `StartsCame`
from Calx 0a957126. `StructureChunkCoverageTest` compares 100,000 native
insert/remove/membership/range rows, signed region seams, 3,179 ordered
actual Nether fossil start lookups and four positive references. A
private 289-map empty saved window remains empty even when the pristine
view has positive references, while an independent view retains the
original starts. A real structure-reference MCA document is reopened
cold. The complete original/changed reference and start SHA-256 is
`9b35e1ce1eb4d77aad8494a6dfdcfe8be09a600f4809e9776ecaee57c134fc16`.

## scoped measurement

The actual referenceCandidates owner, with structure sets explicitly
disabled, new owner per run and a contiguous 160×160 center scan.
Alternated A/B fresh JVMs on CPU 8, JDK 21, -Xmx600m, 1 active processor;
two 64×64 warmups and three measured scans per fork; three forks per
version. Medians from the nine measurements:

| measure | original | native compact coverage |
| --- | ---: | ---: |
| elapsed | 380.543 ms | 53.485 ms |
| allocated bytes | 305,206,536 | 9,543,616 |
| retained empty start map entries | 30,976 | 0 |
| completed window set entries | 25,600 | 0 |
| start/window regions | n/a | 36 + 36 |
| result checksum | 8555162273582453248 | 8555162273582453248 |

That is a 7.115× elapsed speedup and 96.87% less measured thread
allocation in this zero-set reference scan, not a whole-terrain or
server TPS benchmark. Positive geometry was compared separately and
is unchanged. The bit payload is 72×128 = 9,216 bytes, excluding map
and array headers. The benchmark is available by passing `bench`
to the same test.

Reproduce the native bit fixture with
`java/tools/reference/reproduce-structure-chunk-bits.sh <calx-checkout> <compiler> | gzip -n -9`.
