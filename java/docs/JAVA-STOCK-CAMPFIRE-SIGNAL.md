# Stock dry campfire signal fire

Native `SHAPE_CAMPFIRE` recomputes `signal_fire` only when notified about the
block below, enabling it for any axis of hay and disabling it otherwise.
The normal and soul campfire keep every other property and their existing
campfire block entity. Native `Level.make_block_entity` keeps the same-kind
entity and rebinds its ticker; `update_ticker` clears the transient recipe
hint even when its ticker kind is unchanged (CAL-711).

The ordinary stock live owner previously scheduled contained water but never
ran this dry shape branch. It now applies the exact projection to the actual
held block. The same-type editor requires the current support state and an
existing checked unique ordinary campfire cooking row before committing.
Only the successful shape change retires that campfire's recipe hint, after
the physical terrain save and before the normal flags-2 publication. Nothing
writes the cooking row, starts cooking, creates a block entity or spawns an
item on this shape transition. Other directions and already-correct signals
do not change the state or hint. The existing wet fluid scheduling is left
unchanged; this patch does not port the wet signal branch or general same-type
campfire ticker lifecycle.

Enabled for the existing ordinary vanilla/no-world-overrides/non-replay
stock realms. No new player, item use, plugin, custom registry, or provider
authority is introduced.

## Source witness and physical acceptance

`reproduce_stock_campfire_signal.py` verifies the pinned native
`src/worldgen/shapes.calx` and `src/server/level.calx` hashes. It extracts
the exact SHAPE_CAMPFIRE branch and recipe-hint removal fragment from
`Level.update_ticker`; it also verifies the same-kind retention/ticker
rebind branch of `make_block_entity`. Actual native Facts identify the
campfire and soul campfire entity kinds, hay and direction/state properties.
The small local source adapter does not claim a full native Level run or a
native cooking trace. Native compiler d41d6e11; TSV SHA-256:
`9415042629938a4dd5c66446b3c90e6bd22254d2bb9a665120a5a2785232d7ac`.

960 native projection/hint rows cover 32 dry states, all six directions,
three hay axes, stone and air. The physical test uses ordinary held FULL
Anvil columns and the actual `OnlineWorldFactory` and terrain editor.
Existing stock campfire cooking is used only to establish four real warm
recipe hints before testing the local shape transition; no new cooking
behavior is introduced. All 32 dry states receive lateral or top notifications,
same-signal bottom changes, then a single flags-2 signal transition.
The four warm hints survive the no-op cases and retire before actual outward
publication of the changed state. All cooking NBT fields (including an
opaque saved field) are byte-preserved. Thirty-three physical cooking rows
are checked after cold reopen, including the untouched wet control and its
unchanged five-tick water queue; no shape transition consumes RNG or creates
additional items/events. This is a scoped ordinary stock state/ticker
lifecycle witness, not an end-to-end parity or performance claim.
