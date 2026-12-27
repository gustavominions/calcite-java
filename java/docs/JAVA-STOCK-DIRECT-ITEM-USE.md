# stock direct consumable plugin use

Native reference: `src/server/network.calx` `allow_hand_use`, `take_back_use`,
`use_held`, `use_cooldown` and `end_use_cooled` at upstream 0a957126; tests
in `src/test/plugin_item_use.calx` (#1782). This ports only the stock direct
consumable path through the already admitted trusted local Java SPI. The
ABI 1.1 guest catalog does not expose the newer ABI 1.6 event.

A loaded trusted plugin with the existing events capability can subscribe to
`player_use_item` (REGION, cancellable). Java SPI fields are detached owner
values: `player` (two little-endian 64-bit UUID words), `hand` (little-endian
i32, 0/1), `item` (saved network NBT), `sneaking` (one-byte boolean from
the existing on-foot input owner, otherwise false), `handled` (byte 0/1)
and `cooldown_ticks` (little-endian i32). Only the final two are mutable.
The native typed guest setter's individual field errors are not emulated:
the existing Java SPI raw bytes are decoded and bounded at owner acceptance.
Cancellation takes priority over handling/cooldown.

The same real live inventory and cooldown clock reject an absent or cooling
held stack or spectator before event dispatch. The owner captures the real
selected hand epoch/pick/stack, selected slot, realm, teleport ID, mode,
living state and menu identity; stale values keep normal use closed, and a
retired/dead session emits nothing. Unchanged held stock can receive a
1..72000 tick cooldown before normal use; a changed menu still prevents the
normal use. A handled/cancelled/refused request repairs the calling peer's
prediction, not any tracker recipient. A normal accepted use keeps its own
charged group even if the cooldown expires during the use; a second request
does not replace the active use's charged group. The original cooldown of a
later distinct use is not suppressed. The stock inventory's packet projection
is unchanged.

Focused verification:
- `StockDirectUseTcpTest`: real trusted ServiceLoader JAR, production cohort
  and stock factory, loopback two verified encrypted peer sessions. Exact
  three event player/hand/NBT values; cancel with requested charge, handled
  offhand 72000, repeated cooling request no event, ordinary main hand charge
  2 at start and expiry 0 before finish; exact native packet body layouts,
  caller prediction-only repair, actual paired peer start/stop only, two
  saved players physically reopened (three apples to two; two offhand carrots
  retained and food 8→12). This is not official Minecraft client validation.
- `StockDirectUseAdmissionTest`: real ingress/stock hand/menu clock, exact
  caller flags/body ordering, stale equal-valued main hand epoch/replacement,
  dimension/teleport/mode/departure and menu identity fences, active use,
  already-cooling, spectator/empty/unsupported and no-listener controls,
  native bound 72000 and ignored 72001, existing dry-walking input sneak flag.
  Menu change permits the unchanged hand charge but repairs the new actual
  menu/offhand instead of consuming. Generic lifecycle separately verifies
  same-group own cooldown suppression after expiry and later ordinary charge.

Remaining: broad own-use (projectiles, horns, nonconsumables etc.), guest ABI
1.6 dispatch, full production sneak/input ownership, and live stock use of
custom cooldown components (not admitted by the stock slot projection) or
chorus random teleport. No guest capability, registry, inventory ingress
projection, authentication, or recipient gate was expanded. This is a
partial source delta, not overall native #1782 completeness.
