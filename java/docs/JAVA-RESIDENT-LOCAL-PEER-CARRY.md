# Dry resident carry with locally separated peers

Native reference Calx `0a957126`,
`src/world/entities.calx:push_entities_from`, `found_in`,
`found_over`, `push_pair`. The ordinary push phase looks for
intersecting bodies at the mob's resolved bounding box, not
whether any other entity exists anywhere in the level. The
native section query reaches horizontally two blocks and four
below the body; candidate kinds are mobs, players, boats and
carts. Player push bounds are likewise checked for intersection.
The stock Java horizontal dry carry witness formerly refused
whenever more than one live resident or any tracked player was
present, even if far away in the same held column.

Replace only that global singleton gate with a conservative local
separation check. Index all admitted ordinary resident bodies
in the existing primitive section-row structure, using the
same entry/removal and section-relocation operations as the
kin index; on unload remove the associated entries. Query the
whole requested swept body enlarged by the existing horizontal
and lower margin (with Y expanded to 4.001), refusing any other
body intersecting it. The supported seven stock resident type
dimensions are bounded by 0.9 width and 1.95 height, so a standard
body centered outside these section bounds cannot reach the
swept body. If any admitted peer has uncertain dimensions or
lifecycle from its immutable NBT admission record (attribute
override, effects, equipment, mounts, special pose etc.), retain
the global conservative refusal rather than approximate its
shape. The existing observed players are checked by their
authoritative boxes, not by a stock player center/size assumption.
This proof does not add tickets, activation or changes to the
stock terrain/collider, source-input, material, vertical movement
or fall guards.

The actual carry is proven only for the current movement turn
without such nearby peers. It does not implement or certify
the push phase, cramming, later peer motion into the same
space, remote/asynchronous owner transitions or AI targeting.
The existing fallback is retained for intersecting/conservatively
near peers and unknown projected bodies. Players far from the
swept body and other known stock residents far from it no
longer disable the current exact horizontal dry movement path.

`ResidentLocalPeerCarryTest` exercises six physical stock
resident scenes: distant and nearby same-column resident,
distant and nearby observed player, an uncertain remote resident
whose owner is unloaded/re-admitted, and a resident crossing
into another owner that must be found by subsequent local
isolation checks. It compares physical entity Anvil and live
raw position/motion, including both stationary and moving peer
rows, and confirms the relocated peer leaves its old row.
The previous global gate fails the first distant-peer route
(X=8.7 instead of 8.9). Existing nearby-refusal input fixtures
are moved within the now-local proof shell. This is the
limited Java movement-state receipt, not full pushing, AI,
performance or fresh native binary parity.
