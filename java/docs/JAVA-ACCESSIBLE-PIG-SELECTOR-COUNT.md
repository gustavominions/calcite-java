# Exact resident pig conditions (#1789)

This is a bounded stock-owner execution route. The native pin is
Calx `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`; the source-change
revision is `9621e8c275ac830a2fa94b013f98dc020f46406d` (#1789).
`src/test/selectors_in_place.calx` includes `type=minecraft:pig`,
positive/inverted and empty tag tests, and a limit. Unlike the earlier
item fast count, the native pig route is the ordinary
`network.calx::entities_found`. It uses the type/tag prefilter
`entities.calx::passed_over` before copying `Picking`; the later
`entity_selects` tests Alive and each tag. `living.calx::alive`
requires health greater than zero and no removal, so a body still in
its death animation does not count. `body.calx` reads up to 1024
saved strings as a set; duplicates don't change membership.

The Java route accepts only exact positive `type=pig` (qualified or
unqualified), optional simple unquoted positive/inverted/empty
`tag` options, and an optional positive limit, as an existing
`execute if/unless entity` condition. All currently owned dimensions
are visited on the owner thread; the total is clamped to the limit.
No arbitrary-order result list, entity projection, RNG, chunk load,
NBT rewrite, tag mutation, or interaction authority is needed to count
this exact deterministic predicate. The existing command permission
gate is unchanged. Neither executor/position selectors nor other
types/filters are admitted. Pig tags are currently immutable owner
facts, loaded from their saved row. Malformed or over-limit tag
lists refuse a tag condition rather than assume native decoding.

Count certainty requires existing published/demanded FULL terrain
and an admitted entity column for every position in that cut. Opaque
matching type, unknown root type, or nested riders refuse the exact
count. Native rider ownership is not implemented for these stock
entities; a saved nested root entering an admitted carrier is recorded
as owner-lifetime uncertainty (including after a carrier moves or its
old column is withdrawn). Both the earlier plain item route and the
pig route refuse a nonempty cut with that uncertainty. That is a
conservative boundary, not claimed native rider parity.
A failed count cannot silently succeed through `unless`.

## Tests

The integrated `StockAccessibleItemCountTest` fixture reads actual
Anvil rows from two dimensions and published FULL owners, one fixture
custom realm. It verifies:
- three live pigs, a saved dead pig excluded, and three item rows
  (not stack counts); duplicates and positive/negative/empty tags,
  cross-level limit and exact terminal/redirected feedback;
- no new generation, game time, dirty transfer, or admission caused
  by counting; same permission and strict refusal gates;
- actual lethal stock strike excludes a live pig immediately,
  while its Health=0 row persists on disk, then unload/re-admission
  still yields the exact live total;
- withdrawal, incomplete published cuts, opaque pig, malformed tag
  list, and an already decoded item containing a nested pig refuse
  uncertain queries; the same nested root also refuses the item count.

The previous owner refuses the positive tagged-pig condition on the
same complete fixture (`--old-pig-probe`); the candidate accepts it.
The stock execute plan/item tests, selector ordering, and paused
entity-checkpoint regression also pass. This is not full #1789:
no falling-block owner, general entity selection, ordering or
cross-level native hidden visibility, mutable tags, rider realization,
or full server parity is claimed.
