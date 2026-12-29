# saved stock pressure plates in the exclusive adopted world

Port of the native `BasePressurePlateBlock.tick/checkPressed` in
`src/world/sources.calx`. This owner uses the actual saved timer queue
and already listed FULL entity sections. The physical resident roster is
admitted before the first plate callback, not guessed empty. Living-only
plates count actual resident mob body boxes; ordinary wooden and weighted
plates also count physical loose items and experience orbs. An opaque row,
unsupported support, or incomplete source-less event halo refuses the turn.

Only an existing powered plate's scheduled recheck is admitted. A stale
unpowered scheduled row is consumed without an effect. Changes use flags
2 and the native two neighbor sets. A weighted nonzero-to-nonzero change
is silent. Release has one exact stock click and source-less
`BLOCK_DEACTIVATE` post; any continuing signal must own its fresh tick at
10 (weighted) or 20 (ordinary) ticks with priority 0. No guest/player
motion or new entry into an unpowered plate is admitted.

`calcite.world.ManagedButtonRuntimeTest plates` exercises all 17 stock
plate types, including stone's living-only filter, two weighted counts,
item expiry, an attached support lamp, the shared sound seed order and
exact cold journal recovery of terrain, entities, clock and queue. It
also checks refusal before any physical mutation on unsupported support.
