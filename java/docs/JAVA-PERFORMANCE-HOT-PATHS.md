# Palette, chunk and lighting fast paths

Baseline: Java `a0dbe99`; pinned Calcite reference: `faf2c24c` (Minecraft 26.4.1).
These measurements compare the patched Java classes with baseline Java classes,
not full servers. The original native server remains the end-to-end target.

| Oracle probe | Baseline cases/s | Candidate cases/s | Change | Exact cases |
|---|---:|---:|---:|---:|
| Palette | 1,176 | 1,339 | +13.9% | 129/129 |
| Chunk | 112.1 | 131.6 | +17.4% | 13/13 |
| Chunk NBT | 4,820 | 5,006 | +3.8% | 265/265 |
| Light (12 shortest input frames) | 16.2 | 19.7 | +21.5% | 12/12 timed; 35/35 verified |

Linux x86-64 EPYC 9V45, OpenJDK 21.0.13.1. For each probe, both implementations ran
on the same logical CPU, alternating order across four processes per variant.
Ten warmup and twelve measured rounds per process for palette/chunk/NBT; three
warmup and six measured rounds for light. Hash each answer before timing. p95 for
the 12-case lighting sweep went from 1,101 ms to 745 ms. This is a p95 of a
whole sweep, not the latency seen by a player.

- The first write to a uniform section no longer remaps 4,096 already-zero
  palette indices. The isolated first-edit benchmark on 4,096 preconstructed
  sections per round went from 21.63 to 0.68 µs per edit (31.7×), four JVMs per
  side with six warmup and twelve recorded rounds. Setup is outside the timer.
  Both variants verified edited/untouched cells and produced the same checksum.
- Packing uses primitive storage, preserves first-seen state order (even for
  duplicate input IDs), and avoids dividing per cell during bulk bit unpacking.
  Section packet output streams into the enclosing packet instead of copying the
  intermediate palette buffers. Heightmap ordering and coordinates stay the same.
- Lighting avoids duplicate hash lookups and neighboring notification insertions
  while keeping the same queue order and copy-on-write publication boundary.
  A separate baseline JFR run identified block-position and section records as
  the top allocation classes in the 12-case lighting probe.

Thirteen of fifteen focused test mains passed, including a new packed palette
regression. The two saved-light layer hash checks failed identically on the
baseline and the candidate in the standalone invocation; they were not changed
or counted as passing.

Do not extrapolate the first-edit speedup to whole-server throughput. After
stock-client acceptance, validate same-host, same-world bot workloads on both
servers and compare tick p95/p99, first-chunk latency, generated/sent chunks per
second, RSS, and Java allocation and GC. Use separate flat and fresh seeded
world runs to distinguish tick/network work from world generation.
