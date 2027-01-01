# native owner-local resident turn plans

Java base a707f9a, native 0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0,
compiler ff3db0faa92327a95489169732761d34c24ce9a7.

Native Entities.begin_tick appends global tick-list positions to the
assigned owner's turn queue. begin_owner presents that owner's cursor;
inspect_head distinguishes idle, worker-eligible and coordinator-only
heads. Native items are coordinator-only. A mob's worker eligibility
also depends on pending receiver/rider/post actions, frozen body rows,
the immutable foreign cut, mutable local reads, terrain and path
constraints. An owner index is not permission to execute those workers.

Java ordinary item and living phases now consume actual owner-local
queue links over their immutable existing ResidentTurns membership.
A head records the position from the source tick-list, not dense body
slot order or coordinates. All heads remain coordinator-only. The
coordinator merges earliest global positions, allowing an adjacent
same-owner successor without a heap sift. Active, listed, removed,
movement, RNG, order, sidecar, and withdrawal checks are still those
of the existing body turn. The living plan is captured at its actual
phase, after loose-item work and the natural-spawn phase, not earlier.
New owner-store membership or placement invalidates cached plans;
the existing ResidentTurns cut identity distinguishes relists.
Stationary plans are reused. Before regional publication, for a
single owner, and for the separate admitted mixed-projectile loose
schedule, the existing traversal stays in place. No new worker,
foreign mutation or actual split execution is authorized.

## source witness and physical proof

The native fixture stock_resident_owner_turns_fixture.calx runs
native Entities.migrate, begin_tick, begin_owner, next_up, tick_next,
end_owner and end_tick with real native items and quiet ordinary
cows in alternating physically separate columns. Three real relists
include negative packed-Y order and one tick not activating the
negative-Z columns. The 48-row table records the per-owner head,
tick count, raw feet bits and the cows' current hurt timers.

* Native fixture SHA-256:
  62a39d0c0cda991b3a955747b57b93e1e76da9ff704ba015ad6765e1db79173e
* Native executable SHA-256:
  573203c86d85e2f4e966344695e6e47ff910c758234bfa02dcd967ea916e4408
* Sealed TSV SHA-256:
  19ae021727824f611a399c3d344bdc4fa6d55cd55e53ba3cda19b42a90c76878

StockResidentOwnerTurnsTest uses the actual existing TicketedStockLevel
forced tickets, two published region owners, FULL columns, and
LiveItemEntities.tick/physical entity Anvil flush. Across four ticks,
eight items and four cows match all 48 native head-state projections,
including item ages and cow hurt-timer decrements (no extra or lost
body turns). All 16 owner/family order subsequences match actual
ResidentTurns and owner queue consumption. Actual held region demand
and live column sets are unchanged; all twelve physical rows reopen
cold. The plan's cached identity, retirement and 729 three-queue
interleavings also pass.

Regression suites: StockResidentForeignCutTest (432 native before/new
reads), StockItemMergeOrderOwnerTest (22 native physical survivors),
StockResidentTurnListPhysicalTest, ResidentMergeDurabilityTest,
WholeRegionsBarrierTest, StockLidLivingFallOwnerTest and
StockLidItemFallOwnerTest. No new cross-owner motion, linked actor,
mixed-family global order claim, network or plugin paths. A full
native begin/read/end cut for all bodies, worker-safe callback staging,
joint family scheduling and ascending typed worker completion are
still prerequisites to concurrent regional body ticks. No percentage
or measured speedup claimed.
