# Native single-element jigsaw order

This is a source-layout port of the pinned Calx `src/worldgen/jigsaw.calx`
`place_children`, `template_jigsaws_order_into`, and `can_attach_turned`.
The existing eager Java branch is still the default. The reference branch is
selected by `-Dcalcite.referenceNativeJigsawSingleOrder=true` only for the
authenticated complete stock template/pool catalog (245 pools, 1,291
templates). No new structure, custom data, provider, or saved-chunk admission
is introduced.

For single/legacy target elements, retain the raw immutable palette and
reuse the shuffled index prefix across attempted rotations. Select the
palette with the existing position-seeded independent legacy RNG; consume
the same Fisher-Yates draws on the placer RNG and stable descending selection
priorities. Check attachment directions and names on the raw connector before
rotating its position. Per target element, the raw rotation-zero interior
links establish the invariant expansion span once; existing pool/fallback
resolution and height guards remain. List/feature elements, source connectors,
initial pieces, available-volume checks, offsets, junctions, and save order
retain their existing paths. This does not extend unsupported template
features or assert a performance improvement.

## Correctness evidence

- Native source commit `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`;
  compiler `ff3db0faa92327a95489169732761d34c24ce9a7`;
  source file SHA-256
  `cedb4b6bf169d9626e43028b1b315a760309c06b757998d614770ee83b404535`.
  Actual native adapter SHA-256
  `563b285fe6f16610276dcaa3ee4611f5108a5b4f60f8444bb73c74d87da1a51d`.
- All 89 cases from `expected/26.4.1/structures.json`, including placements,
  rings, ordered starts and bearded queries, were passed separately through
  the actual native adapter and the Java candidate. Native canonical digest
  matched every sealed golden; Java output metadata and each blob were equal
  to native. Total 4,859,848 bytes; SHA-256 of concatenated binary sealed
  digests in expected-file order:
  `2b0db434bf38439a35a05f01fdeb07bdaac13598cb31e641a0d332cc8363bb66`.
  Existing `java/tools/bench_oracle.py` framing, `workload(...,['structures'])`,
  `pack`, `adapter`, `run_frame`, and `digest` were used for comparison only,
  not timings. Each pair of adapter processes was closed after eight cases.
- `NativeJigsawSingleOrderTest`: 1,024 ordered connector/RNG-tail
  comparisons over changing palette sizes and both RNG kinds; 3,409,920
  attachment comparisons for rotations, source axes, rollable and name
  controls. Reused order prefix cannot read stale entries.
- 24 separate native single-start receipts for two coordinates each of 12
  stock fixture groups (camps, ancient city, bastion, outpost, trail ruins,
  trial chambers and five village types); 23 positive jigsaw starts, 1
  non-jigsaw weighted control, 2,033 jigsaw pieces and 1,120,122 identical
  native start bytes. The test independently regenerates the starts and
  checks each raw network-NBT SHA-256, writes the structures to real
  compressed Anvil region files, closes and reopens read-only, then compares
  entire Java chunk bytes and the native start payload. These are physical
  saved metadata fixtures, not a claim of FULL generated terrain or runtime
  structure loading authority.
- Existing `JigsawCandidateIndexTest`, `JigsawStockTest`, and
  `JigsawCampsTest` passed with the candidate enabled, including the
  smaller camp-only catalog which retains the eager path.

Use JDK 21 and the three existing verified local test assets
`CALCITE_TEST_JIGSAW_BUNDLE`, `CALCITE_TEST_STRUCTURE_ASSETS`, and
`CALCITE_TEST_SURFACE_ASSETS` when executing
`calcite.world.NativeJigsawSingleOrderTest` with `-ea` and the reference
property. Native receipt rows correspond to the first two coordinates of
the same-named `starts-*` cases in `cases/structures/generated.json`,
each run with only that one operation. No timing evidence yet; default
promotion requires isolated fair A/B with identical results.
