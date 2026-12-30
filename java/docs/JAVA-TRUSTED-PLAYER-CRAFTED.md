# ordinary trusted stock craft completion

The existing verified ordinary stock owner now reports native
`player_crafted` to the trusted Java SPI, after the complete result click
has committed all batches and broadcast its inventory changes. The existing
recipe-crafted advancement receipt is unchanged. Only the actual 2×2 player
inventory and 3×3 crafting-table result path contributes receipts, not
station results, previews, speculative guest menus or click gates.
No observer is allocated when no registered listener is enabled.

Reference: native 0a957126 `server/network.calx::completed_crafts`,
`craft_click` (observer-only branch), `craft_fields` and `taken_recipe`;
`world/menu.calx::craft_step`. One event per actual result batch carries
the native shown product (not the aggregate output), that batch's old
positioned grid with empty cells omitted, width, signed button, action,
one-based batch and final batch count. All are read-only, noncancellable
REGION observations. Current player identity is checked against the actual
live verified socket before delivery; the normal/observe priority order and
existing event capability, callback budget and 1 MiB detached field ceiling
are unchanged. Fields carry existing SPI UUID/i32 byte order, UTF-8 recipe
key and unnamed network NBT stack/grid. This observer accepts only normally
encodable stock stack data; transient result-only map markers and any
unencodable/over-budget images are not granted new encoding authority.
Native result editing/craft_item veto, custom recipes and later guest
event69 are not introduced. This does not advertise a later global ABI.

The independent Calx fixture `stock_crafted_observer_fixture.calx` uses the
actual native registered stock recipe set and private Menu.craft_step,
extracts the actual Effect.Crafted inputs, then runs the native fields
projection. Eight positive batches across player/table shift crafting,
right pickup and hotbar swap, one incompatible cursor refusal; raw
`stock-crafted-observer-native.tsv` sha256
`d4487d3b0f5a8d4934cd0bc740e1b7a4b0cbfb6e0aae7ae17c0c849cd257c327`.
`StockCraftedObserverTcpTest` drives two actual encrypted verified stock
test peers, including ordinary use of a physical crafting table, exact
native product/grid bytes for all eight batches, 16 normal/observe
deliveries with every field mutation refused, existing click veto and
cursor mismatch without a completion, and independent healthy cold player
inventory saves. This is synthetic TCP evidence, not official-client
playability.
