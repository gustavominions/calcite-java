# Stock empty dry shelf metadata chains

Native `ShelfBlock.onPlace` joins already-powered wooden shelves facing the
same direction into a chain of at most three. It checks the chain to its left
first, then the one to its right, and lets go of them as the shelf is set
unpowered. The other shelves' `side_chain` state changes recursively through
the native same-kind onPlace hook. Native Level suppresses the original center
publication where that state was superseded by its own nested chain update.

The Java ordinary same-kind state editor now owns the bounded existing empty
dry shelf metadata subset. A caller must already have submitted an otherwise
admitted same-wood, same-facing state edit with a changed stored powered
property and unconnected requested part. This does **not** sense power,
introduce any redstone interaction, change inventory or expose a shelf-use
operation. The actual pre-existing held chain must be coherent, at most three
per group, and all the required local seven-cell line and surrounding shell
must be in the same held column. Only dry ordinary shelf states, air and
stone are admitted; every shelf's existing unique canonical row has an empty
Items list and a valid alignment field. Unknown, wet, dynamic, nonempty or
unowned shapes and recipients retain the old generic editor behavior without
the new chain side effects.

The plan preserves the native clockwise-left/anticlockwise-right read order,
toward-part tests, left-before-right max-three choice, exact four part
transformations, and nested left/right/center publication order. The final
same-column metadata images commit in one existing physical light/terrain
step, without an intermediate callback in the inert shell. If the center's
input state was superseded, only the native inner flags-3 center update is
published, with the native requested state as its previous publication
state; otherwise the original flags-2 or flags-3 center update is published
last. Every original shelf NBT row is retained.
No new block/entity constructor, destruction, drop, sound, game event,
scheduled tick, receiver or user interaction is included.

## Source and physical proof

`java/tools/reference/reproduce_stock_shelf_chain.py` verifies pinned source
hashes for `world/shelves.calx`, `worldgen/block_entities.calx` (empty shelf
data schema), and `server/level.calx` (superseded publication guard). It copies
the complete actual native onPlace chain source including `chain_of`,
`beside`, the part transforms, and recursive set-part calls. The local held
adapter invokes these original functions with native Facts and the exact
thirteen-member official `#minecraft:wooden_shelves` tag. The optional third
argument to the extractor verifies the actual nested official 26.4.1 server
bundle tag and its SHA-256
`a9934fc780d5e6e533443a842f36eab0c09e14c19ff06d537d77964952f5b91c`.
The adapter models only the native same-type local setter/superseded notice
rule, not native Level or player behavior.

Native compiler d41d6e11. Reference TSV SHA-256:
`d18ed3b066617c9cd6e975e23476cbb0894ff21c1d9d9b6954b50abe2cc86809`.
1,352 rows cover all 13 woods, four facings, 13 coherent chain cases, and two
original flags. These include left/right singleton and double chains,
left-first contention, the maximum-three refusal of a further join,
different woods and facings, disconnection from the middle or either end,
and unrelated side chains. Java matches every final line and every ordered
native previous/state/flags publication exactly.

`StockShelfChainTest` drives 52 same-type state writes through the ordinary
production `OnlineWorldFactory` editor on physical FULL Anvil columns,
representing all wood/facing pairs and all 13 chain cases. Exactly 104
ordered source block publications match the native receipts; 364 physical
line state cells and 156 empty shelf rows survive cold readback, including
align_items_to_bottom and optional keepPacked. A separate real nonempty
neighbor refuses the new chain source, preserves its metadata and raw
nonempty row, and leaves the existing center-only editor behavior intact.
The actual stock level RNG, item roster, pending block queues and local
effect sink produce no new shape side effects. This is a scoped local
state-owner receipt, not a native full Level or whole-project parity claim.
