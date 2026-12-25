# world-held stock inventory codec consumption

The existing ticketed `PreparedWorldPlay` inventory owner now receives the
actual saved world's immutable ordinary `PlayerInventoryStorage<Stack>`
holder. The holder restores the already admitted player's stock snapshot and
supplies the same pinned stock `ScalarItemStacks` codec used for the
inventory's bounds, creative decoder, bundle handling, components and item
packets. The existing `SavedWorldStart` retained save path already writes
through that holder. Legacy detached stock constructors continue to use the
same pinned codec and stock save parser directly.

The explicit typed named-only storage holder cannot supply a stock wire codec;
its immutable named stack representation is separate from stock `Stack`.
No custom IDs, creative authority, guest calls, load phase or player admission
are added. This establishes a registry/owner attachment point for the proven
stock implementation, not a general custom item client codec.

Validation uses a real exclusive saved-world fixture to obtain its cached
stock holder and construct the same stock inventory owner used by ticketed
Play. Initial ordinary/equipment content, actual pickup/placement/craft
inventory packet bytes, crafted result and retained named save bytes match the
legacy stock constructor. The named-only holder refuses a stock wire codec;
the ordinary world holder still rejects a custom named stack at restore and a
closed world refuses its holder accessor. Existing holder/rebind and named
save exact stock digest regressions, crafting, bundle, limited crafting,
prepared local slot and actual world edit/lifecycle save fences pass.

No new live custom registry or item behavior, client negotiation, official
client acceptance or performance claim.
