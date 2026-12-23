# Live stock farmland and dirt paths

Native reference: `3184491e`, `src/worldgen/shapes.calx`
(`SHAPE_PATH`, `SHAPE_FARMLAND`), `src/worldgen/survive.calx`
(`SURVIVE_PATH`, `SURVIVE_FARMLAND`) and `src/world/block_updates.calx`
(`FarmlandBlock`, `PathBlock`).

- Both block types schedule one priority-zero block tick only on a
  disallowed upper-neighbor change. The legacy stock solidity bit is
  used, not collision non-emptiness. The pinned fence-gates and
  maintains-farmland tags are expanded once.
- At execution, farmland rechecks the current loaded cover, but a
  scheduled path converts even if the cover was removed. Replaced block
  kinds are excluded by the scheduled owner's normal identity check.
- Before the flags-3 dirt replacement, the scheduled path uses the same
  realm entity-displacement callback as random farmland drying, including
  the resident, loose-item and player owners.

`LiveSoilCoverTest` runs actual saved stock terrain through the online
world factory and active forced-ticket simulation. It exercises wet
farmland, disappearing covers, permanent path and farm covers, tagged
fence gates, irrelevant side updates, stale queued kinds, physical item
rise by one sixteenth before the block change, flags and callback order,
and Anvil reopen with a pending one-tick record at priority zero.

The stock native `block_change` game-event dispatch is not newly
implemented here. No fake packet or loot substitutes for that event.
