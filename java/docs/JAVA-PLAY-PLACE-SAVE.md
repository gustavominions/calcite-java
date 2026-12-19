# Bounded ordinary block placement in the saved-world owner

The optional block-action route can also dispatch protocol-779
`use_item_on` through `PlayBlockUseBinding`. Digging and right-click input
coalesce into a single acknowledgement of the largest sequence each network
tick. Older sessions still work without a placement binding, and the public
listener does not enable either gameplay route.

`SavedOrdinaryPlacement` is an owner-side item fallback for approved full
cubes placed into adjacent air. The trusted registry projection provides the
block state for the selected held stack. The callback rechecks its actual
stack, current position and reach, mode, placement policy, player-body
collision, unchanged support, and the empty destination. The owner commits
the live block update and lighting, and consumes one item in survival; in
creative it leaves the stack unchanged. The site/held callbacks belong to
that same owner, which is responsible for edit permissions, supported
chunks, any other entity collisions, and installing a validated inventory
replacement. This is not a general BlockItem implementation, global
tracking layer, or a crash-atomic transaction between world and inventory.

The encrypted/compressed local TCP fixture starts with an actual saved
stone support, a real 46-slot hotbar snapshot from the owner, and two
vanilla glowstone items. It refuses placing inside the player's body,
successfully places on the clear support and consumes one item, then refuses
the occupied destination without consuming another. It emits saved-world
block/light and client prediction repair with the matching ACK. The block
and neighboring west-region light survive explicit detached Anvil writeback
and a fresh open reproduces the exact center light packet. A separate
owner test pins mixed digging/placement acknowledgement coalescing.

Identity authority, approved item mapping and world membership are fixture
inputs. No user file is written. This scope does not test stacked
block-state transforms, replacing plants or fluids, waterlogging, block
entities, plugin cancellation, neighbor gameplay updates, persistent player
inventory, or default/public authentication. The original dispatcher
behavior and native UseItemOn packet vectors have their own tests.

### Headless editable owner

`PreparedWorldEdit` takes a supplied local admission and an explicit placement
site policy, and loads the exclusive editable owner over already FULL/lit
Anvil terrain. The supported item path is ordinary Survival main-hand
glowstone against a stone support in the prepared center column. It uses the
same placement dispatcher, light publisher, next-tick block acknowledgement,
and stock/pose drain. It does not open a connection, establish profile
authority, route menus, mine blocks, or generate terrain.

`PreparedWorldEditTest` moves and places once on a temporary saved Overworld.
The owner debits one held item, then a storage flush under the world lease
saves the block, light, selected stock and resulting pose. The reopened stock
row and prediction acknowledgement match records from the pinned Calx
fixture. A second run aborts after the in-memory edit: the failed scope stays
fenced, and neither the inventory file nor the Anvil region changes.

`PreparedWorldPlay.prepareEditable` shares its one placement, saved-player
reservation and motion owner with this edit path. It publishes real stock in
the 22-body join, then the original center batch. The local owner can stage a
typed placement for the next turn after that column is sent. The peer cannot
initiate a placement through the transcript's packet dispatcher. The held
slot update uses the same stock snapshot, and the acknowledgement goes out
on the next turn. No menu, realm transfer, registry reload or listener is
opened by this mode.

`prepareEditableWithPeerPlacement` instead takes `use_item_on` from the
already prepared peer. It uses the same owner, selected stack, approved
site and save lease. Its center must have been sent and the peer must have
finished the initial teleport and loaded the player before one use can
reach the owner per turn. This does not enable hotbar changes, digging,
or local staged actions. It does not change the login, loopback service
or launcher.

`PreparedWorldLifecycleTest` verifies that same join through movement,
placement, slot debit, block/light update, ACK, owner drain, explicit
storage flush and reopen. It also continues to test the unedited route.
`PreparedVerifiedEditTest` compares the peer-input and staged packet bodies,
checks that the ACK is on the following turn, reopens the edited block and
light with the consumed stock, and refuses early use and hotbar input. Its
peer is a local post-verifier fixture, not the official client.
