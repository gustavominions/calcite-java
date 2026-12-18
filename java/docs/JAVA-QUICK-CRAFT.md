# Ordinary player inventory quick-craft

The inventory menu now interprets start, slot, and finish drag clicks.
The port follows `src/world/menu.calx` from Calcite
`2246d8100a78d9ab7784a3907e5d95fb0e051c80`. It keeps the selected slots
unique and in insertion order, validates old/new phases, supports the
left split, right single placement, and creative-only fill modes, and
rechecks each ordinary slot on commit. It preserves the original divisor
when a chosen slot changes, caps stacks at the slot/item maximum, and
uses the normal pickup operation when exactly one slot was selected.
Non-drag clicks interrupt a pending drag; cancelled inventory plugin
callbacks reset it before the full correction. A negative middle slot
follows the existing reported-click-error path without erasing the
pending phase.

This uses the existing `PlayInventoryBinding` and slot/cursor prediction
handling. It does not change socket routing. Special slots remain outside
this slice unless an authenticated owner supplies their placement rules and
effects; on live players the same owner provides infinite-materials status.

`QuickCraftTest` replays nineteen native Minecraft 26.4.1 inventory
sequences, comparing cursor, slots 36..39, drag phase/mode/selection counts
and reported exceptions after all 85 steps. The independent fixture
generator runs the official `InventoryMenu.clicked` with a light player
and level stub that exposes the vanilla feature flags, using the pinned
`RegistriesProbe` to bind item defaults. It does not start a world. Additional assertions check plugin cancellation
and matching client predictions through protocol 779 and the inventory owner.
