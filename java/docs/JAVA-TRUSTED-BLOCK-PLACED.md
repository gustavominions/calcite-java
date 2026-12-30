# ordinary trusted stock block placement receipt

The trusted Java SPI now reports the native `block_placed` event from
the existing verified ordinary block-item placement owner. Native
`server/network.calx::place_block_item` re-reads the actual block after
the placement callbacks and held-item consumption. It tells the final
state only where the block is non-air and still has the chosen block type.
The Java owner performs the same post-commit read after the existing
terrain edit, synchronous neighbour callbacks, held decrement, statistics
and placement advancement. The original item key is retained even when the
existing pre-placement event chose a different permitted block type.
A changed property is reported as its actual live value, not as the
original proposal; removal or a different final type produces no receipt.

The established verified stock realm and admitted socket boundaries,
pre-placement cancellation/substitution, main-hand block selection,
collision, reach, border, inventory and replay restrictions remain
unchanged. The new event is a read-only, noncancellable REGION observation.
It carries player UUID, admitted world resource key, final state, original
item key, hand, placement and against positions, and the actual trusted
host owner tick in established SPI byte order. No guest world handle,
numeric event 74, new item placement/hand/permission, later global ABI,
or extra write authority is introduced.

Independent native `stock_block_placed_fixture.calx` evaluates the actual
stock Facts final type/air guard and native placement fields, including
the actual `wire_connections`, `best_neighbour_signal` and power update
for a wire beside a redstone block. Eight rows incl. four refused
no-live/removed/type-change/veto controls. Raw TSV sha256
`c204bc92e9284c0d5cf1f380fa41c7945a36b5c3b633f73fc0d4e8ff468c23bc`.
`StockBlockPlacedNoticeTcpTest` drives real encrypted verified stock
peers, existing trusted pre-placement cancellation, a valid substitution,
invalid-state fallback, ordinary granite, and an immediately power-15
redstone wire (native final state 6429). All four positive final receipts
and eight Normal/Observe deliveries are exact, every field is immutable,
tick is the active host tick, occupied/offhand/out-of-reach attempts emit
no receipt, seven physical terrain cells and both actual player saves
reopen with the selected states and inventory. Synthetic encrypted TCP
evidence only, not official-client playability.
