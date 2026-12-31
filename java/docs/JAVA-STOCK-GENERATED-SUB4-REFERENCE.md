# Native generated Sub4 block section reference

The pinned Calx `0a957126` `src/world/block_palette.calx` uses
`BlockContainer.Sub4` for fresh local palettes with two through eight
keys. Its one-, two-, and three-bit bodies hold 64, 32, and 21 slots per
word respectively. There are 64, 128, or 196 retained words for 4,096 cells,
instead of 256 nibble words. The ordinary disk and network width remains
four bits.

The Java implementation is **reference-only**, selected by the explicit
package-private generated-palette overload. The normal
`StockGeneratedSections` caller still constructs the original scalar
nibble body. No JVM flag, runtime policy, loading/provider route, or
holder/publication gate is changed. Existing generic BitStorage accesses
retain their previous implementation. The controlled body owns only
newly allocated words, preserves first-seen key order, rejects narrowing
an unused/malformed slot, and widens without key reordering on each
promotion. Its public width, disk packing, wire packing, aligned cells,
and copies agree with the scalar body. No historical or custom storage
is narrowed by default.

## Native proof

- Pinned source SHA-256:
  `0e2530fad124f70c18b9a29501638f025b3d8923d6239a3bcbb69daa27787f7f`.
- Compiler revision: `d41d6e119a66983359184bdde464281da7c4debb`;
  executable SHA-256:
  `644faefd21d0e62ad6f3457ae21c0319bfe0119723aaee58234d850f9b91bb57`.
- The reference executable calls actual native `from_4bit_direct`,
  `write`, `write_aligned`, `pack_direct`, `values_into`,
  `get_and_set`, and `copy_compact`.
- 28 complete cardinality/pattern cases, 728 snapshots, 672 mutation and
  promotion steps, and 56 physical cold Anvil sections. Both scalar and
  controlled paths match the native bytes/cells, including 1→2→3→4→5
  promotions, no-op/unused-capacity cases, and copies. Retained word arrays
  are 57,344 → 35,328 bytes (38.39% less) in this corpus.
- Native raw SHA-256:
  `b81541906c426ba918580987200670e1449049dce6abb4c15216a6af96a2937e`;
  deterministic gzip fixture SHA-256:
  `f580211c886d41eadbddb20516c5de8de1f12da59593b7079d4380831a522493`.
- Reproduce with
  `python3 java/tools/reference/reproduce-stock-generated-sub4.py . /path/to/pinned-calx > sub4.bin`
  from the pinned source checkout; compare the raw hash above.
- The final isolated source passes `StockGeneratedSub4Test`,
  `GeneratedCompactDiskTest` (98 sections, 401,408 cells, 9 cold MCA slots,
  135,940 raw NBT bytes), `PalettePackLocalTest` (120 exact cases), and
  `NativeStockGeneratedSectionsTest` (9 native columns, 98 sections,
  401,408 cells, 92,869 raw/95,589 packet bytes, 7 cold MCA slots,
  zero wrong width profiles).

## Controlled memory path rejected for default performance

The bounded optimized candidate uses Java 21's portable
`Long.compress/expand`, with exact lane packing and promotions. Six
fresh Java 21.0.13.1 JVM forks in scalar/sub4/sub4/scalar/scalar/sub4
order, pinned to CPU5, SerialGC, 384 MiB heap, 4 warmups and 7 measured
rounds per stage. These are **Java-vs-Java stage measurements, not a
Calx or whole-server benchmark**. 31 low-cardinality sections in the
actual 98-section native generated terrain corpus plus 28 native
cardinality cases (59 sections total) were used. Checksums match at
every stage and round.

Median of the three per-fork medians, measured before the final isolation
of the default generic accessors:

| Stage | Scalar wall ms | Sub4 wall ms | Scalar CPU ms | Sub4 CPU ms | Scalar allocated B | Sub4 allocated B |
|---|---:|---:|---:|---:|---:|---:|
| Construction | 6.2954 | 104.8926 | 5.7015 | 23.9153 | 38,242,352 | 23,943,216 |
| Read | 40.7964 | 114.8368 | 18.8775 | 25.4054 | 48 | 560 |
| Edit | 6.4640 | 81.9725 | 5.1978 | 19.4758 | 20,232,784 | 18,729,552 |
| Serialization | 31.1746 | 142.1830 | 17.9195 | 34.5650 | 70,869,552 | 63,529,008 |
| Integrated handoff | 129.8315 | 361.6775 | 86.2100 | 84.3426 | 80,428,080 | 69,510,704 |

Allocation is a per-stage thread allocation count; the tiny read counts
are instrumentation-sensitive. Wall time was noisy under the shared VM
co-tenancy, so the acceptance decision uses the substantive CPU
regressions in construction, reads, mutation, and serialization. The
integrated handoff is not a demonstrated speed gain. Retained **long
arrays alone** are 120,832 → 62,144 bytes (48.57% less); this does not
include the small direct key array or other object overhead and is
not a whole-heap claim.

Raw paired data is in
[`evidence/native-generated-sub4-java-ab.tsv`](evidence/native-generated-sub4-java-ab.tsv).
`BenchmarkStockGeneratedSub4 scalar|sub4` provides the controlled runner
for future investigation. The production scalar route remains unchanged;
the exact compact source is retained to document the native layout and
its memory/CPU tradeoff, not shipped as a default optimization.
