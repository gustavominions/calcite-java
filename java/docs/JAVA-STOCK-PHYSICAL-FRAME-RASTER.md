# Managed physical tracking frames sharing a real drawn map

Native `framed_map` and ordinary inventory `MapData.update` both
lend the same map and holding state. The framed turn supplies its
actual anchor, facing, entity and level time and updates its saved
frame index/decoration; it does not itself draw. An inventory turn
can have changed the raster before the next same-level framed
recipient gets its `update_for`. That recipient must see its pending
pixel rectangle and the current native decoration order together,
rather than an old cached raster or a guessed frame identity.

The bounded stock tracking frame owner now allows this coexistence
only for the already proved ordinary raster/frame source shape and
an exact managed physical observation lifecycle. Each observed map
ID in a held physical entity root starts a pending observation.
Only that root's one matching, successfully admitted ordinary
fixed-frame view (with the existing managed ID/anchor/stack/due
registration) completes it as managed. Skipped, invalid, nested,
duplicate, failed or legacy row observations are permanently
unmanaged for that map owner; unknown map-ID or depth-limited
physical observations conservatively fence coexistence. An aborted
column activation cannot confer observation authority. Ordinary
unloading retires the active receipt without erasing saved map
marker history or unmanaged denial evidence.

Every possible hand drawing this map must be an already registered
actual ordinary carrier with its matching stock current-dimension
terrain callback, canonical map stack and authoritative pose.
An inventory guard that can draw requires that same actual carrier
and the exact same inventory and pose receipt; a pre-admission
unbound guard, unresolved distinct MAINHAND, named stack, missing
pose or unmanaged physical observation cannot extend this proof.
This applies before actual managed frame admission and at its
subsequent due receipt, as well as before every ordinary raster
turn. Legacy/ID-only frame admission and nontracking physical
frames retain their existing no-drawing gate. Unsupported terrain
at a later actual draw still refuses the shared map without a
partial pixel update. Neither a numeric saved marker key nor an
observed frame authorizes new recipients or terrain access.

The same exact map cache, frame/raster CAS and journalled checkpoint
compose their updates, retaining the other saved fields and using
the native packed hash order; raster dirty rectangles remain per
holding. A marker change can send the existing same-level managed
frame recipient its already-pending pixel patch.

`StockPhysicalFrameRasterOwnerTest` uses real stock End FULL terrain,
two actual ordinary inventory holders (one selected with a matching
draw guard), an unrelated realm receiver and two physical fixed
frames. It replaces and grows anchors from actual due receipts
while drawing, then changes the live raster at native step 14.
The frames physically reload into new runtime IDs before the next
recipient tick. That recipient receives the exact pending 2x2 raster
patch together with the transient native marker order (the second
frame's earlier marker precedes the first frame's new marker). The
next managed receipt restores the final live order. An unsupported
nonfixed physical row of the same map then fences the whole owner;
its sidecar and all later map fields/packets stay unchanged. The
combined frame and raster checkpoint is recovered exactly on cold
reopen. A separate actual frame test retains the unbound draw-guard
refusal. Expectations follow native source operations on real Java
holders, not a newly captured complete native server session.
