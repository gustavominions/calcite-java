# Current stock block-drop rule at mining completion

Native Calcite `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`,
`src/server/network.calx` (`rule_changed`) sets the live
`block_drops` flag on each level. The existing Java
`LiveDiggingIngress` already implements ordinary loot suppression
through a BooleanSupplier (including its preexisting RNG operations,
block-break checks, and exact ordinary tool wear/statistics).
The actual ticketed player nevertheless passed its prepared
startup boolean, so an authorized live rule change never affected
that player's later mining.

The actual factory now exposes the existing current stock rule with
a primitive fallback for detached/recorded owners. The existing
ordinary digging owner samples it at completion; no new loot
kind, entity, RNG stream, block access, command, permission, plugin
authority, or replay behavior.

`StockLiveBlockDropsTcpTest`: real production factory, pinned stock
assets, two distinct admitted synthetic encrypted clients in a
physical stock world with three ordinary stone blocks and saved iron
pickaxe damage3. Initial physical `block_drops=false`. A non-operator
cannot change it. The miner breaks the first stone while false:
actual block replacement and tool/stat updates occur, no item.
For the second and third blocks, the authorized peer changes the
rule after actual START and before STOP, to true and back to false.
Only the second break produces the existing one cobblestone item.
Both real peer trackers receive exactly one item spawn with the
same UUID and exact stock item metadata body. All three actual
START/STOP acknowledgments and physical block replacements are
observed; final mined count3, tool damage6, one physical cold
cobblestone with the same actual UUID, final false rule, and two
healthy drained player saves. The unmodified factory fails at the
second break's expected current drop count (0 instead of1).

`OnlineStockBlockDropsGateTest` verifies actual current false/true
over opposite saved values and identical recorded fallback behavior.
The broader #1689 remains partial. No new native full-server RNG,
official-client or plugin event parity is asserted.
