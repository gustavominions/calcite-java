# Native contiguous cached-save NBT arrays

The pinned native D258 implementation in `nbt.tag` reserves one complete
span before writing an array's big-endian bytes. In particular
`put_ints` and `put_longs` store directly into owned output, including
unaligned offsets. Chunk palettes and heightmaps contain many such
words, so the Java cached named storage writer now owns a contiguous
primitive output span rather than calling the stream once per word.

Only `NbtCodec.writeNamedWithPaletteCache` (the existing
`StockPaletteSaveTables` cached save route) selects this owner. The
network and ordinary named writer, read/parse paths, depth/length
handling, immutable array accessors, and palette identity validation
are unchanged. All primitive arrays still emit the original NBT type
and signed element count, with their exact big-endian values; byte
arrays retain their existing bulk writer. Java 21 plain byte-array
view VarHandles support unaligned offsets without native pointers.
The output buffer belongs to a single save and is never exposed.
Counters still saturate exactly as the old DataOutputStream does;
there is no global buffer, new provider/holder/admission policy, or
extra serialized data. The controlled scalar cached writer is retained
internally for the paired tests.

## Native and physical receipts

- Pinned Calx source `0a957126`, `src/nbt/tag.calx` SHA-256:
  `e86479233f84fb8e774c6d56df3032b52b5c3fe651c4196704dad58bb3ce462a`.
- Compiler revision `d41d6e119a66983359184bdde464281da7c4debb`;
  executable SHA-256
  `644faefd21d0e62ad6f3457ae21c0319bfe0119723aaee58234d850f9b91bb57`.
- Direct native `Tag.Compound.write_unnamed` invokes actual
  `put_ints`, `put_longs`, and the byte-array writer; 22 lengths
  (0..4,096), all eight offsets, three primitive types: 528 named
  records, 211,872 signed cells, 926,296 exact bytes. Both scalar and
  cached output match; network output also matches after removing the
  named root header. Depth refusal and defensive array ownership remain.
- Raw native fixture SHA-256
  `3ce4cf9aa1afefb1eb99decfee08882817e3f8c42292d6f77f5afff57b5572ab`;
  deterministic gzip SHA-256
  `e9a2bc1747fa7241cbb7317d2aa1ba3334e3e227dd59a86ff482ac834fda091d`.
- Reproduce from the pinned source checkout:
  `python3 java/tools/reference/reproduce-stock-packed-storage-arrays.py . /path/to/pinned-calx > packed-storage-arrays.bin`.
- Existing exact stock save-table production test: all 37,840 block and
  68 biome payloads, 8 complete native FULL documents re-encoded through
  the cached section writer and physically written/read from Anvil,
  original palette identity/depth/custom controls and four simultaneous
  writers. Raw bytes and prior native hashes are unchanged.
- Additional actual generated native FULL witness
  (`native-managed-generated-full.nbt`, SHA-256
  `63e86c81d69ec45a9f56f20196203e5ccf939e4d932ae839ae2deff556322fa6`):
  24 native generated sections, 47,684 exact cached writer bytes and
  physical cold MCA. This is an ordinary fixture read/write test,
  not a new provider or loading route.
- `StockPackedStorageArraysTest`, `StockGeneratedPackedArraySaveTest`,
  `StockPaletteSaveTablesTest`, and `WireSelfTest` all pass with the
  final source.

## Scoped Java-vs-Java A/B

Each paired path uses the same exact input tags and same identity lookup
of already encoded palette entries. The eight native FULL save-table
profiles, one actual generated FULL, and larger signed native int/long
array rows are read once; full bytes from both writers are compared to
the native fixture before timing. Six fresh Java 21.0.13.1 JVM forks,
CPU5, SerialGC, 384 MiB, scalar/packed/packed/scalar/scalar/packed,
four warmups and seven measured rounds per stage. The ordinary stage
writes five FULL profiles 32 times; dense writes three profiles eight
times; generated writes the real FULL 128 times; the native array
stage writes its larger rows eight times. The measured checksums
agree in all 168 samples.

The initial reservation directly grew to the larger of required length
or twice the old capacity. Its dense profile allocated 17.4% more than
the scalar path. That variant was corrected in one bounded pass:
choose the old scalar writer's final repeated-doubling capacity with
one arithmetic calculation and only one allocation, instead of
allocating every intermediate buffer. Its exact/native/cold regression
was rerun and the final pair repeated once. The initial measurements
remain available separately.

Final median of per-fork medians:

| Stage | Scalar wall ms | Packed wall ms | Scalar CPU ms | Packed CPU ms | Scalar allocated B | Packed allocated B |
|---|---:|---:|---:|---:|---:|---:|
| Ordinary FULL profiles | 30.9532 | 14.5850 | 30.5306 | 13.4903 | 46,152,192 | 45,687,296 |
| Dense FULL profiles | 30.2950 | 20.7407 | 30.4665 | 19.8678 | 31,419,456 | 31,266,496 |
| Actual generated FULL | 23.5301 | 10.2549 | 17.9682 | 9.2726 | 23,936,000 | 23,936,000 |
| Native primitive arrays | 17.3720 | 2.4967 | 15.4680 | 2.2606 | 31,829,760 | 19,199,744 |

All three paired per-fork CPU medians favored the final writer in each
stage. Median CPU speedups are 2.26× ordinary, 1.53× dense,
1.94× actual generated, and 6.84× array-stress. Allocation is now
slightly lower on ordinary/dense, unchanged on actual generated and
39.68% lower on the array-only workload. Wall timings show pronounced
shared-VM co-tenancy (particularly the last generated fork); report
these as bounded serialization gains, not a complete world generation,
server tick, or Java-versus-Calx result. There is no extrapolation
from array-only speed to overall server throughput.

Initial raw data:
[native-stock-packed-nbt-arrays-java-ab-initial.tsv](evidence/native-stock-packed-nbt-arrays-java-ab-initial.tsv).
Final raw data:
[native-stock-packed-nbt-arrays-java-ab.tsv](evidence/native-stock-packed-nbt-arrays-java-ab.tsv).
Runner: `BenchmarkStockPackedStorageArrays scalar|packed`.
