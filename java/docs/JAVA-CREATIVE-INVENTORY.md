# Authorized creative inventory edits

`CreativeInventory` ports the policy in `src/server/network.calx`
(`creative_stack` and `creative_slot`) at Calcite
`2246d8100a78d9ab7784a3907e5d95fb0e051c80`. Only the authenticated
owner's infinite-materials flag authorizes a change. Readiness, the
virtual-menu correction, stack/registry validation, item features and
destination save limits retain their order. The result slot and slots
above 45 cannot be changed. A legitimate edit updates the selected-hand
owner where applicable, applies its slot effects, then reconciles the
same inventory prediction state as ordinary clicks. A protected
projection or existing stack is corrected without replacing it.

A supported negative-slot drop consumes 20 from a per-owner throttle
with a threshold of 1,480 and one unit of decay per tick. Empty drops
consume the same amount; a rejected stack or unauthorized request does
not. The owner must schedule the matching network tick, keep the
throttle snapshot across handoffs, and supply actual game-world drop
and equipment effects. This patch does not open or change a listener.

The included `PlayCreativeSlotPackets` stack adapter deliberately handles
only empty or unpatched registry-validated stacks. It never treats an
unimplemented component patch as an empty stack. Full untrusted
component decoding, registry restoration, crafting-result effects and
live world effects remain owner-supplied. The tests use no network.

`CreativeInventoryTest` checks 19 bodies generated and decoded by official
Minecraft 26.4.1, then checks authority, slot/state values, drop and
equipment observations against that same listener invoked in isolation
by `tools/CreativeSlotVectors.java`. Java-only tests cover the pinned
Calcite virtual-menu, protected-stack correction and save-depth
branches. These are not additional published sealed probe cases.
