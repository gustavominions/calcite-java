# Stock structure processor outline fullness

The native `Processor.LavaSubmerged` in `worldgen/template.calx` tests
`Facts.shape_full_block`, not collision fullness. Those flags are distinct
in Minecraft 26.4.1: the native `world/block_facts.calx:outline_differs`
contains 41 stock state IDs with full outlines and non-full collision
shapes. Java's existing detached `StockStructureProcessors`, called by
`RuinedPortalPlacement`, previously used collision fullness and thus
selected lava in those cases despite the full outline.

`StockOutlineFacts` ports that precise pinned stock fact; all ordinary
collision users keep their original semantics. Only the existing
lava-submerged processor uses it. No custom state or dynamic shape
provider is inferred from the stock table.

`java/tools/native_stock_outline_processor.calx` (copy into the pinned
Calx `0a957126` source tree as `src/test/native_stock_outline_processor.calx`)
uses the actual native facts and the exact native processor branch to emit
a reference transcript. The Java witness `StockOutlineProcessorTest`
executes the actual detached processor rather than a second copy of its
condition, on all 37,840 states at source lava, level-7 lava and stone:

- 3,475 full collision shapes, 3,516 full outlines, 41 outline-only;
- 113,520 actual processor decisions (68,648 lava replacement branches,
  44,872 retain branches); position, data and terrain remain unchanged;
- 529,764 exact reference bytes, SHA-256
  `b0c2fd250eb6837806664f0ce64a600cd35b0fd9082004370d2a9ac2b3ad5825`.

The focused witness needs the pinned `CALCITE_TEST_FEATURE_FACTS` input.
It proves this processor decision, not complete portal placement, all
structure layouts, or any new live-world owner.
