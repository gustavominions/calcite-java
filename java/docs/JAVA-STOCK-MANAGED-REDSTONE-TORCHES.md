# redstone torch support and feedback in the exclusive adopted world

Port of Calx `world/block_updates.calx::torch_powered/torch_tick` through
the actual managed block timer. A floor torch samples the stone below; a
wall torch samples its exact attached stone. Only the actual saved timer
may publish its lit bit with flags 3. Native neighbor notifications may
schedule a priority-0 two-turn check, even if an existing timer rejects
the duplicate. The level-local recent-off history forgets records only
when older than 60 turns and follows the native cold-open lifetime. At
the eighth off edge, the real burnout level event 1502 follows the
published extinguish and requests the 160-turn retry. No new actor,
listener, drops or random draws are introduced.

`calcite.world.ManagedButtonRuntimeTest torches` uses a real attached
stone button for the floor torch and a self-driven wall torch with a
linear dust path and delayed repeater feedback. The wall circuit burns
out after eight falling edges (turn 57) and its exact physical timer
survives a compound journal cut at turn 59 and two bounded cold drains
until it relights at 217. The ordinary torch regression separately checks
the exact age 60 vs 61 boundary. All rows, wire strengths, emissions,
clock and resident identity remain checked.

The subsequent native two-ring wire evaluator now admits the same stepped
feedback circuit. Both floor and wall oscillators burn out together and
relight at turn 217. See JAVA-STOCK-WIRE-POWER-NOTICES.md.
