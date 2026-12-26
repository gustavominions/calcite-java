# Stock accessible item numeric conditions (#1789)

Reference: Calx `0a957126`, `src/server/network.calx:
condition_count` has a dedicated count for `Condition.Entity`
when the selector is entity-wide, no distance/box, a positive
type=test for item or falling_block, and only Alive/Type tests.
It visits every owned level for a non-world-limited selector,
sums `Entities.count_accessible_kind`, and clamps to the
selector's limit. `src/world/entities.calx:count_accessible_kind`
counts accessible live item rows, not stacks or other entity
kinds, skipping removed/lent rows. `execute_test` produces the
numeric pass/fail-count replies for terminal entity conditions.

The stock execute-if/unless-entity route already had a permission
level 2–4 gate and grammar projection, but refused the positive
item selector. Admit only plain `@e[type=item]` (qualified
spelling accepted) and optional positive integer `limit`
in that condition, not as/at, item slots, general selectors,
distance/area, tag/NBT, sort, random, predicates, falling blocks,
player impersonation or new authorization. Redirected conditions
run the existing dispatcher only when the exact count makes
them pass. Terminal conditions use the native numeric reply keys
and limit. This is a read-only owner path.

The Java count takes the actual currently demanded, published
FULL stock holder cut and requires every included holder's
physical resident column to have been admitted. This is the
existing published-holder stock projection, not a recreation of
native hidden/UNKNOWN promotion. A missing owner/column refuses
the whole count; it is never treated as zero even for unless.
Read no terrain cells, do not invoke full()/pending write drains,
and do not request tickets, activate an entity column or
materialize item views. Count each nonremoved admitted item in
those columns once. An opaque item row, unknown stock ID or a
nested/vehicle entity root refuses the proof; a known non-item
stock root without nested riders cannot contribute to this item
count. The multi-dimension owner verifies and sums every
currently owned level, including the fixture's non-default level;
it does not return a partial level total. Full native dynamic
world/remote access and hidden-selector parity remain unclaimed.

`StockAccessibleItemCountTest` exercises the real disk-backed
two-dimension stock owner with prepared holder and entity cuts,
three live item rows (67 stack units), an opaque known non-item
armor stand, terminal passes with exact count/limit, numeric
unless failure, redirected pass/fail, unprivileged and
non-supported selectors, incomplete owner refusal before admission
and after withdrawal, and later re-admission. A partial player
pickup changes item count within the stack but not its entity
count, and a complete pickup removes the row from the condition.
A malformed saved item left opaque refuses the complete proof.
The command checks preserve admitted owner sets, game time,
dirty transfer flags and generation count. A former-owner probe
fails the same real redirected condition even after full
admission. This is a bounded native source/stock Java owner
receipt, not a generalized entity selector, dynamic item
visibility/arrival order, TPS or fresh native binary claim.
