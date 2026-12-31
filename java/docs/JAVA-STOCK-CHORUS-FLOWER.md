# Ordinary stock chorus flower source turn

Reference: Calx `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`, native compiler `d41d6e119a66983359184bdde464281da7c4debb`, Minecraft 26.4.1. This is the ordinary selected local `world.random_ticks.grow_chorus_flower` lifecycle, not the configured chorus plant feature. Stock Java reads above before the height/age check, uses the native pillar count and conditional RNG, reads the root connections down/up/N/E/S/W, and only reads them for an actual vertical or successful side-growth root conversion. It no longer reads speculative side connections before side attempts. Native branch attempts, sequential occupancy checks and growth/death events retain their original order.

The existing held FULL footprint and physical cell writer remain responsible for admission. The root preflight still occurs before any side writes; all chorus-plant connection projections use the identical non-block-entity `canReplace` gate, so this check no longer needs a speculative connection read. Both vertical targets are still preflighted before committing; an unsuccessful physical publication does not manufacture a level event. No generation feature, new dynamic block authority, loot, water, custom state or permission behavior is added.

Reproduce the actual native witness with the pinned source functions `chorus_joined`, `chorus_room` and `grow_chorus_flower`, native RNG and exact stock registered block facts:

```
python java/tools/reference/reproduce-stock-chorus-flower.py <native-checkout> <calx-compiler> <server-bundle.jar> > native.tsv
```

Uncompressed SHA-256 `4fd6da31f9dd8bfae2990254654c0811692c8525649d2ceca31641d0123f29ad`; committed gzip SHA-256 `40e6a036dbc6e0d186e039ef315654a613573dd4a1190cf65ca89055f5e5d3db`. `StockChorusFlowerNativeTest` compares 1,296 complete source turns, 13,151 ordered state reads, 1,412 ordered draws and final RNG seeds, 1,764 direct flags-2 writes, and 1,060 ordered level events. There are 400 vertical turns, 304 successful branch turns with 524 side events, 136 dead turns, and 456 quiet turns (including mature, occupied and height-bound controls).

`StockChorusFlowerPhysicalTest` exercises 18 actual held dry local selected ticks through `LiveRandomBlockTicks` and `StockLevelRandom`. The physical witness starts supported pillar stems already connected to their vertical neighbors; the native growth source reads only their block type. It also checks the native root-UP property correction when the new vertical tip is placed (the existing nested shape owner, not an explicit write from the extracted random-tick function). It observes three vertical, three branch, three death and nine quiet turns, 22 ordered flags-2 writes including nested root conversion, 13 ordered level events, and all 73,728 cold Anvil block cells equal to their expected final state. The existing `LiveChorusGrowthTest` passes independently, including sequential rejected duplicate, cross-column branch, height and unavailable-holder refusal.

The executed-source read transcript is for stock in-range static source observations plus height-bound controls, not a general native world or plugin guard replay. No component or end-to-end speedup is claimed.
