# Ordinary closing forced/portal ticket serialization

Native sources: `world/tickets.calx` (`TicketStorage.parse`,
`activate_all_deactivated`, `purge_stale`, `deactivate_on_closing`,
`pack_slots`, `pack_table`), `server/level.calx`'s
`deactivate_tickets_on_closing` / `take_dirty_tickets`,
`server/network.calx`'s closing and `save_dimension_in`,
and `Saving.Save.DimensionData`.

The existing actual local stock runtime already restores bounded
forced/portal tickets and checkpoints their portal counters. At terminal
stop the old scalar writer kept the original records' relative order.
Native deactivates its active table and packs the deactivated table's
iterator order. This change ports **only the differing terminal packed
order**, from the already owned actual graph, without mutating it.

The original physical active table, including its primitive probing
layout, is copied exactly into a detached no-listener ticket table.
Native-style deactivation and packing operate only on that detached copy.
No live holder, ticket creation, deactivation, addition, expiry, loading,
simulation, generation, admission, user/peer/network or permission change
is performed by this projection. The existing store drain and terminal
publication ordering are unchanged. This is not a general native stop
flush/order or live ticket-state port.

The ordinary local no-plugin/no-replay policy may select it only while
the existing peer/managed/PREGEN roster guards have never observed an
unsupported owner. At most 16 actual previously verified canonical
current forced/portal anchors, at most 32 rows. All active graph records
must be the existing known stock types and levels; no pending inactive
table or other runtime ticket (including UNKNOWN/shadow) is projected.
Exact forced anchor set must equal the existing saved bank; the live
current portal counter map must equal the detached packed records and
all their keys must already be in the known physical bank. Unrecognized,
noncanonical, duplicate, old, missing or different-path saved data or
unproved physical identities are left to the former scalar path. A
newly unpersisted portal anchor cannot enter this order-only cut.
Already identical scalar terminal results remain on the previous no-op
behavior; no native no-op journal-count claim is made.

For the changed order, use the fixed already existing dimension name
and actual exclusive lease. Verify the source and original physical
parents. Force the specific private stage, append its exact typed
dimension journal intent, re-verify its identity and source immediately
before rename, then retain the actual new physical image. On
uncertainty, the same sticky save/rescue fence retains the source. No
new journal record kind or recovery admission is introduced.

## Evidence

* `StockClosingTicketSaveTest` / `StockClosingTicketsGraphFixture`:
  actual existing stock graph loaded from nine canonical physical rows,
  four portals, one ready center aged 7→6 (others 300/1/0 unchanged).
  Detached projection preserves the actual graph timer, region
  placement and FULL demand sets. Physical stop and cold reload exact;
  unknown saved-field and runtime UNKNOWN projection guards preserved;
  actual halted JVM after journal before rename and same-byte foreign
  stage refusal, then exact cold physical replay.
* `stock_closing_ticket_fixture.calx`: pinned native
  `TicketStorage.parse/activate_all_deactivated/purge_stale/
  deactivate_on_closing/pack` and actual `Saving.Save.DimensionData`.
  Both closing and next cold closing complete physical NBT envelopes
  match Java byte-for-byte, 666 bytes each (1,332 decompressed bytes
  total). Native key/tick/frame and its compressed file body match.
  Both outputs SHA-256
  `f99f13228000e95cf8002c59342bd262ae118da414bcb0738024e7e374313879`.
* `OnlineClosingTicketTest`: actual ordinary local stock factory
  restores four existing canonical records, no game turn/peer or new
  input. Healthy stop publishes native terminal order, exact cold
  physical file and typed journal retirement.
* Existing `ChunkTicketsTest`, `ChunkDistanceManagerTest`, and
  `TicketedStockReadinessTest` all passed. This verifies the unchanged
  live graph, tracker, expiry/readiness paths rather than enabling new
  ones.

No general ticket admission, additional types, active player or
provider lifecycle, broader final native sync sequence, or whole-server
performance/parity claim is made.
