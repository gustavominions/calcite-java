# native section entries in the ordinary loose-item owner

Source base `b6aec72ae59686c6c426535d901ad5f36c98ffe9`, pinned native
`0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`, compiler
`ff3db0faa92327a95489169732761d34c24ce9a7`. Native `Entities.into_section`,
`move_section` and `out_of_section` maintain the current section-entry
order; a body entering a new section is appended there, even if its
original world arrival was earlier. Native `found_items_for_merge`
visits X signed, nonnegative Z then negative Z, low packed unsigned
20-bit Y, and actual row insertion order. It checks accessible chunks,
the strict body-box intersection, except ID and removal status. The
separate world-arrival/tick order is not that section order.

The previous Java column owner indexed only original admission;
local item merge gathered intersecting candidates then sorted by
section and stamp. `LiveItemEntities.ItemColumn` now retains the native
entry rows under that very same physical column owner. The existing
arrival view stays intact for unrelated save/tick/selector consumers.
Actual admission, replacement, removal, relocation (including movement
within a column but across Y) and column withdrawal update/retire both
views together. Same-section replacement retains its original stamp.
The merge path walks the current occupied section rows with native
search bounds and ordering directly, using actual item box/removed
state rather than a stale materialized box. The resulting list retains
the earlier snapshot-before-merge semantics, without a final sort.
This is a source-ownership change, not a measured performance claim.

The explicit bounded foreign read cut now gets the same actual item
entry rows. Passive stock rows come from the existing live
`LiveResidentMobs.carrySections` directory, not a detached resident
census. The immutable union still uses the existing cross-family stamp
for exact mixed native ordering and physical root roster validation.
Ordinary live local ownership, accessibility, body physics, RNG,
withdrawal, save and ticket behavior are unchanged; no new actor,
world load, admission, player or remote mutable read. The actual live
per-owner mixed entity store directory, migration and COW completion
barrier are still missing; no runtime split or whole #1785 claim.

## native and physical evidence

`tools/reference/stock_item_merge_order_fixture.calx` uses native
`ItemEntity` movement, native `Entities.give_back` section relocation
and `merge_item`. All 18 previously sealed rows remain unchanged.
Two new actual same-held-column positive/negative Y-section entries
select C as the 64-count survivor before the earlier-admitted B,
which joined the section later. Native executable SHA-256
`bb21bbae1f0d378e5a78682e282c0958395ab76f5069d8b2c1ff49a7505946ac`;
22-line sealed TSV SHA-256
`2f00b876c6c4ca2f02c45e367692cf87bc051017ab8475a7101e3743ad3714c0`.

`StockItemMergeOrderOwnerTest`: all eleven actual three-item physical
MCA routes, 22 native survivor/count/age/pickup/raw position and
motion records exact; signed X, packed Z/Y, touching boxes, X/+Y/-Y
reentry, 40 ordinary turns, real durable merge receipt and total96
preserved. Each old Java owner withdraws its physical columns before
cold re-admission; eleven reopens and next real tick pass. The existing
324 native foreign reads plus 108 physical cold queries, ordinary
component merge, 80 native rest/replay/cold rows, and two physical
piston/lid-associated item moves pass. No cross-holder admission or
performance timing is claimed.
