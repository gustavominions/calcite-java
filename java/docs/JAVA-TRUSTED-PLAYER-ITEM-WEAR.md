# Trusted stock player item wear

The existing verified ordinary stock inventory owner now accumulates the native
`player_item_wear` notice after committed durability mutations. It retains the
first changed stack, coalesces same-slot/same-stack steps in insertion order,
and reports final remaining durability. Same-turn Mending offsets a prior
loss; repair-only or net-even changes are silent. Breaking and replacing a
stack use the native replacement rules. No observer or pending state is needed
until an existing trusted listener subscribes.

The actual owner flushes on its next admitted PLAY turn. Mining, ordinary
held mutations, armor, glider, and existing Mending calls share this path;
preview, refused interaction, or unloaded owner cannot fabricate a receipt.
The immutable REGION event uses the established bounded saved-item/NBT codec
and existing trusted events capability. It does not introduce the later guest
numeric event, change the advertised ABI, or alter durability/permission gates.

The native fixture runs the reference wear ledger with authentic native item
codecs. `StockWearNoticeOwnerTest` compares 14 native cohorts (9 events with
12 ordered wear rows, 5 silent), including real committed breaks, Mending,
armor/glider, replacements, and cold inventory round trips. The encrypted
`StockWearNoticeTcpTest` verifies actual main/offhand axe interactions, both
trusted normal/observe callbacks, and clean world/player reopen. Existing
terminal axe-strip rejection remains unchanged, independently of the underlying
committed terminal durability owner tested in the direct fixture.
