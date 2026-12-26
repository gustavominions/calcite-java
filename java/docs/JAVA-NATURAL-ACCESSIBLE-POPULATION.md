# Natural population's current held FULL cut (#1806)

Source: Calx `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`,
#1806/CAL-3203. Native `world/entities.calx::counted` and
`server/network.calx::counted_mobs` exclude hidden entity
rows. `spawn_state_of` then also requires that their column
is FULL before charging global/local population and the
spawn-cost observation. Not the same cut as entity-ticking
columns, nor the shuffled sendable candidate list.

Previously, the Java natural phase counted every admitted
resident column, although its normal late end-of-turn flush /
unload follows natural spawning. A withdrawn column could
therefore still contribute an already loaded live body or
corpse. The production TicketedStockWorld natural phase now
passes an immutable copy of its current published FULL demand
cut, using the same read-only current holder projection as
the existing bounded entity conditions. The supported
resident counts and density/cost observations, plus the
existing kept opaque global category count, use that cut.
The native candidate/listed/ticking scopes and all cap/phase/
RNG/constructor rules are otherwise unchanged. No extra
column is generated, loaded or admitted to manufacture a
complete population, and unsupported opaque local/category/
cost, native hidden/UNKNOWN accessibility and all full
world/entity-loader equivalence remain separate. Detached
direct phase fixtures can retain their explicit legacy owner
cut; the actual ticketed production call binds the current
published FULL projection.

`NaturalAccessiblePopulationTest` uses real held FULL terrain
and physical saved entity rows. A separate ticket holds a
nonpersistent dying cow (or a kept horse) in another column.
The first phase is cap-blocked. Removing the other ticket
leaves the same admitted entity owner and untouched Anvil
bytes, but removes the FULL demand; the next real natural
phase ignores its count and cost observation, admitting one
closed origin read. Both global and local cow caps and the
kept opaque global cap are witnessed. On cold physical owner
reopen with both columns published, the cap blocks again.
The earlier owner fails on the withdrawn row's cost read
(10 vs 9) before it can reach the origin assertion.

## Player removal close-out

The separate dead-player natural roster also needs the real
session entity presence. A dead player may retain a loaded
motion snapshot after `BoundedPlayTranscript.Session::
retireTicketedDeathView` marks ticketPlaced false and leaves
the level. `PreparedWorldPlay.followResidents` now passes its
existing `preparedEntityInLevel()` fact to the natural-only
observation, so later still-loaded updates cannot reintroduce
that removed player. The other resident rosters and session
retirement, respawn and permission behavior are unchanged.

`NaturalDeadPlayerRosterTest` adds stale-loaded-but-removed
observation and same-UUID re-entry controls on the actual
natural phase. `TicketedStockWithdrawalTest` separately passes
the real 20-tick session retirement/holder transition.

The new test and nine regressions pass with `-ea`, including
the previous dead-player/corpse-cap fixtures, 96 mixed-category
tapes with 1,359 admissions, 320 candidate tapes, 256 FAR pairs
(502 equal rows), 32 monster continuation tapes, 12 physical
grass admissions, selector/Alive conditions and stock player
turn/withdrawal. This is a bounded stock owner cut, not full
native accessibility, server TPS or official-client parity.
