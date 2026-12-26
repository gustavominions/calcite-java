# CAL-1069: actual cartography retained-made result

Native CartographyTableMenu.quickMoveStack calls post_processed
before trying the reverse inventory move. A full inventory therefore
retains the normal, already made stack in its cartography result slot,
with the new durable map ID and no transient. Both inputs remain, no
onTake occurs and no cartography sound or new target provenance is
awarded. An unsuccessful repeat does not allocate a second ID.

The actual station owner now implements this precise SCALE/LOCK
lifecycle. The result may later be taken in its entirety to the cursor
or through its ordinary reverse quick-move; only actual placement
consumes the two inputs and commits the existing sound and exact
saved-source target receipt. Input writes refresh the result and
invalidate the pending target receipt. A previously allocated orphan
map remains in world storage, and closing discards only the made
slot result, returning its ordinary inputs. No fabricated recipient,
new creative ingress or throw/hotbar result path is
introduced. Ordinary partial clones are covered by the separate
partial-clone fixture. The ordinary crafting-table full-destination
behavior is separate and unchanged.

StockCartographyRetainedMadeOwnerTest uses an actual FULL Anvil
cartography table, block-use opener, physical map/index and player
inventory, the real station click owner and actual ordinary block
sound. Four physical scenarios compare full QUICK_MOVE, repeated
full move and blocked throw, success by full-cursor pickup and later
free-slot quickmove, replacing the input and allocating a new result,
and closing a retained output. It checks unchanged source maps and
first retained data bytes, cold map/index, no duplicate inventory
map, exact target receipt only after actual insertion, and absence
of either receipt or sound after input replacement/close.

The native stock_cartography_retained_made_fixture.calx invokes
actual Menu.click, post_processed, retained-result put, actual
ordinary cursor/inventory take and Menu.close. Native and Java
28 ordered observations match byte-for-byte (3,155 bytes), SHA-256
a0043eaf2782e1c29cfea39a81ccbd5dd568a8c29bf5c876050ba42012a2fde9.
The preceding stock cartography postprocess fixture retains its
native equality, now with the real failed-then-successful route.
This does not implement unrelated full-survival empty-map drops
or live raster/FRAME marker drawing.
