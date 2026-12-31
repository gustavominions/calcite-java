# Ordinary stock retained-face vine shape

Reference: Calx `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`, native compiler `d41d6e119a66983359184bdde464281da7c4debb`, Minecraft 26.4.1. The local `VineBlock.updateShape` source reads each existing face's support, and for a horizontal face first calls `vine_supported` (direct attachment, then upper inheritance). If both fail, `vine_updated` obtains its own lazily cached upper fallback state. Java now retains that exact two-level source read order: the first failed horizontal face performs the extra upper read and subsequent failures reuse only the fallback snapshot, not the individual support check. The UP face uses the native top face of its upper neighbor, and a DOWN update is ignored by the same existing live dispatch.

The existing state-ID projection, static stock attachment facts, unknown/dynamic support refusal, held physical writer and empty-face removal owner are unchanged. The local source is neither the vine density walk nor configured feature placement. No new growth, loot, water, dynamic state, loading or permission behavior is added.

Reproduce the actual native `vine_updated`, `vine_supported`, `vine_has_faces` and SHAPE_VINE source branch with pinned native `Facts` and `attaches_at` stock geometry:

```
python java/tools/reference/reproduce-stock-vine-shape.py <native-checkout> <calx-compiler> <server-bundle.jar> > native.tsv
```

Uncompressed witness SHA-256 `49104924a58d1ee0fa02be27849a1f2f3123b080a6d0548d7aeac9b5bbcdb1d4`. `StockVineShapeNativeTest` compares 18,464 native shapes across all 32 stock vine face states and direct stone/glass, partial slab/air, upper vine/solid/partial/air support plots. Exact results include 72,692 ordered state reads, 10,734 changed nonempty retained faces, 2,986 empty-face outcomes, and 4,744 quiet outcomes (32 DOWN no-op). Of these, 6,552 cases require multiple upper reads. Two additional unknown-state/dynamic-support controls confirm refusal without inventing an attachment.

`StockVineShapePhysicalTest` tests the actual local stock support writer and live shape callback on eleven saved dry support changes. It verifies ten ordered flags-2 partial-retention vine writes, four actual upper-face inheritance cases, one DOWN no-op, one cross-column support edit and all 49,152 cold Anvil block cells. Every physical vine stays nonempty; native empty-face results are verified in the source matrix without expanding the existing disposal/loot owner. The existing `LiveVineGrowthTest` independently passes all existing random-spread, collision-face, around-corner, existing removal, density, world-rule, strict float threshold and cross-chunk cases. No performance claim is made.
