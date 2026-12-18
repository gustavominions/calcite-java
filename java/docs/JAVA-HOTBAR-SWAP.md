# Ordinary inventory hotbar swap

The `SWAP` action in container zero follows `src/world/menu.calx` at Calcite
`2246d8100a78d9ab7784a3907e5d95fb0e051c80`. Number keys 0..8 address menu
slots 36..44; button 40 addresses off-hand slot 45. Other buttons leave the
menu unchanged. A recognized key with a negative target reports a click
error. Whole-stack moves and exchanges keep the cursor unchanged. With an
oversized source and an empty target, only the target's capacity moves.

The source writes directly to the inventory via `putSwapSource`; the
target uses the normal player mutation callback. In particular, moving
a stack into the offhand by swapping a key can notify equipment mutation
when the offhand is the target, not when it is the key's source. The
authenticated owner provides those callbacks, may veto pickup/placement,
and can decline ordinary handling for special slots. An oversized source
with an occupied receiver needs the owner's general reinsertion/drop path;
ordinary handling delegates it without changing either stack first.

`HotbarSwapTest` replays twenty official 26.4.1 `InventoryMenu.clicked`
cases, including the offhand callback distinction, via `PlayInventoryBinding`.
`tools/HotbarSwapVectors.java` generates the native fixture using the pinned
registry setup. This adds no production listener or routing.
