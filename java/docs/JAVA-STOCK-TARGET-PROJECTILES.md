# stock snowball target pulses

Source: Calx `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`,
`server/network.calx:target_struck,target_strength`; existing release
follows `world/sources.calx:source_tick`.

The stock snowball's accepted ordinary block ray hit calls the active
dimension's block owner. The native across-face distance uses the two
tangent coordinates of the actual hit point, including negative floors.
It produces power 1 through 15. When a target already has a pending
scheduled block tick, the hit does not reset the pulse or change the
power. Otherwise the actual world edit publishes with flags 3 and an
eight-tick normal-priority release is scheduled; even an unchanged
strength starts the timer. A refused state change cannot publish a
timer as if it had succeeded. A vetoed collision, an entity collision,
a world-border ray hit, or a non-target contributes no redstone change.

`StockTargetProjectileTest` checks 3,468 exact source-derived integer
face strengths over six directions, negative coordinates and a 1/32
grid. It runs 11 actual stock block ray hits in held columns through
the production resident and block owners, covering all six faces, two
hits in the same turn, a previous queued pulse, same-strength admission,
veto, and stone. It verifies the linked physical Anvil writes, original
queue order and delays, late release after reload, and the saved vetoed
projectile. Existing gone-source/snowball/sculk/phase tests pass.

The stock target redstone response is now live. Player target-hit
statistics, advancement triggers, arrows/tridents, target placement
power normalization and other projectile-reactive blocks are not
claimed by this change. This is a separate existing block-event
prerequisite, not a completion of the remaining #1753 sculk listener,
cushion or mount behavior. No native server executable was run for this
receipt.
