# Stock redstone paired doors

Pinned Calx `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`: `world/block_updates.calx` DoorBlock.neighborChanged and toggle_sound, `worldgen/shapes.calx` SHAPE_DOOR, `worldgen/survive.calx` SURVIVE_DOOR, `world/block_facts.calx` toggle facts and `registry/builtin.calx` registered holders, `test/receivers.calx` door. The actual stock receiver accepts a power edge if either half is powered, except a notification whose source is the same door kind. The notified half's open and powered become the current signal, and its counterpart follows the same facts preserving its half. Both publications have flags 2. There is a registered broadcast sound before the two outward block publications only if open changes, with one f32 level draw and independent sound seed, centered at the notified half. Iron is included for redstone but remains excluded from hand use.

The Java receipt is limited to a fully held and matching same-column intact pair on full support. Both plain state edits are staged in the existing lighting owner and saved as one column image before either publication or sound. Ordered outward feedback is retained with the pending edit; actual failed physical save emits no sound or half publication, and retry emits each once. This preserves native outward ordering without claiming native crash-time in-memory ordering.

Run `calcite.runtime.StockPoweredDoorTest` with assertions enabled. Actual ordinary redstone edits drive all 22 stock door types against both halves, including iron, waxed copper, and both initially manual-open and initially closed states. The witness verifies 92 ordered flag/state half publications, 38 complete registered broadcast bodies and level pitch draws (including silent rising and falling power edges), both-half signal OR with the original source removed while the opposite source still powers, refusal of inconsistent pairs, and same-door-kind source immunity. A forced physical save refusal proves both halves are in the same replacement image yet neither is changed on disk and no feedback is emitted until retry. Anvil reopen validates saved half properties before a second full pass. Reuses the 22-row native door holder fixture from the ordinary manual slice.

Placement, support-loss/orphan removal and loot, wind-charge and copper-pair transformations, custom doors and arbitrary game-event listeners remain outside this paired state/sound scope. Official-client acceptance is not claimed.

### exclusive adopted overworld

The saved private circuit uses the same powered-door owner when both halves
are present, equal apart from `half`, and stand on proved stone. Both halves
and the source-less event radius must already be held. The notified half and
its counterpart are one terrain change, published in that order with flags 2.
Only the notifying half may sound or post; a power change without an open
change is silent. A malformed pair refuses the turn before the clock advances.
This adds no hand interaction, guest authority, or listener ownership.

`calcite.world.ManagedButtonRuntimeTest doors` exercises a saved stone
button, target, and observer pulses against five door pairs. It cuts the
journal after turn four, checks both halves and the queued follow-up after
reopening, then checks the closed pairs at turn eight.
